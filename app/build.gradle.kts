plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
    alias(libs.plugins.kotlin.compose)
}


android {
    namespace = "com.socially.proxymity"
    compileSdk = 36


    defaultConfig {
        applicationId = "com.socially.proxymity"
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
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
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

    implementation(platform("com.google.firebase:firebase-bom:33.15.0"))
    implementation("com.google.firebase:firebase-analytics-ktx")
    implementation("com.google.firebase:firebase-auth-ktx")
    implementation("com.google.firebase:firebase-firestore-ktx")

// Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")


// Play Services (optional if you use Fused Location etc.)
    implementation(libs.play.services.location)
    implementation(libs.play.services.auth)
}