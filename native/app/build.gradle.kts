import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.exists()) {
    localProperties.load(localPropertiesFile.inputStream())
}

// Deliberately NOT com.jixone.app while the native build is on trial: sharing
// an id with the WebView app in ../android means only one of the two can be
// installed, and comparing them side by side is the whole point right now.
// It becomes com.jixone.app when native replaces the WebView build.
val baseApplicationId = "com.jixone.native"
// versionCode must keep rising across the rename to 1.0.0: Android refuses
// to install a lower code over an existing install.
val appVersionCode = 712
val appVersionName = "1.1.2"
val applicationIdOverride = System.getenv("METROLIST_APPLICATION_ID")?.takeIf { it.isNotBlank() }
val appNameOverride = System.getenv("METROLIST_APP_NAME")?.takeIf { it.isNotBlank() }
val buildCommit =
    System.getenv("METROLIST_BUILD_COMMIT")
        ?.trim()
        ?.takeIf { it.matches(Regex("[0-9a-fA-F]{7,40}")) }
        ?.take(7)
        ?.lowercase()
val debugKeystorePathOverride = System.getenv("METROLIST_DEBUG_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val debugKeystorePassword = System.getenv("METROLIST_DEBUG_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() } ?: "android"
val debugKeyAlias = System.getenv("METROLIST_DEBUG_KEY_ALIAS")?.takeIf { it.isNotBlank() } ?: "androiddebugkey"
val debugKeyPassword = System.getenv("METROLIST_DEBUG_KEY_PASSWORD")?.takeIf { it.isNotBlank() } ?: "android"
val persistentDebugKeystoreFile = file("persistent-debug.keystore")
val jixoneKeystoreFile = rootProject.file("../android/jixone.keystore")
val workflowDebugKeystoreFile = debugKeystorePathOverride?.let(::file)

plugins {
    id("com.android.application")
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.protobuf)
}

androidComponents {
    // Keep the versionCode uniform across the per-CPU splits and the
    // universal build (Kotlin DSL: applicationVariants is Groovy-only) —
    // switching between an ABI APK and the universal APK must never look
    // like a downgrade to the package installer.
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.versionCode.set(appVersionCode)
        }
    }
}

// JixOne "connect without filter": the Xray core (the same build Derafsh
// ships, github.com/patterniha/Xray-core, MPL-2.0) is downloaded at build
// time, checked against pinned SHA-256s and packaged as lib/<abi>/libxray.so.
val xrayVersion = "v26.10.22"
val xrayBinaries =
    mapOf(
        "arm64-v8a" to ("Xray-android-arm64-v8a.zip" to "06707f14642255b223ef10560a011190d4bd95b6d02dfd5c183f9c022c70a1c0"),
        "armeabi-v7a" to ("Xray-linux-arm32-v7a.zip" to "b424c44d5a181d7e7cc73d57a34d79933e4aafca5e271b5a2168579fa192daaf"),
    )
val xrayJniDir = layout.buildDirectory.dir("generated/xray/jniLibs")
val derafshAssetsDir = layout.buildDirectory.dir("generated/derafsh/assets")

val fetchXray =
    tasks.register("fetchXray") {
        val outDir = xrayJniDir
        val version = xrayVersion
        val binaries = xrayBinaries
        outputs.dir(outDir)
        inputs.property("version", version)
        doLast {
            binaries.forEach { (abi, spec) ->
                val (zipName, sha) = spec
                val target = outDir.get().file("$abi/libxray.so").asFile
                if (target.exists()) return@forEach
                val bytes = URI("https://github.com/patterniha/Xray-core/releases/download/$version/$zipName").toURL().readBytes()
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                check(digest == sha) { "$zipName failed its SHA-256 check" }
                ZipInputStream(bytes.inputStream()).use { zip ->
                    generateSequence { zip.nextEntry }.first { it.name == "xray" }
                    target.parentFile.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                }
            }
        }
    }

// A snapshot of the free Derafsh server list (github.com/Mehinator/Derafsh,
// MIT), for a first start where the list cannot be downloaded.
val fetchDerafshList =
    tasks.register("fetchDerafshList") {
        val outDir = derafshAssetsDir
        outputs.dir(outDir)
        outputs.upToDateWhen { false }
        doLast {
            val target = outDir.get().file("derafsh_servers.txt").asFile
            runCatching {
                val text = URI("https://raw.githubusercontent.com/Mehinator/Derafsh/main/derafsh_servers.txt").toURL().readText()
                if (text.contains("://")) {
                    target.parentFile.mkdirs()
                    target.writeText(text)
                }
            }.onFailure { println("Derafsh list not downloaded: ${it.message}") }
            // Which servers worked on which Iranian ISP (community reports).
            runCatching {
                val text = URI("https://raw.githubusercontent.com/Mehinator/Derafsh/main/derafsh_networks.json").toURL().readText()
                if (text.startsWith("{")) outDir.get().file("derafsh_networks.json").asFile.writeText(text)
            }.onFailure { println("Derafsh networks not downloaded: ${it.message}") }
        }
    }

