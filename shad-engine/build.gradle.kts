// xArt Sh 1.11 — the real Shad engine (ported from v1.10 unchanged).
//
// This module is the ONLY place where Shad servers are spoken to: login/session,
// accounts, chats, messages, sync, security and the Shad transport/protocol.
// It contains no Telegram code, no TDLib, no native libraries and no UI.
// See docs/TGX_NATIVE_MIGRATION_PLAN.md and docs/ADAPTER_MAPPING.md.
plugins {
  id("java-toolchain-convention")
  // v1.10's engine is Kotlin 2.x; this module uses the Kotlin Android plugin
  // without the SDK flavor dimension (it is a plain JVM/Android library).
  id("org.jetbrains.kotlin.android")
  id("org.jetbrains.kotlin.plugin.serialization")
  id("com.google.devtools.ksp")
}

android {
  namespace = "com.xart.sh.manager.engine"
  compileSdk = 37

  defaultConfig {
    minSdk = 26
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
  }

  buildFeatures {
    buildConfig = false
  }

  lint {
    // Engine is compiled against the v1.10 API levels; keep Telegram X's lint aggressive
    // but do not treat engine warnings as errors.
    abortOnError = false
  }
}

kotlin {
  compilerOptions {
    jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_25
  }
  jvmToolchain(25)
}

dependencies {
  implementation("androidx.core:core-ktx:1.13.1")
  implementation("androidx.annotation:annotation:1.11.0")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
  implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
  implementation("com.squareup.okhttp3:okhttp:5.5.1")
  implementation("androidx.room:room-runtime:2.8.5")
  implementation("androidx.room:room-ktx:2.8.5")
  ksp("androidx.room:room-compiler:2.8.5")
  implementation("androidx.datastore:datastore-preferences:1.1.1")
  implementation("androidx.security:security-crypto:1.1.0")
  implementation("androidx.work:work-runtime-ktx:2.12.0")
}
