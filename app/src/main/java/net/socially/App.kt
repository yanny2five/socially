package net.socially


import android.app.Application
import android.util.Log
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.firebase.FirebaseApp


class App : Application() {
    override fun onCreate() {
        super.onCreate()
        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                FirebaseApp.initializeApp(this)
            }
            val opts = FirebaseApp.getInstance().options
            Log.d("FirebaseCheck", "projectId=${opts.projectId}, appId=${opts.applicationId}")
        } catch (t: Throwable) {
            Log.w(TAG, "Firebase init check failed", t)
        }


        val status = GoogleApiAvailability.getInstance()
            .isGooglePlayServicesAvailable(this)
        val human = when (status) {
            ConnectionResult.SUCCESS -> "SUCCESS"
            ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED -> "UPDATE_REQUIRED"
            ConnectionResult.SERVICE_MISSING -> "MISSING"
            ConnectionResult.SERVICE_DISABLED -> "DISABLED"
            else -> "code=$status"
        }
        Log.i(TAG, "Play services status: $human")
        Log.d(TAG, "packageName=${applicationContext.packageName}")
    }
    companion object { private const val TAG = "App" }
}