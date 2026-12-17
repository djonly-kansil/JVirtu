plugins {
  alias(libs.plugins.android.application)
}

android {
  namespace = "com.jvirtu.fixture.basic"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.jvirtu.fixture.basic"
    minSdk = 33
    targetSdk = 33
    versionCode = 1
    versionName = "1.0.0-fixture"
  }

  buildTypes {
    release {
      isMinifyEnabled = false
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
}

dependencies {
  // Intentionally zero AndroidX/Compose dependencies so the basic fixture tests
  // pure Android framework Application, Activity, Resources, SQLite, Service,
  // BroadcastReceiver, ContentProvider, and WebView behavior inside JVirtu.
}
