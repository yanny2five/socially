package net.socially

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import net.socially.nav.AppNav
import net.socially.service.startProximityService

class MainActivity : ComponentActivity() {

    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }

    private val requestPerms =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grantMap ->
            if (allNearbyGranted()) {
                ensureBluetoothThenStart()
            } else {
                Log.w(TAG, "Permissions denied: $grantMap")
            }
        }

    private val requestEnableBt =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val adapter = bluetoothAdapter()
            if (adapter?.isEnabled == true) {
                maybeStartProximityWithAllGroups()
            } else {
                Log.w(TAG, "Bluetooth not enabled by user.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNearbyPermissions()

        setContent {
            MaterialTheme {
                Surface { AppNav() }
            }
        }
    }

    // ----- Permissions -----

    private fun requestNearbyPermissions() {
        val missing = requiredPerms().filterNot { isGranted(it) }
        if (missing.isNotEmpty()) {
            requestPerms.launch(missing.toTypedArray())
        } else {
            ensureBluetoothThenStart()
        }
    }

    private fun requiredPerms(): List<String> {
        val p = mutableListOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT
        )
        if (Build.VERSION.SDK_INT <= 30) {
            p += listOf(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
            // If needed on Android 10–11:
            // p += Manifest.permission.ACCESS_BACKGROUND_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33) {
            p += Manifest.permission.POST_NOTIFICATIONS
        }
        return p
    }

    private fun isGranted(perm: String): Boolean =
        ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED

    private fun allNearbyGranted(): Boolean = requiredPerms().all(::isGranted)

    // ----- Bluetooth enable flow -----

    private fun ensureBluetoothThenStart() {
        val adapter = bluetoothAdapter()
        if (adapter == null) {
            Log.e(TAG, "BluetoothAdapter not available on this device.")
            return
        }
        if (adapter.isEnabled) {
            maybeStartProximityWithAllGroups()
        } else {
            requestEnableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }
    }

    private fun bluetoothAdapter(): BluetoothAdapter? =
        (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    // ----- Start ProximityService with FULL group list -----

    private fun maybeStartProximityWithAllGroups() {
        val user = auth.currentUser
        if (user == null) {
            Log.w(TAG, "No Firebase user (not signed in); not starting ProximityService.")
            return
        }
        lifecycleScope.launch {
            val groups = fetchUserGroups(user.uid)
            if (groups.isEmpty()) {
                Log.w(TAG, "No groups for uid=${user.uid}; not starting service.")
                return@launch
            }
            startProximityService(user.uid, groups)
            Log.d(TAG, "ProximityService started uid=${user.uid.take(6)}… groups=${groups.size}")
        }
    }

    /** Reads users/{uid}.groups (array of strings). */
    private suspend fun fetchUserGroups(uid: String): List<String> {
        return try {
            val snap = db.collection("users").document(uid).get().await()
            val raw = snap.get("groups") as? List<*>
            raw?.filterIsInstance<String>()
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                ?: emptyList()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to fetch groups for $uid", t)
            emptyList()
        }
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}
