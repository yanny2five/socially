package com.socially.proxymity.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.socially.proxymity.R
import com.socially.proxymity.ble.BleProximityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class ProximityService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var ble: BleProximityManager

    override fun onCreate() {
        super.onCreate()
        ble = BleProximityManager(this, scope)
        createChannel()
        startForeground(
            NOTIFICATION_ID,
            buildNotification("Scanning for nearby group members…")
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val uid = intent?.getStringExtra(EXTRA_UID) ?: return START_NOT_STICKY
        val groupId = intent.getStringExtra(EXTRA_GROUP_ID) ?: return START_NOT_STICKY
        // Start BLE (advertising + scanning) with new API
        ble.start(uid, groupId)
        return START_STICKY
    }

    override fun onDestroy() {
        ble.stop()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Proximity",
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
        }
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_proximity)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "proximity"
        const val NOTIFICATION_ID = 42

        const val EXTRA_UID = "uid"
        const val EXTRA_GROUP_ID = "groupId"
    }
}
