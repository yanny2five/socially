package net.socially


import android.app.Application
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.ConnectionResult

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        FirebaseApp.initializeApp(this)

        val opts = FirebaseApp.getInstance().options
        Log.d(
            "FirebaseCheck",
            "projectId=${opts.projectId}, appId=${opts.applicationId}, apiKey=${opts.apiKey}"
        )

        // Health check (Application scope: log only)
        val status = GoogleApiAvailability.getInstance()
            .isGooglePlayServicesAvailable(this) // <-- use application Context
        val human = when (status) {
            ConnectionResult.SUCCESS -> "SUCCESS"
            ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED -> "UPDATE_REQUIRED"
            ConnectionResult.SERVICE_MISSING -> "MISSING"
            ConnectionResult.SERVICE_DISABLED -> "DISABLED"
            else -> "code=$status"
        }
        Log.i("GMS", "Play services status: $human")

        // Kotlin
        Log.d("PkgCheck", "packageName=${applicationContext.packageName}")
    }
}