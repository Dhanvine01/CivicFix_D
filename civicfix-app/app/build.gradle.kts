plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.google.devtools.ksp)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.civicfix.app"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    buildConfigField("String", "DEFAULT_BASE_URL", "\"http://10.0.2.2:3000/\"")
    val osmTileUrl = (project.findProperty("CIVICFIX_OSM_TILE_URL") as? String)
      ?: "https://tile.openstreetmap.org/{z}/{x}/{y}.png"
    val osmAttribution = (project.findProperty("CIVICFIX_OSM_ATTRIBUTION") as? String)
      ?: "© OpenStreetMap contributors"
    buildConfigField("String", "OSM_TILE_URL", "\"$osmTileUrl\"")
    buildConfigField("String", "OSM_TILE_ATTRIBUTION", "\"$osmAttribution\"")
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
    debug {
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = false
    viewBinding = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Unused template dependencies (Compose, Room, Firebase) are commented out to keep APK lean.
dependencies {
  // Core Android Views + Material Design 3 + ViewBinding
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.appcompat)
  implementation(libs.google.material)
  implementation(libs.androidx.constraintlayout)
  implementation(libs.androidx.activity.ktx)
  implementation(libs.androidx.fragment.ktx)
  implementation(libs.androidx.recyclerview)
  implementation(libs.androidx.swiperefreshlayout)

  // Lifecycle & Coroutines
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.ktx)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)

  // Networking (Retrofit + OkHttp + Moshi)
  implementation(libs.retrofit)
  implementation(libs.converter.moshi)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.logging.interceptor)
  "ksp"(libs.moshi.kotlin.codegen)

  // Authenticated Image Loading (Coil for Android Views)
  implementation(libs.coil)

  // Keystore-backed EncryptedSharedPreferences for JWT Storage
  implementation(libs.androidx.security.crypto)

  // Location & MapLibre OpenStreetMap SDK (no Google Maps API key required)
  implementation(libs.play.services.location)
  implementation(libs.maplibre.android.sdk)

  // Unused Compose / Room / Firebase dependencies intentionally disabled:
  // implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.compose.material3)
  // implementation(libs.androidx.room.ktx)
  // implementation(libs.androidx.room.runtime)
  // implementation(libs.firebase.ai)
  // implementation(libs.firebase.firestore)
  // implementation(libs.firebase.auth)

  // Unit & Robolectric Tests
  testImplementation(libs.junit)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)

  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
}
