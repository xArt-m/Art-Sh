@file:Suppress("UnstableApiUsage", "AvoidApplyPluginMethod")

import androidx.baselineprofile.gradle.consumer.BaselineProfileConsumerExtension
import com.android.build.api.variant.BuildConfigField
import com.android.build.api.variant.impl.VariantOutputImpl
import com.android.build.gradle.tasks.ExternalNativeBuildTask
import org.gradle.kotlin.dsl.support.uppercaseFirstChar
import tgx.gradle.*
import tgx.gradle.source.BinarySource
import tgx.gradle.source.GitInformationSource
import tgx.gradle.task.*
import java.util.*

plugins {
  id("java-toolchain-convention")
  id(libs.plugins.android.application.get().pluginId)
  id(libs.plugins.androidx.baselineprofile.get().pluginId)
  id("tgx-config")
  id("tgx-module")
}

val config = tgxConfig.config.get()
val customGoogleServices = config.googleServicesFile?.let { rootDir.resolve(it) }
val usedGoogleServices = customGoogleServices ?: file("google-services.json")
if (customGoogleServices != null && !customGoogleServices.exists()) {
  fatal("google_services.file: ${customGoogleServices.path} doesn't exist")
}
val hasFirebaseMessaging = (customGoogleServices != null || !config.isExperimentalBuild) &&
  hasGoogleServicesClient(usedGoogleServices, config.applicationId)
if (!hasFirebaseMessaging && customGoogleServices != null) {
  val problem = "${customGoogleServices.path} has no client of ${config.applicationId}"
  if (config.applicationId == "org.thunderdog.challegram") {
    fatal("$problem: notifications in the app won't work")
  }
  logger.warn("$problem: pushes of Firebase are off")
}
val useLegacyPackaging = tgxConfig.useLegacyPackaging.get()
val useLegacyNdk = tgxConfig.useLegacyNdk.get()
val globalAbiFilters = tgxConfig.abiFilters.get()
val appliedNdkVersion = if (useLegacyNdk) {
  config.build.legacyNdkVersion
} else {
  config.build.primaryNdkVersion
}
// xArt Sh (1.11): no NDK/JNI build is performed, so the NDK version never raises minSdk.
val ndkMinSdkVersion = 0
// Taken also when only arm ABIs are built, which don't need it, so that the arguments of CMake,
// which name the folder of its build, don't depend on -Pabi
val nasm = providers.of(BinarySource::class) {
  parameters {
    name.set("nasm")
    msys2Dir.set(msys2Directory(config.msys2Dir))
    required.set(globalAbiFilters.any { it == "x86" || it == "x86_64" })
  }
}.orNull

val validateGitSetupTask = tasks.register<ValidateGitSetupTask>("validateGitSetup") {
  group = "Setup"
  description = "Ensures git modules and LFS objects are fetched correctly"

  mainDir.set(layout.projectDirectory.dir(".."))
  gitmodulesFile.set(layout.projectDirectory.file("../.gitmodules"))
  submoduleMarkers.from(providers.fileContents(
    layout.projectDirectory.file("../.gitmodules")
  ).asText.map { gitmodules ->
    Regex("""^\s*path\s*=\s*(.+)$""", RegexOption.MULTILINE)
      .findAll(gitmodules).map { it.groupValues[1].trim() }.map { "../$it/.git" }.toList()
  })
  lfsFiles.from(
    layout.projectDirectory.dir(
      "../tdlib/src/main/libs"
    ).asFileTree.matching {
      include("*/*/*/*.so")
    },
    layout.projectDirectory.dir(
      "../tdlib/openssl"
    ).asFileTree.matching {
      include("*/*/*/lib/libcryptox.so")
      include("*/*/*/lib/libsslx.so")
    }
  )
}

