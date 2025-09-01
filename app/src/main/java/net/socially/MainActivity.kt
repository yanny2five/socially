package net.socially


import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import net.socially.nav.AppNav
import net.socially.service.ProximityService


class MainActivity : ComponentActivity() {


    private val requestPerms = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { res ->
        Log.d(TAG, "perm results=$res")
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Surface(color = MaterialTheme.colorScheme.background) {
                AppNav(
                    onStartProximity = { uid, groups ->
                        ensureRuntimePermissions()
                        startProximityService(uid, groups)
                    },
                    onStopProximity = { stopProximityService() },
                    onSignOut = {
                        FirebaseAuth.getInstance().signOut()
                        stopProximityService()
                    }
                )
            }
        }
    }


    private fun ensureRuntimePermissions() {
        val wanted = buildList {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
        requestPerms.launch(wanted)


        val mgr = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        if (mgr.adapter?.isEnabled != true) {
            Log.w(TAG, "Bluetooth is disabled; user must enable from system settings")
        }
    }


    private fun startProximityService(uid: String, groups: List<String>) {
        val intent = Intent(this, ProximityService::class.java).apply {
            action = ProximityService.ACTION_START
            putExtra(ProximityService.EXTRA_UID, uid)
            putStringArrayListExtra(ProximityService.EXTRA_GROUPS, ArrayList(groups))
        }
        ContextCompat.startForegroundService(this, intent)
    }


    private fun stopProximityService() {
        val intent = Intent(this, ProximityService::class.java).apply {
            action = ProximityService.ACTION_STOP
        }
        ContextCompat.startForegroundService(this, intent)
    }


    companion object { private const val TAG = "MainActivity" }
}