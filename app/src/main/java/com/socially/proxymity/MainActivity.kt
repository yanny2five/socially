package com.socially.proxymity


import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.socially.proxymity.nav.AppNav


class MainActivity : ComponentActivity() {
    private val requestPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNearbyPermissions()


        setContent {
            MaterialTheme {
                Surface { AppNav() }
            }
        }
    }


    private fun requestNearbyPermissions() {
        val perms = mutableListOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
        if (Build.VERSION.SDK_INT <= 30) {
            perms += listOf(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
            // Only if you want scanning while the app is NOT visible on Android 10–11:
            // perms += Manifest.permission.ACCESS_BACKGROUND_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33) {
            perms += Manifest.permission.POST_NOTIFICATIONS
        }
        requestPerms.launch(perms.toTypedArray())
    }

}