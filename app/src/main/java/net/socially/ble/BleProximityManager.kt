package net.socially.ble

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import net.socially.data.PeerDiscovery
import net.socially.service.BleSessionRegistry
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

class BleProximityManager(
    private val context: Context,
    private val externalScope: CoroutineScope = CoroutineScope(Dispatchers.Default),
    private val tracer: Tracer = LogcatTracer(TAG)
) {
    data class Config(
        val serviceUuid: UUID = UUID.fromString("c0b64c84-2c6f-4a0b-9f8a-3a6b1e3a9f55"),
        val scanMode: Int = ScanSettings.SCAN_MODE_LOW_LATENCY,  // faster scanning

        // tuned RSSI thresholds
        val nearThresholdRssi: Int = -63,   // considered near if >= -63 dBm
        val farThresholdRssi: Int = -72,    // considered far if <= -72 dBm

        val enterStableSamples: Int = 2,    // 2 near samples to start session
        val exitGraceMillis: Long = 3000L,  // allow 3 s grace before ending

        val rssiAlpha: Float = 0.35f,       // smoothing factor
        val stalenessMillis: Long = 3500L,  // drop peer if unseen >3.5 s

        val advertiseRotateMillis: Long = 1500L,
        val advInterval: Int = AdvertisingSetParameters.INTERVAL_MEDIUM,
        val advTxPowerLevel: Int = AdvertisingSetParameters.TX_POWER_MEDIUM
    )




    data class Peer(
        val userKey: String,
        val groupKey: String,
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

    private val sessions = LinkedHashMap<String, Session>()
    private val recentAddrs = LinkedHashMap<String, Long>()

    private val _sessionEvents = MutableSharedFlow<SessionEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val sessionEvents: SharedFlow<SessionEvent> = _sessionEvents

    private var selfUserHash4: ByteArray? = null
    private var selfGroupHashes8: List<ByteArray> = emptyList()

    fun start(uid: String, groups: List<String>) = tracer.span("Ble.start", mapOf(
        "uid.len" to uid.length,
        "groups" to groups.size
    )) {
        val a = requireNotNull(adapter) { "BluetoothAdapter not available" }
        if (!a.isEnabled) throw IllegalStateException("Bluetooth is disabled")
        selfUserHash4 = shortHash32(uid)
        selfGroupHashes8 = groups.map { shortHash64(it) }

        Log.d(TAG, "SELF HASH DEBUG: userHash4=${selfUserHash4!!.toHex()}")
        startAdvertisingInternal()
        startScanningInternal()
    }

    fun stop() = tracer.span("Ble.stop") {
        stopScanningInternal()
        stopAdvertisingInternal()
        sessions.clear()
        _peers.value = emptyMap()
        selfGroupHashes8 = emptyList()
        selfUserHash4 = null
        tracer.event("Ble.stopped")
    }

    private fun startAdvertisingInternal() {
        if (advertising) return
        if (selfUserHash4 == null || selfGroupHashes8.isEmpty()) return
        advertising = true

        val params = AdvertisingSetParameters.Builder()
            .setLegacyMode(true)
            .setConnectable(true)
            .setScannable(true)
            .setInterval(cfg.advInterval)
            .setTxPowerLevel(cfg.advTxPowerLevel)
            .build()

        val adv = AdvertiseData.Builder()
            .addServiceUuid(parcelUuid)
            .setIncludeDeviceName(false)
            .build()

        val g0 = selfGroupHashes8.first()
        val sr0 = AdvertiseData.Builder()
            .addServiceData(parcelUuid, buildServiceData(g0, selfUserHash4)!!)
            .build()

        val cb = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
                if (status == 0) {
                    advertisingSet = set
                    if (selfGroupHashes8.size > 1) startRotationLoop()
                } else advertising = false
            }
        }
        advSetCallback = cb
        advertiser?.startAdvertisingSet(params, adv, sr0, null, null, cb)
    }

    private fun startRotationLoop() {
        rotateJob?.cancel()
        rotateJob = externalScope.launch {
            var idx = 0
            while (advertising && selfGroupHashes8.isNotEmpty()) {
                val set = advertisingSet ?: break
                val gHash = selfGroupHashes8[idx % selfGroupHashes8.size]
                val sr = AdvertiseData.Builder()
                    .addServiceData(parcelUuid, buildServiceData(gHash, selfUserHash4)!!)
                    .build()
                set.setScanResponseData(sr)
                idx++
                delay(cfg.advertiseRotateMillis)
            }
        }
    }

    private fun stopAdvertisingInternal() {
        if (!advertising) return
        advertising = false
        rotateJob?.cancel()
        advertisingSet = null
        advSetCallback?.let { advertiser?.stopAdvertisingSet(it) }
        advSetCallback = null
    }

    private fun startScanningInternal() {
        if (scanning) return
        val filters = listOf(ScanFilter.Builder().setServiceUuid(parcelUuid).build())
        val settings = ScanSettings.Builder().setScanMode(cfg.scanMode).build()
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) = handleScanResult(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach(::handleScanResult)
            }
        }
        scanCallback = cb
        scanner?.startScan(filters, settings, cb)
        scanning = true
    }

    private fun stopScanningInternal() {
        if (!scanning) return
        scanCallback?.let { scanner?.stopScan(it) }
        scanCallback = null
        scanning = false
    }

    private fun handleScanResult(result: ScanResult) = tracer.span("Scan.handle", mapOf(
        "rssi" to result.rssi,
        "tsNanos" to result.timestampNanos
    )) {
        val record = result.scanRecord ?: return@span
        val data = record.getServiceData(parcelUuid) ?: return@span
        if (data.size < 13 || data[0].toInt() != 1) return@span

        val gHash = data.copyOfRange(1, 9)
        val uHash = data.copyOfRange(9, 13)

        // 🚫 Ignore self by hash
        val selfUser = selfUserHash4
        if (selfUser != null && selfUser.contentEquals(uHash)) return@span

        val addr = result.device?.address
        val myAddr = adapter?.address
        if (addr != null && myAddr != null && addr == myAddr) return@span

        val now = System.currentTimeMillis()
        if (addr != null) {
            val last = recentAddrs[addr]
            if (last != null && now - last < 500) return@span
            recentAddrs[addr] = now
            // if (recentAddrs.size > 100) recentAddrs.remove(recentAddrs.keys.first())
        }

       // if (result.rssi < cfg.farThresholdRssi) return@span

        val groups = selfGroupHashes8
        if (groups.isEmpty() || groups.none { it.contentEquals(gHash) }) return@span

        val rssi = result.rssi
        val gKey = gHash.toHex()
        val uKey = uHash.toHex()
        val composite = "$gKey:$uKey"

        PeerDiscovery.markSeen(composite)
        val prev = _peers.value[composite]
        val ema = smoothRssi(prev?.rssiEma ?: rssi, rssi, cfg.rssiAlpha)
        _peers.value = _peers.value.toMutableMap().apply {
            put(composite, Peer(uKey, gKey, ema, now))
        }

        // --- Track sessions ---
        BleSessionRegistry.markActive(gKey, uKey)  // 🔥 update registry for scorer

        var s = sessions[composite]
        if (s == null) {
            s = Session(uKey, gKey, now, ema, now, if (ema >= cfg.nearThresholdRssi) 1 else 0)
            sessions[composite] = s
        } else {
            s.lastRssiEma = ema
            s.lastSeenAt = now
        }

        trimStaleSessions(now)

        if (ema >= cfg.nearThresholdRssi) {
            if (s.consecutiveNear < Int.MAX_VALUE) s.consecutiveNear++
            if (s.consecutiveNear == cfg.enterStableSamples) {
                externalScope.launch { _sessionEvents.emit(SessionEvent.Started(uKey, gKey, now)) }
                s.startedAt = now
                s.awaitingExitSince = null
            } else if (s.consecutiveNear > cfg.enterStableSamples) s.awaitingExitSince = null
        } else if (ema <= cfg.farThresholdRssi) {
            if (s.consecutiveNear >= cfg.enterStableSamples) {
                val firstFar = s.awaitingExitSince ?: run { s.awaitingExitSince = now; now }
                if (now - firstFar >= cfg.exitGraceMillis) {
                    val startedAt = s.startedAt
                    val endedAt = now
                    sessions.remove(composite)
                    externalScope.launch {
                        _sessionEvents.emit(
                            SessionEvent.Ended(
                                uKey, gKey, startedAt, endedAt,
                                max(0, endedAt - startedAt)
                            )
                        )
                    }
                    BleSessionRegistry.clearInactive(gKey, uKey)  // 🔥 clear when ended
                }
            } else {
                s.consecutiveNear = 0
                s.awaitingExitSince = null
            }
        } else s.awaitingExitSince = null
    }

    private fun trimStaleSessions(now: Long) {
        val updated = _peers.value.toMutableMap()
        for ((key, peer) in _peers.value) {
            if (now - peer.lastSeenAt > cfg.stalenessMillis) updated.remove(key)
        }
        if (updated.size != _peers.value.size) _peers.value = updated

        val it = sessions.entries.iterator()
        while (it.hasNext()) {
            val (compositeKey, s) = it.next() // Get the key and the session object
            if (now - s.lastSeenAt > cfg.stalenessMillis) {
                Log.d(TAG, "Session timed out for ${s.userKey} due to staleness.")

                // 1. EMIT THE ENDED EVENT
                externalScope.launch {
                    _sessionEvents.emit(
                        SessionEvent.Ended(
                            s.userKey,
                            s.groupKey,
                            s.startedAt,
                            s.lastSeenAt, // Use lastSeenAt as the end time
                            max(0, s.lastSeenAt - s.startedAt)
                        )
                    )
                }

                // 2. CLEAR THE PEER FROM THE REGISTRY
                BleSessionRegistry.clearInactive(s.groupKey, s.userKey)

                // 3. REMOVE THE SESSION
                it.remove()
            }
        }
    }

    private fun buildServiceData(g: ByteArray?, u: ByteArray?): ByteArray? {
        if (g == null || u == null) return null
        return ByteBuffer.allocate(13).apply {
            put(1)
            put(g)
            put(u)
        }.array()
    }

    private fun smoothRssi(prev: Int, current: Int, alpha: Float): Int {
        val out = (alpha * current + (1 - alpha) * prev)
        return min(20, max(-127, out.toInt()))
    }

    companion object {
        private const val TAG = "BleProximityManager"

        fun shortHash64(input: String): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(input.toByteArray()).copyOf(8)

        fun shortHash32(input: String): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(input.toByteArray()).copyOf(4)

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}

/* ---------- Tracer ---------- */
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
