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
import net.socially.R
import net.socially.ble.BleProximityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import net.socially.data.ProximityStore

class ProximityService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var ble: BleProximityManager

    override fun onCreate() {
        super.onCreate()
        ble = BleProximityManager(this, scope) // Tracing is built-in

        // NEW: init and attach store so UI can observe
        ProximityStore.init(
            context = this,
            scope = scope,
            firebaseAuth = FirebaseAuth.getInstance(),
            firestore = FirebaseFirestore.getInstance()
        )
        ProximityStore.attachBle(ble)

        createChannel()
        startForeground(
            NOTIFICATION_ID,
            buildNotification("Starting proximity discovery…")
        )
        Log.d(TAG, "Service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val uid = intent?.getStringExtra(EXTRA_UID) ?: return START_NOT_STICKY

        // Accept either a list extra or a single group extra for backwards-compat
        val groups: List<String> = when {
            intent.hasExtra(EXTRA_GROUP_IDS) ->
                intent.getStringArrayListExtra(EXTRA_GROUP_IDS)?.filterNotNull().orEmpty()
            intent.hasExtra(EXTRA_GROUP_ID) ->
                listOfNotNull(intent.getStringExtra(EXTRA_GROUP_ID))
            else -> emptyList()
        }
        if (groups.isEmpty()) return START_NOT_STICKY

        // 1) Ensure reverse-index docs exist so UI can resolve hash -> real IDs
        ProximityStore.ensureHashMappings(uid, groups)

        // 2) Start BLE (advertising + scanning) using hashes under the hood
        ble.start(uid, groups)

        return START_STICKY
    }


    override fun onDestroy() {
        ble.stop()
        scope.cancel()
        Log.d(TAG, "Service destroyed")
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
        private const val TAG = "ProximityService"

        const val CHANNEL_ID = "proximity"
        const val NOTIFICATION_ID = 42

        const val EXTRA_GROUPS = "groups" // ArrayList<String>

        // ...
        const val EXTRA_UID = "uid"
        const val EXTRA_GROUP_ID = "groupId"          // legacy single
        const val EXTRA_GROUP_IDS = "groupIds"        // preferred: ArrayList<String>

    }
}
