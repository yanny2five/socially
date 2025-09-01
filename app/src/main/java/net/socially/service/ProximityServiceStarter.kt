package net.socially.service


import android.content.Context
import android.content.Intent
import android.os.Build


fun Context.startProximity(uid: String, groups: List<String>) {
    val i = Intent(this, ProximityService::class.java).apply {
        action = ProximityService.ACTION_START
        putExtra(ProximityService.EXTRA_UID, uid)
        putStringArrayListExtra(ProximityService.EXTRA_GROUPS, ArrayList(groups))
    }
    if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
}


fun Context.stopProximity() {
    val i = Intent(this, ProximityService::class.java).apply { action = ProximityService.ACTION_STOP }
    if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
}