android {
    namespace = "com.metrolist.music"
    compileSdk = 37

    defaultConfig {
        applicationId = applicationIdOverride ?: baseApplicationId
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        val baseVersionName = requireNotNull(versionName)
        buildConfigField("String", "BASE_VERSION_NAME", "\"$baseVersionName\"")
        buildCommit?.let { versionName = "$baseVersionName+$it" }
        resValue("string", "app_name", appNameOverride ?: "JixOne")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
        }

        // LastFM API keys from GitHub Secrets
        val lastFmKey = localProperties.getProperty("LASTFM_API_KEY") ?: System.getenv("LASTFM_API_KEY") ?: ""
        val lastFmSecret = localProperties.getProperty("LASTFM_SECRET") ?: System.getenv("LASTFM_SECRET") ?: ""

        buildConfigField("String", "LASTFM_API_KEY", "\"$lastFmKey\"")
        buildConfigField("String", "LASTFM_SECRET", "\"$lastFmSecret\"")
        buildConfigField("String", "ARCHITECTURE", "\"universal\"")
        buildConfigField("Long", "DISCORD_APP_ID", "1447278780795064401L")
    }

    flavorDimensions += listOf("variant")
    productFlavors {
        // FOSS - Updater, but no gcast
        create("foss") {
            dimension = "variant"
            isDefault = true
            buildConfigField("Boolean", "CAST_AVAILABLE", "false")
            buildConfigField("Boolean", "UPDATER_AVAILABLE", "true")
        }

        // GMS - Updater and gcast
        create("gms") {
            dimension = "variant"
            buildConfigField("Boolean", "CAST_AVAILABLE", "true")
            buildConfigField("Boolean", "UPDATER_AVAILABLE", "true")
        }

        // IzzyOnDroid - no gcast, no updater - the ONLY F-droid compliant build
        create("izzy") {
            dimension = "variant"
            buildConfigField("Boolean", "CAST_AVAILABLE", "false")
            buildConfigField("Boolean", "UPDATER_AVAILABLE", "false")
        }
    }

    signingConfigs {
        create("persistentDebug") {
            storeFile = persistentDebugKeystoreFile
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("workflowDebug") {
            storeFile = workflowDebugKeystoreFile ?: persistentDebugKeystoreFile
            storePassword = debugKeystorePassword
            keyAlias = debugKeyAlias
            keyPassword = debugKeyPassword
        }
        // Same key as the rest of JixOne — see docs/SIGNING.md. Kept out of
        // the repo, so a build without it falls back to the debug key below.
        if (jixoneKeystoreFile.exists()) {
            create("release") {
                storeFile = jixoneKeystoreFile
                storePassword = System.getenv("JIXONE_STORE_PASSWORD") ?: System.getenv("STORE_PASSWORD")
                keyAlias = System.getenv("JIXONE_KEY_ALIAS") ?: System.getenv("KEY_ALIAS") ?: "jixone"
                keyPassword = System.getenv("JIXONE_KEY_PASSWORD") ?: System.getenv("KEY_PASSWORD")
                // Sign with every scheme so even quirky OEM package installers
                // (some old Android 8/9 ROMs mishandle v2-only APKs) accept it.
                // 2.0.1: a user hit "package appears to be invalid" on a file
                // that apksigner proves valid — belt and suspenders.
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
        getByName("debug") {
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storePassword = "android"
            storeFile = file("${System.getProperty("user.home")}/.android/debug.keystore")
        }
    }

    // Per-CPU split APKs (much smaller downloads — see the release
    // workflow). The universal APK keeps the plain versionCode so
    // switching between an ABI build and the universal build never
    // looks like a downgrade.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isCrunchPngs = false
            isDebuggable = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            if (applicationIdOverride == null) {
                applicationIdSuffix = ".debug"
            }
            isDebuggable = true
            if (appNameOverride == null) {
                resValue("string", "app_name", "JixOne Debug")
            }
            signingConfig =
                if (workflowDebugKeystoreFile != null) {
                    signingConfigs.getByName("workflowDebug")
                } else if (persistentDebugKeystoreFile.exists()) {
                    signingConfigs.getByName("persistentDebug")
                } else {
                    signingConfigs.getByName("debug")
                }
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlin {
        jvmToolchain(21)
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        lintConfig = file("lint.xml")
        warningsAsErrors = false
        abortOnError = false
        checkDependencies = false
        // Lint never gated anything here (abortOnError = false), so the
        // lintVital pass that assembleRelease implicitly triggers was pure
        // build time. Run lint on demand with ./gradlew :app:lintGmsRelease.
        checkReleaseBuilds = false
    }

    androidResources {
        generateLocaleConfig = true
    }

    sourceSets["main"].jniLibs.directories.add(xrayJniDir.get().asFile.path)
    sourceSets["main"].assets.directories.add(derafshAssetsDir.get().asFile.path)

    packaging {
        jniLibs {
            // Extracted on install: the Xray core (libxray.so) is executed
            // as a program, which only works from the native library folder.
            useLegacyPackaging = true
            keepDebugSymbols +=
                listOf(
                    "**/libxray.so",
                    "**/libandroidx.graphics.path.so",
                    "**/libdatastore_shared_counter.so",
                )
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/NOTICE.md"
            excludes += "META-INF/CONTRIBUTORS.md"
            excludes += "META-INF/LICENSE.md"
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/io.netty.versions.properties"
        }
    }
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:${libs.versions.protobuf.get()}"
    }
    generateProtoTasks {
        all().configureEach {
            builtins {
                create("java") { option("lite") }
                create("kotlin") { option("lite") }
            }
        }
    }
}

val cleanLegacyProtoSources = tasks.register<Delete>("cleanLegacyProtoSources") {
    delete(layout.projectDirectory.dir("src/main/java/com/metrolist/music/listentogether/proto"))
}

tasks.named("preBuild") {
    dependsOn(cleanLegacyProtoSources, fetchXray, fetchDerafshList)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-opt-in=kotlin.RequiresOptIn",
        )
        suppressWarnings.set(false)
    }
}

