package net.socially.ble

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import net.socially.data.PeerDiscovery   // ✅ used below

/**
 * BLE advertise + scan manager for proximity discovery using AdvertisingSet.
 *
 * ADVERTISING:
 *  - Primary ADV is kept small and constant: only our 128-bit Service UUID.
 *  - Service Data (version + groupHash + userHash) is placed in SCAN RESPONSE.
 *  - We rotate the SCAN RESPONSE across ALL of the user's groups without stopping the set.
 *
 * SERVICE DATA (in SCAN RESPONSE):
 *  [0]     : version (1)
 *  [1..8]  : groupHash(8)   // 64-bit group key
 *  [9..12] : userHash(4)    // 32-bit user key (to fit size limits)
 */
class BleProximityManager(
    private val context: Context,
    private val externalScope: CoroutineScope = CoroutineScope(Dispatchers.Default),
    private val tracer: Tracer = LogcatTracer(TAG)
) {

    // ---------- Public configuration ----------
    data class Config(
        val serviceUuid: UUID = UUID.fromString("c0b64c84-2c6f-4a0b-9f8a-3a6b1e3a9f55"),
        val scanMode: Int = ScanSettings.SCAN_MODE_BALANCED,
        // Proximity rules
        val nearThresholdRssi: Int = -70,
        val farThresholdRssi: Int = -80,
        val enterStableSamples: Int = 2,
        val exitGraceMillis: Long = 7_000L,
        // Smoothing & staleness
        val rssiAlpha: Float = 0.35f,
        val stalenessMillis: Long = 12_000L,
        // Advertising rotation across all user groups
        val advertiseRotateMillis: Long = 1_500L,
        // AdvertisingSet params
        val advInterval: Int = AdvertisingSetParameters.INTERVAL_MEDIUM,
        val advTxPowerLevel: Int = AdvertisingSetParameters.TX_POWER_MEDIUM
    )

    // Exposed model
    data class Peer(
        val userKey: String,     // hex of userHash (4 bytes -> 8 hex chars)
        val groupKey: String,    // hex of groupHash (8 bytes -> 16 hex chars)
        val rssiEma: Int,
        val lastSeenAt: Long
    )

    sealed class SessionEvent {
        data class Started(val userKey: String, val groupKey: String, val startedAt: Long) : SessionEvent()
        data class Ended(
            val userKey: String,
            val groupKey: String,
            val startedAt: Long,
            val endedAt: Long,
            val durationMillis: Long
        ) : SessionEvent()
    }

    // ---------- Internals ----------
    private val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? get() = bm.adapter
    private val advertiser: BluetoothLeAdvertiser? get() = adapter?.bluetoothLeAdvertiser
    private val scanner: BluetoothLeScanner? get() = adapter?.bluetoothLeScanner

    private var advSetCallback: AdvertisingSetCallback? = null
    @Volatile private var advertisingSet: AdvertisingSet? = null

    private var scanCallback: ScanCallback? = null
    private var rotateJob: Job? = null
    private var scanning = false
    private var advertising = false

    private val cfg = Config()
    private val parcelUuid = ParcelUuid(cfg.serviceUuid)

    // Peers and session state
    private val _peers = MutableStateFlow<Map<String, Peer>>(emptyMap())
    val peers: StateFlow<Map<String, Peer>> = _peers

    private data class Session(
        val userKey: String,
        val groupKey: String,
        var startedAt: Long,
        var lastRssiEma: Int,
        var lastSeenAt: Long,
        var consecutiveNear: Int = 0,
        var awaitingExitSince: Long? = null
    )

    // Keyed by "<groupKey>:<userKey>" to avoid collisions across groups
    private val sessions = LinkedHashMap<String, Session>()

    private val _sessionEvents = MutableSharedFlow<SessionEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val sessionEvents: SharedFlow<SessionEvent> = _sessionEvents

    // Current identity
    private var selfUserHash4: ByteArray? = null      // 4 bytes
    private var selfGroupHashes8: List<ByteArray> = emptyList()  // each 8 bytes

    // ---------- Public API ----------

    /** Begin advertising (rotating scan response across all groups) and scanning. */
    fun start(uid: String, groups: List<String>) = tracer.span("Ble.start", mapOf(
        "uid.len" to uid.length,
        "groups" to groups.size
    )) {
        val a = requireNotNull(adapter) { "BluetoothAdapter not available" }
        if (!a.isEnabled) throw IllegalStateException("Bluetooth is disabled")
        selfUserHash4 = shortHash32(uid)                  // 4 bytes
        selfGroupHashes8 = groups.map { shortHash64(it) } // 8 bytes each
        tracer.event("Ble.identity.ready", mapOf(
            "userKey" to selfUserHash4!!.toHex().redact(),
            "groupCount" to selfGroupHashes8.size
        ))

        startAdvertisingInternal()
        startScanningInternal()
        Unit
    }

    fun stop() = tracer.span("Ble.stop") {
        stopScanningInternal()
        stopAdvertisingInternal()
        val dropped = sessions.size
        sessions.clear()
        _peers.value = emptyMap()
        selfGroupHashes8 = emptyList()
        selfUserHash4 = null
        tracer.event("Ble.stopped", mapOf("droppedSessions" to dropped))
    }

    // ---------- AdvertisingSet (UUID in ADV, rotating Service Data in SCAN RESPONSE) ----------

    private fun startAdvertisingInternal() = tracer.span("Adv.start") {
        if (advertising) { tracer.event("Adv.alreadyRunning"); return@span }
        if (selfUserHash4 == null || selfGroupHashes8.isEmpty()) { tracer.event("Adv.identity.missing"); return@span }
        advertising = true

        val params = AdvertisingSetParameters.Builder()
            .setLegacyMode(true)              // legacy PDUs; keeps size caps predictable
            .setConnectable(true)             // connectable implies scannable in legacy
            .setScannable(true)
            .setInterval(cfg.advInterval)
            .setTxPowerLevel(cfg.advTxPowerLevel)
            .build()

        // Primary ADV stays constant: only Service UUID to keep it tiny
        val adv = AdvertiseData.Builder()
            .addServiceUuid(parcelUuid)
            .setIncludeDeviceName(false)
            .build()

        // Initial scan response uses the first group (will rotate after start)
        val g0 = selfGroupHashes8.first()
        val initialSrBytes = buildServiceData(g0, selfUserHash4) ?: run {
            tracer.event("Adv.payload.missing")
            advertising = false
            return@span
        }
        val scanResp0 = AdvertiseData.Builder()
            .addServiceData(parcelUuid, initialSrBytes) // 13 bytes
            .build()

        val cb = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
                tracer.event("AdvSet.onStart", mapOf(
                    "status" to status,
                    "txPower" to txPower
                ))
                if (status == 0 /* ADVERTISE_SUCCESS */) {
                    advertisingSet = set
                    // If single group, keep static; else rotate scan response in-place
                    if (selfGroupHashes8.size > 1) {
                        startRotationLoop()
                    } else {
                        tracer.event("Adv.single.begin", mapOf("group" to g0.toHex().redact(), "bytes" to initialSrBytes.size))
                    }
                } else {
                    advertising = false
                }
            }

            override fun onAdvertisingEnabled(set: AdvertisingSet?, enabled: Boolean, status: Int) {
                tracer.event("AdvSet.enabled", mapOf("enabled" to enabled, "status" to status))
            }

            override fun onScanResponseDataSet(set: AdvertisingSet?, status: Int) {
                tracer.event("AdvSet.srDataSet", mapOf("status" to status))
            }

            override fun onAdvertisingSetStopped(set: AdvertisingSet?) {
                tracer.event("AdvSet.stopped")
            }
        }
        advSetCallback = cb

        tracer.event("AdvSet.start.call", mapOf("connectable" to true, "legacy" to true))
        // Start indefinitely (duration=0, maxEvents=0)
        advertiser?.startAdvertisingSet(
            params,
            adv,
            scanResp0,
            /* periodicParameters = */ null,
            /* periodicData = */ null,
            cb
        )
    }

    private fun startRotationLoop() {
        rotateJob?.cancel()
        rotateJob = externalScope.launch {
            var idx = 0
            tracer.event("Adv.rotation.begin", mapOf("groups" to selfGroupHashes8.size, "intervalMs" to cfg.advertiseRotateMillis))
            while (advertising && selfGroupHashes8.isNotEmpty()) {
                val set = advertisingSet
                if (set == null) {
                    delay(50) // wait until set is started
                    continue
                }
                val gHash8 = selfGroupHashes8[idx % selfGroupHashes8.size]
                val bytes = buildServiceData(gHash8, selfUserHash4)
                if (bytes == null) {
                    tracer.event("Adv.payload.missing")
                    break
                }
                val sr = AdvertiseData.Builder()
                    .addServiceData(parcelUuid, bytes)
                    .build()

                tracer.event("AdvSet.updateSR.call", mapOf("group" to gHash8.toHex().redact(), "bytes" to bytes.size))
                // Update scan response IN PLACE (no stop/start)
                set.setScanResponseData(sr)

                tracer.event("Adv.rotate.tick", mapOf("idx" to idx, "group" to gHash8.toHex().redact()))
                idx++
                delay(cfg.advertiseRotateMillis)
            }
            tracer.event("Adv.rotation.end")
        }
    }

    private fun stopAdvertisingInternal() = tracer.span("Adv.stop") {
        if (!advertising) { tracer.event("Adv.notRunning"); return@span }
        advertising = false
        rotateJob?.cancel(); rotateJob = null
        advertisingSet = null
        advSetCallback?.let {
            tracer.event("AdvSet.stop.call")
            advertiser?.stopAdvertisingSet(it)
        }
        advSetCallback = null
        tracer.event("Adv.stopped")
    }

    // ---------- Scanning ----------

    private fun startScanningInternal() = tracer.span("Scan.start") {
        if (scanning) { tracer.event("Scan.alreadyRunning"); return@span }
        val filters = listOf(ScanFilter.Builder().setServiceUuid(parcelUuid).build())
        val settings = ScanSettings.Builder()
            .setScanMode(cfg.scanMode)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                tracer.event("Scan.onResult", mapOf("ct" to callbackType, "rssi" to result.rssi))
                handleScanResult(result)
            }
            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                tracer.event("Scan.onBatch", mapOf("count" to results.size))
                results.forEach(::handleScanResult)
            }
            override fun onScanFailed(errorCode: Int) {
                tracer.event("Scan.onScanFailed", mapOf("code" to errorCode))
            }
        }
        scanCallback = cb
        scanner?.startScan(filters, settings, cb)
        scanning = true
        tracer.event("Scan.started", mapOf("mode" to cfg.scanMode))
    }

    private fun stopScanningInternal() = tracer.span("Scan.stop") {
        if (!scanning) { tracer.event("Scan.notRunning"); return@span }
        scanCallback?.let { cb ->
            tracer.event("Scan.stopScan.call")
            scanner?.stopScan(cb)
        }
        scanCallback = null
        scanning = false
        tracer.event("Scan.stopped")
    }

    // ---------- Scan processing & session logic ----------

    private fun handleScanResult(result: ScanResult) = tracer.span("Scan.handle", mapOf(
        "rssi" to result.rssi,
        "tsNanos" to result.timestampNanos
    )) {
        val record = result.scanRecord ?: run { tracer.event("Scan.noRecord"); return@span }
        val data = record.getServiceData(parcelUuid) ?: run { return@span }
        if (data.size < 1 + 8 + 4) {
            tracer.event("Scan.badPayloadLen", mapOf("len" to data.size))
            return@span
        }
        val version = data[0].toInt()
        if (version != 1) {
            tracer.event("Scan.unsupportedVersion", mapOf("v" to version))
            return@span
        }

        val gHash = data.copyOfRange(1, 9)   // 8 bytes
        val uHash = data.copyOfRange(9, 13)  // 4 bytes
        val now = System.currentTimeMillis()

        // Only track peers in any of *our* groups
        val groups = selfGroupHashes8
        if (groups.isEmpty() || groups.none { it.contentEquals(gHash) }) {
            tracer.event("Scan.otherGroup", mapOf("seenGroup" to gHash.toHex().redact()))
            return@span
        }

        val rssi = result.rssi
        val gKey = gHash.toHex()
        val uKey = uHash.toHex()
        val composite = "$gKey:$uKey"

        // ✅ make the peer visible to the UI immediately (PeersScreen observes PeerDiscovery)
        PeerDiscovery.markSeen(composite)

        // Update peers list with smoothed RSSI (manager’s own internal view; keep if useful)
        val prevPeer = _peers.value[composite]
        val ema = smoothRssi(prevPeer?.rssiEma ?: rssi, rssi, cfg.rssiAlpha)
        _peers.value = _peers.value.toMutableMap().apply {
            put(composite, Peer(userKey = uKey, groupKey = gKey, rssiEma = ema, lastSeenAt = now))
        }
        tracer.event("Peer.update", mapOf(
            "peer" to uKey.redact(),
            "group" to gKey.redact(),
            "ema" to ema,
            "raw" to rssi,
            "lastSeenDeltaMs" to (now - (prevPeer?.lastSeenAt ?: now))
        ))

        // Session state machine (per group+user)
        var s = sessions[composite]
        if (s == null) {
            s = Session(
                userKey = uKey,
                groupKey = gKey,
                startedAt = now,        // tentative; confirmed when near condition stabilizes
                lastRssiEma = ema,
                lastSeenAt = now,
                consecutiveNear = if (ema >= cfg.nearThresholdRssi) 1 else 0,
                awaitingExitSince = null
            )
            sessions[composite] = s
            tracer.event("Sess.new", mapOf("peer" to uKey.redact(), "group" to gKey.redact(), "nearCount" to s.consecutiveNear))
        } else {
            s.lastRssiEma = ema
            s.lastSeenAt = now
        }

        trimStaleSessions(now)

        if (ema >= cfg.nearThresholdRssi) {
            if (s.consecutiveNear < Int.MAX_VALUE) s.consecutiveNear++
            tracer.event("Sess.nearTick", mapOf("peer" to uKey.redact(), "group" to gKey.redact(), "nearCount" to s.consecutiveNear))
            if (s.consecutiveNear == cfg.enterStableSamples) {
                externalScope.launch { _sessionEvents.emit(SessionEvent.Started(uKey, gKey, now)) }
                tracer.event("Sess.started", mapOf("peer" to uKey.redact(), "group" to gKey.redact(), "at" to now))
                s.startedAt = now
                s.awaitingExitSince = null
            } else if (s.consecutiveNear > cfg.enterStableSamples) {
                s.awaitingExitSince = null
            }
        } else if (ema <= cfg.farThresholdRssi) {
            if (s.consecutiveNear >= cfg.enterStableSamples) {
                val firstFar = s.awaitingExitSince ?: run {
                    s.awaitingExitSince = now
                    tracer.event("Sess.exitGraceStart", mapOf("peer" to uKey.redact(), "group" to gKey.redact(), "at" to now))
                    now
                }
                if (now - firstFar >= cfg.exitGraceMillis) {
                    val startedAt = s.startedAt
                    val endedAt = now
                    sessions.remove(composite)
                    externalScope.launch {
                        _sessionEvents.emit(
                            SessionEvent.Ended(
                                userKey = uKey,
                                groupKey = gKey,
                                startedAt = startedAt,
                                endedAt = endedAt,
                                durationMillis = max(0, endedAt - startedAt)
                            )
                        )
                    }
                    tracer.event("Sess.ended", mapOf("peer" to uKey.redact(), "group" to gKey.redact(), "durationMs" to max(0, endedAt - startedAt)))
                }
            } else {
                s.consecutiveNear = 0
                s.awaitingExitSince = null
                tracer.event("Sess.resetPreConfirm", mapOf("peer" to uKey.redact(), "group" to gKey.redact()))
            }
        } else {
            s.awaitingExitSince = null
        }
    }

    private fun trimStaleSessions(now: Long) = tracer.span("Sess.trimStale") {
        // Remove stale peers
        val updatedPeers = _peers.value.toMutableMap()
        for ((key, peer) in _peers.value) {
            if (now - peer.lastSeenAt > cfg.stalenessMillis) {
                updatedPeers.remove(key)
                tracer.event("Peer.staleDrop", mapOf("peer" to key.redact()))
            }
        }
        if (updatedPeers.size != _peers.value.size) {
            _peers.value = updatedPeers
        }

        // Drop stale sessions
        val it = sessions.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            val s = entry.value
            if (now - s.lastSeenAt > cfg.stalenessMillis) {
                if (s.consecutiveNear >= cfg.enterStableSamples) {
                    externalScope.launch {
                        _sessionEvents.emit(
                            SessionEvent.Ended(
                                userKey = s.userKey,
                                groupKey = s.groupKey,
                                startedAt = s.startedAt,
                                endedAt = now,
                                durationMillis = max(0, now - s.startedAt)
                            )
                        )
                    }
                    tracer.event("Sess.ended.stale", mapOf("peer" to s.userKey.redact(), "group" to s.groupKey.redact(), "durationMs" to max(0, now - s.startedAt)))
                } else {
                    tracer.event("Sess.drop.unconfirmed", mapOf("peer" to s.userKey.redact(), "group" to s.groupKey.redact()))
                }
                it.remove()
            }
        }
    }

    // ---------- Helpers ----------

    private fun buildServiceData(gHash8: ByteArray?, uHash4: ByteArray?): ByteArray? =
        tracer.span("Adv.buildPayload") {
            val gh = gHash8 ?: return@span null.also { tracer.event("Adv.payload.noGroup") }
            val uh = uHash4 ?: return@span null.also { tracer.event("Adv.payload.noUser") }
            // version(1) + group(8) + user(4) = 13
            val payload = ByteBuffer.allocate(1 + 8 + 4).apply {
                put(1)   // version
                put(gh)  // 8 bytes
                put(uh)  // 4 bytes
            }.array()
            tracer.event("Adv.payload.ready", mapOf(
                "len" to payload.size,
                "group" to gh.toHex().redact(),
                "user" to uh.toHex().redact()
            ))
            payload
        }

    private fun smoothRssi(prev: Int, current: Int, alpha: Float): Int {
        val a = alpha.coerceIn(0f, 1f)
        val out = (a * current + (1 - a) * prev)
        val clamped = min(20, max(-127, out.toInt()))
        tracer.event("RSSI.ema", mapOf("prev" to prev, "cur" to current, "alpha" to a, "ema" to clamped))
        return clamped
    }

    companion object {
        private const val TAG = "BleProximityManager"

        /** 64-bit (8-byte) hash for group ids. */
        fun shortHash64(input: String): ByteArray {
            val t0 = SystemClock.elapsedRealtime()
            val sha = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            val out = sha.copyOf(8)
            Log.d(TAG, "Trace shortHash64(len=${input.length}) -> ${out.toHex().redact()} in ${SystemClock.elapsedRealtime() - t0}ms")
            return out
        }

        /** 32-bit (4-byte) hash for user id to fit scan response size. */
        fun shortHash32(input: String): ByteArray {
            val t0 = SystemClock.elapsedRealtime()
            val sha = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            val out = sha.copyOf(4)
            Log.d(TAG, "Trace shortHash32(len=${input.length}) -> ${out.toHex().redact()} in ${SystemClock.elapsedRealtime() - t0}ms")
            return out
        }

        private fun ByteArray.toHex(): String = joinToString("") { b -> "%02x".format(b) }
        private fun String.redact(keep: Int = 6): String = if (length <= keep) this else take(keep) + "…"

        // We re-use AdvertiseCallback error codes (shared numeric values)
        private fun advertiseErrorToString(code: Int): String = when (code) {
            1 -> "DATA_TOO_LARGE"
            2 -> "TOO_MANY_ADVERTISERS"
            3 -> "ALREADY_STARTED"
            4 -> "INTERNAL_ERROR"
            5 -> "FEATURE_UNSUPPORTED"
            else -> "UNKNOWN($code)"
        }
    }
}

