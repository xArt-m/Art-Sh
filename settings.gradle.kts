@file:Suppress("UnstableApiUsage", "AvoidApplyPluginMethod")

apply(from = "properties.gradle.kts")

pluginManagement {
  repositories {
    google()
    mavenCentral()
    maven(url = "https://jitpack.io")
  }
}

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
    maven(url = "https://jitpack.io")
    if (extra["huawei"] == true) {
      maven(url = "https://developer.huawei.com/repo/")
    }
  }
}

// xArt Sh 1.11 — Telegram X UI + Shad engine (see docs/TGX_NATIVE_MIGRATION_PLAN.md).
// Removed from the TGX module graph: :tgcalls (VoIP, no Shad API).
// :vkryl:leveldb is kept, but its native leveldbjni is replaced by a pure-Java
// NativeBridge with the same binary encoding (no NDK/leveldb submodule).
rootProject.name = "xart-sh-tgx"
includeBuild("vkryl/annotation")
include(
  ":tdlib",

  ":vkryl:td",
  ":vkryl:android",
  ":vkryl:core",
  ":vkryl:leveldb",

  ":shad-engine",

  ":extension:bridge",
  ":extension:${extra["extension"]}",

  ":stub:fingerprint",

  ":app"
)
if (settingsDir.resolve("tests/.git").exists()) {
  include(
    ":tests:baseline-profile",
    ":tests:core",
    ":tests:ui",
    ":tests:benchmark",
    ":tests:microbenchmark"
  )
}
