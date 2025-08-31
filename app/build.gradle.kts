plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
    alias(libs.plugins.kotlin.compose)
}


android {
    namespace = "net.socially"
    compileSdk = 36


    defaultConfig {
        applicationId = "net.socially"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"


        vectorDrawables.useSupportLibrary = true
    }


    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    kotlinOptions { jvmTarget = "21" }
    kotlin { jvmToolchain(21) }


    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "2.0.0" }


    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}


dependencies {
// Compose BOM (August 2025)
    implementation(platform("androidx.compose:compose-bom:2025.08.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.core:core-ktx:1.13.1")

// Navigation Compose
    implementation("androidx.navigation:navigation-compose:2.9.3")

    implementation("com.google.android.material:material:1.12.0")

// Lifecycle/ViewModel
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.5")


// Activity Compose
    implementation("androidx.activity:activity-compose:1.9.2")


// Firebase BoM (v34+ removes KTX artifacts; use main modules)
//    implementation(platform("com.google.firebase:firebase-bom:34.1.0"))
//    implementation("com.google.firebase:firebase-auth")
//    implementation("com.google.firebase:firebase-firestore")

    // Import the Firebase BoM
    implementation(platform("com.google.firebase:firebase-bom:34.2.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")

    // TODO: Add the dependencies for Firebase products you want to use
    // When using the BoM, don't specify versions in Firebase dependencies
    implementation("com.google.firebase:firebase-analytics")

// Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.google.android.gms:play-services-base:18.7.2")

// Play Services (optional if you use Fused Location etc.)
    implementation(libs.play.services.location)
    implementation(libs.play.services.auth)
    implementation("androidx.datastore:datastore-preferences:1.1.1")
}