val generateThemes = tasks.register<GenerateThemesTask>("generateThemes") {
  group = "Setup"
  description = "Generates fresh ids, theme resources and utility methods based on current theme files"
  // Input
  colorsAndProperties.set(layout.projectDirectory.file(
    "src/main/other/themes/colors-and-properties.xml"
  ))
  themeFiles.from(layout.projectDirectory.dir(
    "src/main/other/themes"
  ).asFileTree.matching {
    include("*.tgx-theme")
  })
  // Output
  resOutputDir.set(layout.buildDirectory.dir(
    "generated/tgx/themes/res"
  ))
  kotlinOutputDir.set(layout.buildDirectory.dir(
    "generated/tgx/themes/kotlin"
  ))
}
val generateLangFunctions = tasks.register<GenerateLangFunctions>("generateLangFunctions") {
  group = "Setup"
  description = "Generates extra string resources and utility methods based on strings.xml"
  // Input
  stringsXml.set(layout.projectDirectory.file(
    "src/main/res/values/strings.xml"
  ))
  colorIdJava.set(generateThemes.flatMap {
    it.kotlinOutputDir.file(
      "org/thunderdog/challegram/theme/ColorId.kt"
    )
  })
  propertyIdJava.set(generateThemes.flatMap {
    it.kotlinOutputDir.file(
      "org/thunderdog/challegram/theme/PropertyId.kt"
    )
  })
  // Output
  resOutputDir.set(layout.buildDirectory.dir(
    "generated/tgx/strings/res"
  ))
  kotlinOutputDir.set(layout.buildDirectory.dir(
    "generated/tgx/strings/kotlin"
  ))
}
val generateEmojiSetsTask = tasks.register<GenerateEmojiSetsTask>("checkEmojiKeyboard") {
  group = "Setup"
  description = "Checks that all supported emoji can be entered from the keyboard"
  // Input
  emojiCode.set(layout.projectDirectory.file(
    "src/main/java/org/thunderdog/challegram/tool/EmojiCode.java"
  ))
  emojiCodeColored.set(layout.projectDirectory.file(
    "src/main/java/org/thunderdog/challegram/tool/EmojiCodeColored.java"
  ))
  // Output
  kotlinOutputDir.set(layout.buildDirectory.dir(
    "generated/tgx/emojis/kotlin"
  ))
}
val generateExceptions = tasks.register<GenerateExceptionsTask>("updateExceptions") {
  group = "Setup"
  description = "Updates exception class names with the app or TDLib version number in order to have separate group on Google Play Developer Console"
  applicationVersion.set(
    config.applicationVersion
  )
  kotlinOutputDir.set(layout.buildDirectory.dir(
    "generated/tgx/exceptions/kotlin"
  ))
}
val validateApiTokens = tasks.register<ValidateApiTokensTask>("validateApiTokens") {
  group = "Setup"
  description = "Validates some API tokens to make sure they work properly and won't cause problems"
  applicationId.set(
    config.applicationId
  )
  googleServicesJson.fileValue(usedGoogleServices)
}
val fetchLocalizedStrings = tasks.register<FetchLocalizedStringsTask>("fetchLocalizedStrings") {
  group = "Setup"
  description = "Generates and updates all strings.xml resources based on translations.telegram.org"
  builtinStringsFile.set(layout.projectDirectory.file(
    "src/main/other/builtin-strings.txt"
  ))
  resOutputDir.set(layout.buildDirectory.dir(
    "generated/tgx/locales/res"
  ))
  localeFiltersOutputFile.set(layout.buildDirectory.file(
    "generated/tgx/locales/filter.txt"
  ))
}

// xArt Sh (1.11): TGX's patched androidx-media thirdparty submodule is not imported.
// Official AndroidX media3 artifacts are used instead; no native media patching is built.