// Android provides org.json as a platform API (/apex/com.android.art/javalib/core-libart.jar).
// The standalone org.json:json artefact bundles an older Apache Harmony copy of JSONArray that
// contains an internal `myArrayList` field absent from the platform class.  Without obfuscation
// R8 inlines against this internal field; at runtime the platform class is resolved instead,
// producing a NoSuchFieldError.  Excluding the artefact globally ensures only the platform
// class is ever referenced.
configurations.configureEach {
    exclude(group = "org.json", module = "json")
}

dependencies {
    implementation("androidx.webkit:webkit:1.12.1")
    implementation(libs.guava)
    implementation(libs.coroutines.guava)

    implementation(libs.activity)
    implementation(libs.hilt.navigation)
    implementation(libs.datastore)

    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.util)
    implementation(libs.compose.animation)
    implementation(libs.compose.reorderable)

    implementation(libs.viewmodel.compose)
    implementation(libs.lifecycle.process)

    implementation(libs.material3)
    implementation(libs.palette)
    implementation(libs.materialKolor)

    implementation(libs.appcompat)

    implementation(libs.coil)
    implementation(libs.coil.network.okhttp)
    implementation(libs.browser)

    implementation(libs.ucrop)

    implementation(libs.shimmer)

    implementation(libs.media3)
    implementation(libs.media3.session)
    implementation(libs.media3.okhttp)

    // Google Cast - only included in GMS flavor (not available in F-Droid/FOSS builds)
    "gmsImplementation"(libs.media3.cast)
    "gmsImplementation"(libs.mediarouter)
    "gmsImplementation"(libs.cast.framework)

    implementation(libs.room.runtime)
    implementation(libs.kuromoji.ipadic)
    // tinypinyin: vendored as Java sources under app/src/main/java/com/github/promeg/pinyinhelper
    // (jitpack's 2.0.3 jar is empty, so the binary dep was silently broken)
    implementation(libs.ahocorasick)
    ksp(libs.room.compiler)

    implementation(libs.hilt)
    ksp(libs.hilt.compiler)

    implementation(project(":innertube"))

    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.client.encoding)
    implementation(libs.ktor.serialization.json)

    // Protobuf for message serialization (lite version for Android)
    implementation(libs.protobuf.javalite)
    implementation(libs.protobuf.kotlin.lite)

    coreLibraryDesugaring(libs.desugaring)

    implementation(libs.timber)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.ktor.client.mock)
}
