import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Release signing is opt-in: a properties file (storeFile, storePassword, keyAlias, keyPassword) named by
// the gradle property `inferscreen.signing` or the env var INFERSCREEN_SIGNING. With neither set, release stays
// unsigned, so a build with no key still works. There is deliberately no default path.
val signingProps: Properties? = (providers.gradleProperty("inferscreen.signing").orNull
    ?: System.getenv("INFERSCREEN_SIGNING"))?.takeIf { it.isNotBlank() }?.let { path ->
    val f = file(path)
    if (!f.isFile) throw GradleException("inferscreen.signing / INFERSCREEN_SIGNING points at a missing file: $path")
    Properties().apply { f.inputStream().use { load(it) } }
}

android {
    namespace = "app.inferscreen"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.inferscreen"
        // Measured device: API 30 (LineageOS 18.1), armeabi-v7a, low_ram=true.
        minSdk = 30
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // ABI list lives per flavor below (the Echo is 32-bit userspace, the phone is not).

        buildConfigField("boolean", "DEMO_MODE", "false")
    }

    // One tree, two device flavors (see the unpublished portable-app spec): the Echo Show 5 wall
    // panel keeps its lens-cover and walk-up features, a phone turns them off.
    flavorDimensions += "device"
    productFlavors {
        create("echo") {
            dimension = "device"
            buildConfigField("boolean", "WALL_PANEL", "true")
            buildConfigField("boolean", "PUBLIC_BUILD", "false")
            // 32-bit userspace measured on-device: the Echo is armeabi-v7a only.
            ndk { abiFilters += "armeabi-v7a" }
        }
        create("phone") {
            dimension = "device"
            applicationIdSuffix = ".phone"
            versionNameSuffix = "-phone"
            buildConfigField("boolean", "WALL_PANEL", "false")
            buildConfigField("boolean", "PUBLIC_BUILD", "false")
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
        // The public build: strangers watch their own llama.cpp / Ollama / llama-swap. No fleet services,
        // no microphone, camera, Bluetooth or location (src/open/AndroidManifest.xml), no private art
        // (assets/cockpit_icons is dropped from this variant's APK by the androidComponents block below).
        // Not named `public`: that is a Java keyword and cannot be a package segment.
        create("open") {
            // Old phones are the point of this build: Android 8.0 and up. echo and phone stay on the default (30).
            minSdk = 26
            dimension = "device"
            applicationId = "app.inferscreen"
            buildConfigField("boolean", "WALL_PANEL", "false")
            buildConfigField("boolean", "PUBLIC_BUILD", "true")
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
    }

    signingConfigs {
        if (signingProps != null) {
            create("release") {
                fun req(k: String) = signingProps.getProperty(k)?.takeIf { it.isNotBlank() }
                    ?: throw GradleException("signing properties file is missing '$k'")
                storeFile = file(req("storeFile"))
                storePassword = req("storePassword")
                keyAlias = req("keyAlias")
                keyPassword = req("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (signingProps != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

// Per-variant asset exclusion: only the `open` variants lose the private cockpit icon art. The files stay in
// src/main/assets; the echo and phone variants are untouched. "!name" is aapt's ignore-pattern form.
androidComponents {
    onVariants(selector().withFlavor("device" to "open")) { variant ->
        variant.androidResources.ignoreAssetsPatterns.add("!cockpit_icons")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    // Real org.json implementation for local (JVM) unit tests only -- the on-device build
    // compiles/runs against the platform's own org.json (bundled in android.jar), which is why
    // this is testImplementation, not implementation: adding it there would risk shipping a
    // second org.json.JSONObject class alongside the platform's.
    testImplementation(libs.orgJson)
}
