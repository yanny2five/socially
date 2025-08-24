package com.socially.proxymity


import android.app.Application
import android.util.Log
import com.google.firebase.FirebaseApp


class App : Application() {
    override fun onCreate() {
        super.onCreate()
        FirebaseApp.initializeApp(this)

        val opts = FirebaseApp.getInstance().options
        Log.d("FirebaseCheck", "projectId=${opts.projectId}, appId=${opts.applicationId}, apiKey=${opts.apiKey}")
    }
}