//noinspection WrongGradleMethod
android {
  namespace = "org.thunderdog.challegram"

  lint {
    disable += arrayOf(
      "MissingTranslation",
      "RtlHardcoded",
      "ClickableViewAccessibility",
      "ViewConstructor",
      "VectorPath",
      "LocaleFolder",
      "StringFormatCount",
      "IconDuplicates",

      "MissingPermission",
      "ScopedStorage",
      "SelectedPhotoAccess",

      "AppCompatCustomView",
      "AppCompatResource",
      "UseCompatLoadingForDrawables",

      // FIXME
      "UnusedResources",
      "ThreadConstraint",
      "SwitchIntDef",
      "WrongConstant"
    )
    checkDependencies = true
  }

  // xArt Sh: app/jni native bundle (ffmpeg/vpx/webp/opus/tgcalls/prisma) is NOT built.
  // See docs/TGX_NATIVE_AUDIT.md / docs/TGX_NATIVE_MIGRATION_PLAN.md (step 1, G2).

  defaultConfig {
    applicationId = config.applicationId
    targetSdk = config.build.targetSdkVersion
    multiDexEnabled = true

    resValue("string", "AppName", config.applicationName)
    resValue("string", "account_type", "${config.applicationId}.sync.account")
    resValue("string", "content_authority", "${config.applicationId}.sync.provider")

    if (hasFirebaseMessaging && customGoogleServices != null) {
      googleServicesValues(customGoogleServices, config.applicationId).forEach { (name, value) ->
        resValue("string", name, value)
      }
    }
    buildConfigBool("FIREBASE_MESSAGING_ENABLED", hasFirebaseMessaging)

    buildConfigString("PROJECT_NAME", config.applicationName)
    buildConfigString("SAFETYNET_API_KEY", config.safetyNetToken)

    buildConfigString("DOWNLOAD_URL", config.appDownloadUrl)
    buildConfigString("GOOGLE_PLAY_URL", config.googlePlayUrl)
    buildConfigString("GALAXY_STORE_URL", config.galaxyStoreUrl)
    buildConfigString("HUAWEI_APPGALLERY_URL", config.huaweiAppGalleryUrl)
    buildConfigString("AMAZON_APPSTORE_URL", config.amazonAppStoreUrl)

    buildConfigString("TGX_EXTENSION", config.extension)

    buildConfigString("JNI_VERSION", config.nativeLibraryVersion)
    buildConfigString("LEVELDB_VERSION", config.leveldbVersion)

    buildConfigString("TDLIB_REMOTE_URL", "https://github.com/tdlib/td")

    buildConfigField("boolean", "EXPERIMENTAL", config.isExperimentalBuild.toString())

    buildConfigInt("TARGET_SDK_INT", config.build.targetSdkVersion)

    buildConfigInt("TELEGRAM_API_ID", config.telegramApiId)
    buildConfigString("TELEGRAM_API_HASH", config.telegramApiHash)

    buildConfigString("TELEGRAM_RESOURCES_CHANNEL", Telegram.RESOURCES_CHANNEL)
    buildConfigString("TELEGRAM_UPDATES_CHANNEL", Telegram.UPDATES_CHANNEL)

    buildConfigInt("EMOJI_VERSION", config.emojiVersion)
    buildConfigString("EMOJI_BUILTIN_ID", Emoji.BUILTIN_ID)

    buildConfigString("LANGUAGE_PACK", Telegram.LANGUAGE_PACK)

    buildConfigString("THEME_FILE_EXTENSION", App.THEME_EXTENSION)

    buildConfigString("OPUS_DNN_WEIGHTS_ASSET", Config.OPUS_DNN_WEIGHTS_ASSET)

    // Migrated from abi flavors

    buildConfigString("NDK_VERSION", "none")
    buildConfigBool("SHARED_STL", true)
    buildConfigBool("WEBP_ENABLED", true)

    // Library versions in BuildConfig.java

    // xArt Sh (1.11): TDlib source tree is not imported; no TDLib native library exists.
    buildConfigString("TDLIB_VERSION", "none")
    buildConfigString("TDLIB_REMOTE_URL", config.sourceCodeUrl)

    val tgxGitVersionProvider = providers.of(GitInformationSource::class) {
      parameters.module = layout.projectDirectory
    }
    val tgxGit = tgxGitVersionProvider.get()

    val sourcesUrl = config.sourceCodeUrl.takeIf {
      it.isNotEmpty()
    } ?: tgxGit.remoteUrl
    buildConfigString("REMOTE_URL", tgxGit.remoteUrl)
    buildConfigString("COMMIT_URL", tgxGit.commitUrl)
    buildConfigString("COMMIT", tgxGit.commitHashShort)
    buildConfigString("COMMIT_FULL", tgxGit.commitHashLong)
    buildConfigLong("COMMIT_DATE", tgxGit.commitDate)
    buildConfigString("SOURCES_URL", sourcesUrl)

    buildConfigField("long[]", "PULL_REQUEST_ID", "{${
      config.pullRequests.joinToString(", ") { it.id.toString() }
    }}")
    buildConfigField("long[]", "PULL_REQUEST_COMMIT_DATE", "{${
      config.pullRequests.joinToString(", ") { it.commitDate.toString() }
    }}")
    buildConfigField("String[]", "PULL_REQUEST_COMMIT", "{${
      config.pullRequests.joinToString(", ") { "\"${it.commitShort}\"" }
    }}")
    buildConfigField("String[]", "PULL_REQUEST_COMMIT_FULL", "{${
      config.pullRequests.joinToString(", ") { "\"${it.commitLong}\"" }
    }}")
    buildConfigField("String[]", "PULL_REQUEST_URL", "{${
      config.pullRequests.joinToString(", ") { "\"${tgxGit.remoteUrl}/pull/${it.id}/files/${it.commitLong}\"" }
    }}")
    buildConfigField("String[]", "PULL_REQUEST_AUTHOR", "{${
      config.pullRequests.joinToString(", ") { "\"${it.author}\"" }
    }}")

    // xArt Sh (1.11): TDlib/OpenSSL/WebRTC/tgcalls/FFmpeg/WebP native submodules are
    // not imported and no native library is built. Values are static placeholders so
    // BuildConfig stays source-compatible with the unchanged Telegram X UI code.
    buildConfigString("OPENSSL_COMMIT", "none")
    buildConfigString("OPENSSL_COMMIT_URL", config.sourceCodeUrl)
    buildConfigString("OPENSSL_VERSION_FULL", "none")
    buildConfigString("OPENSSL_RELEASE_DATE", "none")
    buildConfigString("WEBRTC_COMMIT", "none")
    buildConfigString("WEBRTC_COMMIT_URL", config.sourceCodeUrl)
    buildConfigString("TGCALLS_COMMIT", "none")
    buildConfigString("TGCALLS_COMMIT_URL", config.sourceCodeUrl)
    buildConfigString("FFMPEG_COMMIT", "none")
    buildConfigString("FFMPEG_COMMIT_URL", config.sourceCodeUrl)
    buildConfigString("FFMPEG_VERSION", "none")
    buildConfigString("WEBP_COMMIT", "none")
    buildConfigString("WEBP_COMMIT_URL", config.sourceCodeUrl)
    buildConfigString("WEBP_VERSION", "0")

    // Set application version

    val timeZone = TimeZone.getTimeZone("UTC")
    val then = Calendar.getInstance(timeZone)
    then.timeInMillis = config.creationDateMillis
    val now = Calendar.getInstance(timeZone)
    now.timeInMillis = tgxGit.commitDate * 1000L
    if (now.timeInMillis < then.timeInMillis)
      fatal("Invalid commit time!")
    val minorVersion = monthYears(now, then)

    versionCode = config.applicationVersion
    versionName = "${config.majorVersion}.${minorVersion}"
  }

  sourceSets.getByName("main") {
    // TODO: Exclude in FOSS variant
    kotlin.directories += "src/google/main/java"
    java.directories += "src/google/main/java"
  }

  lint {
    disable += "MissingTranslation"
    checkDependencies = true
  }

  buildFeatures {
    buildConfig = true
    resValues = true
  }

  flavorDimensions += "SDK"
  // xArt Sh: all SDK flavors are kept (their code folds by minSdk at compile time);
  // previously this skipped flavors below the NDK minimum SDK, which does not apply here.
  productFlavors {
    Sdk.VARIANTS.forEach { (sdkIndex, variant) ->
      create(variant.flavor) {
        dimension = "SDK"
        isDefault = sdkIndex == Sdk.LATEST

        Sdk.VARIANTS.forEach { (subSdkIndex, subVariant) ->
          buildConfigBool("${subVariant.flavor.uppercase()}_FLAVOR", sdkIndex == subSdkIndex)
        }

        buildConfigBool("CALLS_AVAILABLE", !variant.isLegacy)

        val firebaseInstallationIdEnabled =
          !config.useLegacyFcmToken && "sinceMarshmallow" in findExtraFolders(variant)
        buildConfigBool("FIREBASE_INSTALLATION_ID_ENABLED", firebaseInstallationIdEnabled)
        manifestPlaceholders["firebaseInstallationIdEnabled"] = firebaseInstallationIdEnabled

        val selectedMinSdk = maxOf(
          variant.minSdk,
          Config.MIN_SDK_VERSION_HUAWEI.takeIf { config.isHuaweiBuild } ?: 0,
          ndkMinSdkVersion
        )
        minSdk = selectedMinSdk
        if (selectedMinSdk < 21) {
          proguardFile("proguard-r8-bug-android-4.x-workaround.pro")
        }

        if (selectedMinSdk > Sdk.VARIANTS[Sdk.LEGACY]!!.minSdk) {
          lint {
            disable += "ObsoleteSdkInt"
          }
        }

        val flags = listOf(
          "-w",
          "-Werror=return-type",
          "-ferror-limit=0",
          "-fno-exceptions",

          "-O3",
          "-finline-functions"
        )
        // xArt Sh: no externalNativeBuild.cmake (no NDK/JNI build).
        sourceSets.getByName(variant.flavor) {
          // xArt Sh: patched androidx-media submodule is not imported; official
          // media3 decoder artifacts are used instead (see dependencies below).
          val extraFolders = findExtraFolders(variant)
          extraFolders.forEach { folderName ->
            kotlin.directories += "src/$folderName/kotlin"
            java.directories += "src/$folderName/java"
            res.directories += "src/$folderName/res"

            // TODO: Exclude in FOSS variant
            kotlin.directories += "src/google/$folderName/kotlin"
            java.directories += "src/google/$folderName/java"
          }
        }

        var extraProguardFileCount = 0

        findExtraFolders(variant).forEach { folderName ->
          val proguardFile = project.layout.projectDirectory.file("src/$folderName/proguard-rules.pro").asFile
          if (proguardFile.exists()) {
            proguardFile(proguardFile)
            extraProguardFileCount++
          }
        }

        arrayOf(
          "exoplayer",
          "common",
          "transformer",
          "extractor",
          "muxer",
          "decoder",
          "container",
          "datasource",
          "database",
          "effect"
        ).forEach { extension ->
          val proguardFile = project.layout.projectDirectory.file(
            "thirdparty/androidx-media/${
              variant.jetpackMediaFlavor
            }/libraries/${extension}/proguard-rules.txt"
          ).asFile
          if (proguardFile.exists()) {
            extraProguardFileCount++
            proguardFile(proguardFile)
          }
        }
        // xArt Sh: androidx-media thirdparty submodule is not present; the
        // remaining proguard rules require at least one applied file, which
        // the main proguard-rules.pro above already provides.

        if (extraProguardFileCount > 0) {
          project.logger.lifecycle("[proguard]: Applied $extraProguardFileCount extra proguard files for \"${variant.flavor}\" flavor")
        } else {
          fatal("Unable to find any proguard files for ${variant.flavor} flavor")
        }
      }
    }
  }

  androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
      if (!config.isExperimentalBuild) {
        variant.lifecycleTasks.registerPreBuild(validateApiTokens)
      }
      variant.sources.res?.addGeneratedSourceDirectory(
        fetchLocalizedStrings, FetchLocalizedStringsTask::resOutputDir
      )
      variant.androidResources.localeFilters.addAll(
        fetchLocalizedStrings.flatMap { it.localeFiltersOutputFile }.map { file ->
          file.asFile.readLines().filter { it.isNotBlank() }
        }
      )

      if (variant.minSdk.apiLevel >= 33) {
        val aapt2 = sdkComponents.resolveBuildToolsBinary(
          config.build.buildToolsVersion,
          "aapt2"
        )
        val optimizeTaskName = "optimize${variant.name.uppercaseFirstChar()}Resources"
        tasks.named {
          it == optimizeTaskName
        }.configureEach {
          inputs
            .file(aapt2)
            .withPathSensitivity(PathSensitivity.NONE)
          doLast(objects.newInstance<OptimizeWithAapt2Task>().apply {
            aapt2File.set(aapt2)
            minSdk.set(variant.minSdk.apiLevel)
          })
        }
      }
    }

    onVariants { variant ->
      val sdkFlavor = variant.productFlavors.first { it.first == "SDK" }.second
      val (sdk, sdkVariant) = Sdk.VARIANTS.entries.first { it.value.flavor == sdkFlavor }

      // xArt Sh (1.11): TGX native dependency tasks (androidx-media patch,
      // opus DNN weights, prisma grammars, libvpx, ffmpeg, tlottie) are not
      // part of this build; see docs/TGX_NATIVE_AUDIT.md (G2).
      variant.lifecycleTasks.registerPreBuild(validateGitSetupTask)

      variant.sources.res?.apply {
        addGeneratedSourceDirectory(
          generateThemes, GenerateThemesTask::resOutputDir
        )
        addGeneratedSourceDirectory(
          generateLangFunctions, GenerateLangFunctions::resOutputDir
        )
      }
      variant.sources.kotlin?.apply {
        addGeneratedSourceDirectory(
          generateExceptions, GenerateExceptionsTask::kotlinOutputDir
        )
        addGeneratedSourceDirectory(
          generateThemes, GenerateThemesTask::kotlinOutputDir
        )
        addGeneratedSourceDirectory(
          generateLangFunctions, GenerateLangFunctions::kotlinOutputDir
        )
        addGeneratedSourceDirectory(
          generateEmojiSetsTask, GenerateEmojiSetsTask::kotlinOutputDir
        )
      }
      // xArt Sh: opus DNN weights asset is a calls-only native asset; not built.

      if (useLegacyPackaging) {
        variant.packaging.dex.useLegacyPackaging = true
        variant.packaging.jniLibs.useLegacyPackaging = true
      }
    }

    onVariants { variant ->
      val sdkFlavor = variant.productFlavors.first { it.first == "SDK" }.second
      val (sdk, sdkVariant) = Sdk.VARIANTS.entries.first { it.value.flavor == sdkFlavor }

      val flavorVersionNameSuffix = StringBuilder().apply {
        if (config.extension != "none") {
          append("-${config.extension}")
        }
        if (!sdkVariant.displayName.isNullOrEmpty()) {
          append("-${sdkVariant.displayName}")
        }
      }.toString()

      var baseVersionCode: Int? = null
      var baseVersionName: String? = null

      val buildTypeSuffix = StringBuilder().apply {
        if (variant.debuggable) {
          append("-debug")
        }
        if (android.buildTypes.getByName(variant.buildType!!).signingConfig == null) {
          append("-unsigned")
        }
      }.toString()

      variant.outputs.forEach { output ->
        baseVersionCode = output.versionCode.get()

        val abiFilters = output.findAbiFilters(globalAbiFilters)
        val abi = Abi.fromFilters(abiFilters)

        val flavorVersionCode = if (variant.debuggable) {
          0
        } else {
          sdk * 100 + abi.versionCode
        }

        val abiSuffix = if (abi.isSingleAbi || (config.extension == "none" && sdkVariant.displayName.isNullOrEmpty())) {
          "-${abi.toDisplayName()}"
        } else {
          ""
        }

        val modifiedVersionCode = baseVersionCode * 1000 + flavorVersionCode
        output.versionCode.set(modifiedVersionCode)

        baseVersionName = output.versionName.get()
        val modifiedVersionName = "$baseVersionName.$baseVersionCode$flavorVersionNameSuffix$abiSuffix$buildTypeSuffix"
        output.versionName.set(modifiedVersionName)

        val cleanVersionName = modifiedVersionName.replace(Regex("-arm(?=-|$)"), "")

        val fileName = "${config.outputFileNamePrefix}-${cleanVersionName}"
        if (output is VariantOutputImpl) {
          output.outputFileName.set("$fileName.apk")
        }
      }
      require(baseVersionCode != null && baseVersionName != null)

      val recaptchaVersion = selectApiFlavor(
        sdkVariant,
        libs.google.recaptcha.legacy,
        libs.google.recaptcha.lollipop,
        libs.google.recaptcha.marshmallow,
        libs.google.recaptcha.latest
      ).get().version!!
      require(recaptchaVersion.isNotEmpty() && recaptchaVersion.matches(Regex("^[0-9.]+$"))) {
        "Invalid ReCaptcha version: $recaptchaVersion"
      }

      variant.buildConfigFields!!.apply {
        // Build types added by baseline profile plugin, which only tests use
        put("TEST_HOOKS_ENABLED", BuildConfigField(
          "boolean", variant.buildType == "nonMinifiedRelease" || variant.buildType == "benchmarkRelease", null
        ))
        put("RECAPTCHA_VERSION", BuildConfigField(
          "String", "\"$recaptchaVersion\"", null
        ))
        put("ORIGINAL_VERSION_CODE", BuildConfigField(
          "int", baseVersionCode, null
        ))
        put("ORIGINAL_VERSION_NAME", BuildConfigField(
          "String", "\"$baseVersionName.$baseVersionCode\"", null
        ))

        // xArt Sh: OpenSSL header probing removed (no TDlib/OpenSSL native import).
      }

      val extraFolders = findExtraFolders(sdkVariant)
      extraFolders.forEach { folderName ->
        variant.sources.manifests.addStaticManifestFile(
          "src/$folderName/AndroidManifest.xml"
        )
        // TODO: Exclude in FOSS variant
        variant.sources.manifests.addStaticManifestFile(
          "src/google/$folderName/AndroidManifest.xml"
        )
      }
    }
  }
}

