plugins {
  id("java-toolchain-convention")
  id(libs.plugins.android.library.get().pluginId)
  id("tgx-module")
}

dependencies {
  implementation(libs.androidx.annotation)
}

android {
  namespace = "me.vkryl.leveldb"

  defaultConfig {
    consumerProguardFiles("consumer-rules.pro")
  }

  // xArt Sh 1.11: leveldbjni (CMake + android-ndk/leveldb submodule) is NOT built.
  // NativeBridge.java is a pure-Java, same-encoding replacement (see TGX_NATIVE_AUDIT.md).

  buildFeatures {
    buildConfig = true
  }
}