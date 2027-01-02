import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing comes from keys/key.properties + keys/*.jks, which are
// gitignored and never committed. Without them the release build is
// unsigned (assembleRelease still works for checking the code).
val keyPropsFile = rootProject.file("keys/key.properties")
val keyProps = Properties().apply {
    if (keyPropsFile.exists()) keyPropsFile.inputStream().use { load(it) }
}
val hasReleaseKey = keyPropsFile.exists() &&
    rootProject.file("keys/xscanner-release.jks").exists()

android {
    namespace = "com.bishalaryal.xscanner"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.bishalaryal.xscanner"
        minSdk = 28
        targetSdk = 35
        versionCode = 26
        versionName = "0.7.3"
        // Universal APK for the in-app updater: both ARM ABIs that real
        // phones use. x86/x86_64 emulator ABIs are left out to keep the
        // bundled ML Kit OCR models from doubling the download again.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = rootProject.file("keys/xscanner-release.jks")
                storePassword = keyProps.getProperty("storePassword")
                keyAlias = keyProps.getProperty("keyAlias")
                keyPassword = keyProps.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            // Same applicationId as release so a debug install upgrades
            // in place on a test phone (signature permitting).
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    sourceSets {
        getByName("main") {
            java.setSrcDirs(listOf("src/main/kotlin"))
        }
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/LICENSE", "META-INF/LICENSE.txt",
                "META-INF/NOTICE", "META-INF/NOTICE.txt",
                "META-INF/DEPENDENCIES"
            )
        }
    }

    lint {
        // Fail on real errors, not on style advice for the legacy Views UI.
        abortOnError = true
        checkReleaseBuilds = true
        disable += setOf(
            "UnusedResources", "IconMissingDensityFolder",
            "ContentDescription", "HardcodedText", "RtlHardcoded",
            "SetTextI18n", "MissingTranslation", "ObsoleteSdkInt",
            "OldTargetApi", "GradleDependency", "AndroidGradlePluginVersion"
        )
    }
}

dependencies {
    // ML Kit Text Recognition v2, BUNDLED models (Latin + Devanagari):
    // OCR runs fully on-device, works offline, no Play Services model
    // download and no account. See THIRD_PARTY_NOTICES.md.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")
}