val hasTests = rootDir.resolve("tests/.git").exists()
if (hasTests) {
  apply(plugin = "tgx-tests-app")
}

extensions.configure<BaselineProfileConsumerExtension> {
  mergeIntoMain = false
  automaticGenerationDuringBuild = false
  saveInSrc = true
  warnings.disabledVariants = false
  warnings.variantHasNoBaselineProfileDependency = false
  if (hasTests) {
    Sdk.VARIANTS.values.filter {
      it.usesBaselineProfile
    }.forEach { variant ->
      variants.create("${variant.flavor}Release").from(project(":tests:baseline-profile"))
    }
  }
}

// Plugin merges and copies profiles of all release variants, which would leave empty folders in src for variants without profiles
val variantsWithoutBaselineProfile = Sdk.VARIANTS.values.filter {
  !it.usesBaselineProfile
}.map { "${it.flavor.uppercaseFirstChar()}Release" }
tasks.named { name ->
  variantsWithoutBaselineProfile.any { name == "merge${it}BaselineProfile" || name == "copy${it}BaselineProfileIntoSrc" }
}.configureEach {
  enabled = false
}

dependencies {
  sinceNougatImplementation(libs.androidx.profileinstaller)
  flavorImplementation(
    libs.androidx.tracing.legacy,
    libs.androidx.tracing.lollipop,
    libs.androidx.tracing.latest
  )
  legacyImplementation(libs.androidx.multidex)
  implementation(project(":extension:${config.extension}"))
  // TDLib: https://github.com/tdlib/td/blob/master/CHANGELOG.md
  implementation(project(":tdlib"))
  sinceLollipopImplementation(project(":tgcalls"))
  implementation(project(":vkryl:core"))
  implementation(project(":vkryl:leveldb"))
  implementation(project(":vkryl:android"))
  implementation(project(":vkryl:td"))
  // AndroidX: https://developer.android.com/jetpack/androidx/versions
  flavorImplementation(
    libs.androidx.activity.legacy,
    libs.androidx.activity.lollipop,
    libs.androidx.activity.latest
  )
  flavorImplementation(
    libs.androidx.gridlayout.legacy,
    libs.androidx.gridlayout.latest
  )
  flavorImplementation(
    libs.androidx.recyclerview.legacy,
    libs.androidx.recyclerview.latest
  )
  flavorImplementation(
    libs.androidx.constraintlayout.legacy,
    libs.androidx.constraintlayout.latest
  )
  flavorImplementation(
    libs.androidx.viewpager.legacy,
    libs.androidx.viewpager.latest
  )
  flavorImplementation(
    libs.androidx.browser.legacy,
    libs.androidx.browser.lollipop,
    libs.androidx.browser.latest
  )
  flavorImplementation(
    null,
    libs.androidx.webkit.lollipop,
    libs.androidx.webkit.marshmallow,
    libs.androidx.webkit.latest
  )
  flavorImplementation(
    libs.androidx.work.runtime.legacy,
    libs.androidx.work.runtime.lollipop,
    libs.androidx.work.runtime.marshmallow,
    libs.androidx.work.runtime.latest
  )
  flavorImplementation(
    libs.androidx.exifinterface.legacy,
    libs.androidx.exifinterface.latest
  )
  flavorImplementation(
    libs.androidx.biometric.legacy,
    libs.androidx.biometric.legacy,
    libs.androidx.biometric.legacy,
    libs.androidx.biometric.latest
  )
  Sdk.VARIANTS.values
    .filter {
      "sinceMarshmallowPreQ" in findExtraFolders(it)
    }
    .forEach {
      "${it.flavor}CompileOnly"(project(":stub:fingerprint"))
    }
  flavorImplementation(
    libs.androidx.palette.legacy,
    libs.androidx.palette.legacy,
    libs.androidx.palette.legacy,
    libs.androidx.palette.latest
  )
  implementation(libs.androidx.collection)
  implementation(libs.androidx.interpolator)
  // CameraX: https://developer.android.com/jetpack/androidx/releases/camera
  flavorImplementation(
    libs.androidx.camera.camera2.legacy,
    libs.androidx.camera.camera2.legacy,
    libs.androidx.camera.camera2.marshmallow,
    libs.androidx.camera.camera2.latest
  )
  flavorImplementation(
    libs.androidx.camera.video.legacy,
    libs.androidx.camera.video.legacy,
    libs.androidx.camera.video.marshmallow,
    libs.androidx.camera.video.latest
  )
  flavorImplementation(
    libs.androidx.camera.lifecycle.legacy,
    libs.androidx.camera.lifecycle.legacy,
    libs.androidx.camera.lifecycle.marshmallow,
    libs.androidx.camera.lifecycle.latest
  )
  flavorImplementation(
    libs.androidx.camera.view.legacy,
    libs.androidx.camera.view.legacy,
    libs.androidx.camera.view.marshmallow,
    libs.androidx.camera.view.latest
  )
  // Credential Manager: https://developer.android.com/jetpack/androidx/releases/credentials
  sinceNougatImplementation(libs.androidx.credentials.latest)
  sinceNougatImplementation(libs.androidx.credentials.play.services.auth.latest)
  // Google Play Services: https://developers.google.com/android/guides/releases
  flavorImplementation(
    libs.google.play.services.base.legacy,
    libs.google.play.services.base.lollipop,
    libs.google.play.services.base.marshmallow,
    libs.google.play.services.base.latest
  )
  flavorImplementation(
    libs.google.play.services.basement.legacy,
    libs.google.play.services.basement.lollipop,
    libs.google.play.services.basement.marshmallow,
    libs.google.play.services.basement.latest
  )
  flavorImplementation(
    libs.google.play.services.maps.legacy,
    libs.google.play.services.maps.lollipop,
    libs.google.play.services.maps.marshmallow,
    libs.google.play.services.maps.latest
  )
  flavorImplementation(
    libs.google.play.services.location.legacy,
    libs.google.play.services.location.lollipop,
    libs.google.play.services.location.latest
  )
  flavorImplementation(
    libs.google.play.services.safetynet.legacy,
    libs.google.play.services.safetynet.latest
  )
  // ML Kit: https://developers.google.com/ml-kit/release-notes
  flavorImplementation(
    libs.google.play.services.mlkit.barcode.scanning.legacy,
    libs.google.play.services.mlkit.barcode.scanning.latest
  )
  flavorImplementation(
    libs.google.mlkit.language.id.legacy,
    libs.google.mlkit.language.id.latest
  )
  // Firebase: https://firebase.google.com/support/release-notes/android
  flavorImplementation(
    libs.google.firebase.messaging.legacy,
    libs.google.firebase.messaging.lollipop,
    libs.google.firebase.messaging.marshmallow,
    libs.google.firebase.messaging.latest
  ) {
    exclude(group = "com.google.firebase", module = "firebase-core")
    exclude(group = "com.google.firebase", module = "firebase-analytics")
    exclude(group = "com.google.firebase", module = "firebase-measurement-connector")
  }
  // Play Integrity: https://developer.android.com/google/play/integrity/reference/com/google/android/play/core/release-notes
  flavorImplementation(
    libs.google.play.integrity.legacy,
    libs.google.play.integrity.lollipop,
    libs.google.play.integrity.marshmallow,
    libs.google.play.integrity.latest
  )
  // ReCaptcha: https://cloud.google.com/recaptcha/docs/release-notes
  flavorImplementation(
    libs.google.recaptcha.legacy,
    libs.google.recaptcha.lollipop,
    libs.google.recaptcha.marshmallow,
    libs.google.recaptcha.latest
  )
  // AndroidX/media: https://github.com/androidx/media/blob/release/RELEASENOTES.md
  flavorImplementation(
    libs.androidx.media.common.legacy,
    libs.androidx.media.common.lollipop,
    libs.androidx.media.common.latest
  )
  flavorImplementation(
    libs.androidx.media.transformer.legacy,
    libs.androidx.media.transformer.lollipop,
    libs.androidx.media.transformer.latest
  )
  flavorImplementation(
    libs.androidx.media.effect.legacy,
    libs.androidx.media.effect.lollipop,
    libs.androidx.media.effect.latest
  )
  flavorImplementation(
    libs.androidx.media.exoplayer.legacy,
    libs.androidx.media.exoplayer.lollipop,
    libs.androidx.media.exoplayer.latest
  )
  flavorImplementation(
    libs.androidx.media.exoplayer.hls.legacy,
    libs.androidx.media.exoplayer.hls.lollipop,
    libs.androidx.media.exoplayer.hls.latest
  )
  sinceMarshmallowImplementation(libs.androidx.media.inspector.latest)
  // Play In-App Updates: https://developer.android.com/reference/com/google/android/play/core/release-notes-in_app_updates
  implementation(libs.google.play.app.update)
  // Play Billing: https://developer.android.com/google/play/billing/release-notes
  sinceLollipopImplementation(
    libs.google.play.billing.lollipop,
    libs.google.play.billing.latest
  )
  // The Checker Framework: https://checkerframework.org/CHANGELOG.md
  compileOnly(libs.annotations.checkerframework)
  // OkHttp: https://github.com/square/okhttp/blob/master/CHANGELOG.md
  flavorImplementation(
    libs.okhttp.legacy,
    libs.okhttp.latest
  )
  // ShortcutBadger: https://github.com/leolin310148/ShortcutBadger
  implementation(libs.shortcutbadger) {
    artifact { type = "aar" }
  }
  // ReLinker: https://github.com/KeepSafe/ReLinker/blob/master/CHANGELOG.md
  preMarshmallowImplementation(libs.relinker)
  // Konfetti: https://github.com/DanielMartinus/Konfetti/blob/main/README.md
  implementation(libs.konfetti)
  // Transcoder: https://github.com/natario1/Transcoder/blob/master/docs/_about/changelog.md
  legacyImplementation(libs.transcoder)
  // https://github.com/mikereedell/sunrisesunsetlib-java
  implementation(libs.sunriseSunsetCalculator)

  // ZXing: https://github.com/zxing/zxing/blob/master/CHANGES
  implementation(libs.google.zxing.core)

  // subsampling-scale-image-view: https://github.com/davemorrissey/subsampling-scale-image-view
  implementation(libs.subsamplingScaleImageView)

  // mp4parser: https://github.com/sannies/mp4parser/releases
  implementation(libs.mp4parser.isoparser)

  // Compiler warnings
  compileOnly(libs.annotations.errorprone)
  compileOnly(libs.annotations.j2objc)
  compileOnly(libs.androidx.room.latest)
  compileOnly(libs.annotations.jsr305)
  compileOnly(libs.annotations.kotlin)

  if (hasTests) {
    testImplementation(libs.bundles.unit.test)
    androidTestImplementation(project(":tests:core"))
  }
}

if (!config.isExperimentalBuild) {
  if (customGoogleServices == null) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
  }
  if (config.isHuaweiBuild) {
    apply(plugin = libs.huawei.agconnect.get().group)
  }
}