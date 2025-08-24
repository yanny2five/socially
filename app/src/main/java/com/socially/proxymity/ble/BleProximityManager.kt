package com.socially.proxymity.ble

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.os.ParcelUuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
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

/**
 * BLE advertise + scan manager for proximity discovery.
 *
 * ADVERTISING PAYLOAD (service data):
 * [0]     : version (1)
 * [1..8]  : groupHash(8)
 * [9..16] : userHash(8)
 *
 * We use short hashes for privacy; app code matches by groupHash and uses userHash as peer key.
 */
class BleProximityManager(
    private val context: Context,
    private val externalScope: CoroutineScope = CoroutineScope(Dispatchers.Default)
) {

    // ---------- Public configuration ----------
    data class Config(
        val serviceUuid: UUID = UUID.fromString("c0b64c84-2c6f-4a0b-9f8a-3a6b1e3a9f55"),
        val scanMode: Int = ScanSettings.SCAN_MODE_BALANCED,
        // Proximity rules
        val nearThresholdRssi: Int = -70,         // consider "close" at or above this RSSI
        val farThresholdRssi: Int = -80,          // consider "far" below this RSSI
        val enterStableSamples: Int = 2,          // consecutive samples to confirm "near"
        val exitGraceMillis: Long = 7_000L,       // must remain far this long to end session
        // Smoothing
        val rssiAlpha: Float = 0.35f,             // EMA smoothing factor (0..1)
        val stalenessMillis: Long = 12_000L       // if not seen in this window, treat as stale
    )

    // Exposed model
    data class Peer(
        val userKey: String,     // hex of userHash (8 bytes -> 16 hex chars)
        val groupKey: String,    // hex of groupHash
        val rssiEma: Int,        // smoothed RSSI
        val lastSeenAt: Long
    )

    sealed class SessionEvent {
        data class Started(
            val userKey: String,
            val groupKey: String,
            val startedAt: Long
        ) : SessionEvent()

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

    private var advCallback: AdvertiseCallback? = null
    private var scanCallback: ScanCallback? = null

    private var advertiseJob: Job? = null
    private var scanning = false
    private var advertising = false

    private val cfg = Config()
    private val parcelUuid = ParcelUuid(cfg.serviceUuid)

    // Peers (live) and session state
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

    // Active sessions keyed by userKey
    private val sessions = LinkedHashMap<String, Session>()

    // We also expose session start/end events
    private val _sessionEvents = MutableSharedFlow<SessionEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val sessionEvents: SharedFlow<SessionEvent> = _sessionEvents

    // Current identity (what we advertise)
    private var selfUserHash: ByteArray? = null
    private var selfGroupHash: ByteArray? = null

    // ---------- Public API ----------

    /**
     * Begin advertising and scanning. Provide your raw identifiers; we will short-hash them.
     */
    fun start(uid: String, primaryGroupId: String) {
        val a = requireNotNull(adapter) { "BluetoothAdapter not available" }
        if (!a.isEnabled) throw IllegalStateException("Bluetooth is disabled")
        selfUserHash = shortHash(uid)
        selfGroupHash = shortHash(primaryGroupId)

        startAdvertisingInternal()
        startScanningInternal()
    }

    fun stop() {
        stopScanningInternal()
        stopAdvertisingInternal()
        sessions.clear()
        _peers.value = emptyMap()
    }

    // ---------- Advertising ----------

    private fun startAdvertisingInternal() {
        if (advertising) return
        val svcData = buildServiceData(selfGroupHash, selfUserHash) ?: return

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(false)
            .build()

        val data = AdvertiseData.Builder()
            .addServiceUuid(parcelUuid)
            .addServiceData(parcelUuid, svcData)
            .setIncludeDeviceName(false)
            .build()

        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                advertising = true
            }
            override fun onStartFailure(errorCode: Int) {
                advertising = false
            }
        }
        advCallback = cb
        advertiseJob?.cancel()
        advertiseJob = externalScope.launch {
            advertiser?.startAdvertising(settings, data, cb)
        }
    }

    private fun stopAdvertisingInternal() {
        if (!advertising) return
        advCallback?.let { cb ->
            advertiser?.stopAdvertising(cb)
        }
        advCallback = null
        advertising = false
        advertiseJob?.cancel()
        advertiseJob = null
    }

    // ---------- Scanning ----------

    private fun startScanningInternal() {
        if (scanning) return
        val filters = listOf(ScanFilter.Builder().setServiceUuid(parcelUuid).build())
        val settings = ScanSettings.Builder()
            .setScanMode(cfg.scanMode)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handleScanResult(result)
            }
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
        scanCallback?.let { cb -> scanner?.stopScan(cb) }
        scanCallback = null
        scanning = false
    }

    // ---------- Scan processing & session logic ----------

    private fun handleScanResult(result: ScanResult) {
        val record = result.scanRecord ?: return
        val data = record.getServiceData(parcelUuid) ?: return
        if (data.size < 1 + 8 + 8) return
        val version = data[0].toInt()
        if (version != 1) return

        val gHash = data.copyOfRange(1, 9)
        val uHash = data.copyOfRange(9, 17)
        val now = System.currentTimeMillis()

        // Only track peers in the same group as us (optional, but typical)
        val selfG = selfGroupHash ?: return
        if (!gHash.contentEquals(selfG)) return

        val rssi = result.rssi
        val gKey = gHash.toHex()
        val uKey = uHash.toHex()

        // Update peers list with smoothed RSSI
        val prevPeer = _peers.value[uKey]
        val ema = smoothRssi(prevPeer?.rssiEma ?: rssi, rssi, cfg.rssiAlpha)
        _peers.value = _peers.value.toMutableMap().apply {
            put(uKey, Peer(userKey = uKey, groupKey = gKey, rssiEma = ema, lastSeenAt = now))
        }

        // Session state machine
        var s = sessions[uKey]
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
            sessions[uKey] = s
        } else {
            s.lastRssiEma = ema
            s.lastSeenAt = now
        }

        // If stale peers weren't seen for a long time, consider them for exit handling
        trimStaleSessions(now)

        // Transition logic
        if (ema >= cfg.nearThresholdRssi) {
            // Close enough: increment near counter
            if (s.consecutiveNear < Int.MAX_VALUE) s.consecutiveNear++
            // Confirm start when stable
            if (s.consecutiveNear == cfg.enterStableSamples) {
                // Fire START event
                externalScope.launch {
                    _sessionEvents.emit(SessionEvent.Started(uKey, gKey, now))
                }
                s.startedAt = now
                s.awaitingExitSince = null
            } else if (s.consecutiveNear > cfg.enterStableSamples) {
                // already in session; reset exit timer if we were in exit grace
                s.awaitingExitSince = null
            }
        } else if (ema <= cfg.farThresholdRssi) {
            // Far: only end if we were already confirmed "near"
            if (s.consecutiveNear >= cfg.enterStableSamples) {
                val firstFar = s.awaitingExitSince ?: run {
                    s.awaitingExitSince = now
                    now
                }
                if (now - firstFar >= cfg.exitGraceMillis) {
                    // End session
                    val startedAt = s.startedAt
                    val endedAt = now
                    sessions.remove(uKey)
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
                    // Drop from peers soon; keep the peer entry for UI for a short time
                }
            } else {
                // Not yet confirmed near → reset counters
                s.consecutiveNear = 0
                s.awaitingExitSince = null
            }
        } else {
            // Between near & far thresholds: do nothing special, keep current state
            s.awaitingExitSince = null
        }
    }

    private fun trimStaleSessions(now: Long) {
        // Remove stale peers entries
        val updatedPeers = _peers.value.toMutableMap()
        for ((key, peer) in _peers.value) {
            if (now - peer.lastSeenAt > cfg.stalenessMillis) {
                updatedPeers.remove(key)
            }
        }
        if (updatedPeers.size != _peers.value.size) {
            _peers.value = updatedPeers
        }

        // For sessions that never stabilized, drop if stale
        val it = sessions.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            var s = entry.value
            if (now - s.lastSeenAt > cfg.stalenessMillis) {
                // If session was confirmed (consecutiveNear >= enterStableSamples), emit Ended.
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
                }
                it.remove()
            }
        }
    }

    // ---------- Helpers ----------

    private fun buildServiceData(gHash: ByteArray?, uHash: ByteArray?): ByteArray? {
        val gh = gHash ?: return null
        val uh = uHash ?: return null
        return ByteBuffer.allocate(1 + 8 + 8).apply {
            put(1)     // version
            put(gh)    // 8 bytes
            put(uh)    // 8 bytes
        }.array()
    }

    private fun smoothRssi(prev: Int, current: Int, alpha: Float): Int {
        val a = alpha.coerceIn(0f, 1f)
        val out = (a * current + (1 - a) * prev)
        // Clamp to plausible range
        return min(20, max(-127, out.toInt()))
    }

    companion object {
        fun shortHash(input: String): ByteArray {
            val sha = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            return sha.copyOf(8)
        }

        private fun ByteArray.toHex(): String =
            joinToString("") { b -> "%02x".format(b) }
    }
}
