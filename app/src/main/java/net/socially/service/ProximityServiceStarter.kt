// ProximityServiceStarter.kt
package net.socially.service

import android.content.Context
import android.content.Intent
import android.os.Build

fun Context.startProximityService(uid: String, groups: List<String>) {
    val intent = Intent(this, ProximityService::class.java).apply {
        putExtra(ProximityService.EXTRA_UID, uid)
        putStringArrayListExtra(ProximityService.EXTRA_GROUPS, ArrayList(groups))
    }
    if (Build.VERSION.SDK_INT >= 26) {
        startForegroundService(intent)
    } else {
        startService(intent)
    }
}

fun Context.stopProximityService() {
    stopService(Intent(this, ProximityService::class.java))
}
