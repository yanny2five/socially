package net.socially.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import net.socially.R
import net.socially.ble.BleProximityManager
import net.socially.data.ProximityStore
import java.security.MessageDigest

class ProximityService : Service() {
    private val ble by lazy { BleProximityManager(this) }
    private val store by lazy { ProximityStore() }
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val groupKeyToGroupId = mutableMapOf<String, String>()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val uid = intent.getStringExtra(EXTRA_UID)
                val groups = intent.getStringArrayListExtra(EXTRA_GROUPS) ?: arrayListOf()
                if (uid.isNullOrEmpty()) return START_NOT_STICKY

                scope.launch {
                    // ✅ Wait for FirebaseAuth to be ready before doing anything
                    val auth = FirebaseAuth.getInstance()
                    val user = waitForAuthReady(auth)
                    if (user == null) {
                        Log.w(TAG, "⚠️ ProximityService: No authenticated user yet, delaying startup.")
                        return@launch
                    }

                    groupKeyToGroupId.clear()
                    groups.forEach { gid ->
                        groupKeyToGroupId[shortHash64Hex(gid)] = gid
                    }

                    createChannel()
                    startForeground(NOTIF_ID, buildNotification())

                    store.ensureUserKeyMapping(uid)
                    store.ensureHashMappings(uid, groups)

                    // ✅ Start BLE after auth ready
                    ble.start(uid, groups)
                    Log.d(TAG, "✅ BLE started for $uid groups=$groups")

                    // 🔥 Listen for proximity sessions
                    ble.sessionEvents.onEach { ev ->
                        when (ev) {
                            is BleProximityManager.SessionEvent.Started -> {
                                val realGroupId = groupKeyToGroupId[ev.groupKey] ?: ev.groupKey
                                Log.d(TAG, "🔵 Session started group=$realGroupId gKey=${ev.groupKey}, uKey=${ev.userKey}")
                                ProximityScorer.startScoring(ev.groupKey, ev.userKey, realGroupId)
                            }

                            is BleProximityManager.SessionEvent.Ended -> {
                                Log.d(TAG, "⚪ Session ended gKey=${ev.groupKey}, uKey=${ev.userKey}")
                                ProximityScorer.stopScoring(ev.groupKey, ev.userKey)
                            }
                        }
                    }.launchIn(scope)

                    Log.d(TAG, "ProximityService fully started for uid=${user.uid}, groups=$groups")
                }
            }

            ACTION_STOP -> {
                ble.stop()
                ProximityScorer.stopAll()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                Log.d(TAG, "ProximityService stopped")
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        try { ble.stop() } catch (_: Throwable) {}
        ProximityScorer.stopAll()
        scope.cancel()
        Log.d(TAG, "ProximityService destroyed")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL_ID, "Proximity", NotificationManager.IMPORTANCE_LOW)
            mgr.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_proximity)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Scanning and advertising over Bluetooth")
            .setOngoing(true)
            .build()

    private fun shortHash64Hex(input: String): String {
        val sha = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return sha.copyOf(8).joinToString("") { "%02x".format(it) }
    }

    // ✅ Wait for FirebaseAuth to finish restoring
    private suspend fun waitForAuthReady(auth: FirebaseAuth, maxWaitMs: Long = 8000L): FirebaseAuth? {
        val start = System.currentTimeMillis()
        while (auth.currentUser == null && System.currentTimeMillis() - start < maxWaitMs) {
            delay(200)
        }
        return if (auth.currentUser != null) auth else null
    }

    companion object {
        private const val TAG = "ProximityService"
        private const val CHANNEL_ID = "proximity"
        private const val NOTIF_ID = 42
        const val ACTION_START = "net.socially.service.START"
        const val ACTION_STOP = "net.socially.service.STOP"
        const val EXTRA_UID = "uid"
        const val EXTRA_GROUPS = "groups"
    }
}
