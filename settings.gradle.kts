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
// Removed from the TGX module graph: :tgcalls (VoIP, no Shad API) and
// :vkryl:leveldb (needs android-ndk/leveldb submodule, only used as local cache
// in Settings/DisplayInformation/N/TGBackground and replaced in the bridge step).
rootProject.name = "xart-sh-tgx"
includeBuild("vkryl/annotation")
include(
  ":tdlib",

  ":vkryl:td",
  ":vkryl:android",
  ":vkryl:core",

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