/* -------------------------- Tracing primitives -------------------------- */

interface Tracer {
    fun event(name: String, attrs: Map<String, Any?> = emptyMap())
    fun <T> span(name: String, attrs: Map<String, Any?> = emptyMap(), block: () -> T): T
}

class LogcatTracer(private val tag: String) : Tracer {
    override fun event(name: String, attrs: Map<String, Any?>) {
        Log.d(tag, "E/$name ${fmt(attrs)}")
    }
    override fun <T> span(name: String, attrs: Map<String, Any?>, block: () -> T): T {
        val start = SystemClock.elapsedRealtime()
        Log.d(tag, "S/$name ${fmt(attrs)}")
        return try {
            val result = block()
            val dur = SystemClock.elapsedRealtime() - start
            Log.d(tag, "X/$name ok durMs=$dur")
            result
        } catch (t: Throwable) {
            val dur = SystemClock.elapsedRealtime() - start
            Log.e(tag, "X/$name FAIL durMs=$dur err=${t.javaClass.simpleName}: ${t.message}")
            throw t
        }
    }
    private fun fmt(attrs: Map<String, Any?>): String =
        if (attrs.isEmpty()) "" else attrs.entries.joinToString(prefix = "{", postfix = "}") { "${it.key}=${it.value}" }
}
