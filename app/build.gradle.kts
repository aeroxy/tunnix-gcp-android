import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// CI passes these in, so every APK says which run and commit it came from.
val runNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "0").toInt()
val commit = (System.getenv("APP_COMMIT") ?: "local").take(7)
val tunnixVersion = providers.gradleProperty("tunnix.version").get()
val tunnixLinuxSha256 = providers.gradleProperty("tunnix.linuxSha256").get()
val hevVersion = providers.gradleProperty("hev.version").get()
val hevSha256 = providers.gradleProperty("hev.sha256").get()

android {
    namespace = "wtf.oops.aero.tunnix"
    // Compose 1.13 needs the 37.1 SDK to compile against.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "wtf.oops.aero.tunnix"
        minSdk = 29
        targetSdk = 36
        versionCode = 100 + runNumber
        versionName = "0.1.$runNumber"
        buildConfigField("String", "GIT_SHA", "\"$commit\"")
        buildConfigField("String", "TUNNIX_VERSION", "\"$tunnixVersion\"")
        buildConfigField("String", "TUNNIX_LINUX_SHA256", "\"$tunnixLinuxSha256\"")
        buildConfigField("String", "HEV_VERSION", "\"$hevVersion\"")
        // Xiaomi phones running HyperOS are all arm64, and the tunnix binary is built for it alone.
        ndk { abiFilters += "arm64-v8a" }
    }

    // CI signs with a private key from repository secrets (see the workflow), so every CI build has
    // the same signature and a new APK installs over the previous one, keeping its sign-in and
    // settings. Without that key, as in a local build, Android's per-machine debug key is used.
    val ciKeystore = System.getenv("SIGNING_KEYSTORE")
    signingConfigs {
        if (ciKeystore != null) {
            create("ci") {
                storeFile = file(ciKeystore)
                storePassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")
                keyAlias = "tunnix"
                keyPassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Not minified: JSch loads its ciphers by reflection, which would need keep rules first.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("ci") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        // tunnix ships as an executable named libtunnix.so. Android extracts native libraries to
        // disk, the one place an app may run a binary from, only with legacy packaging.
        jniLibs.useLegacyPackaging = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// The native pieces come from scripts rather than Gradle. A release APK without them would install
// fine and then fail to connect, so name the missing piece instead; and a cached hev library left
// from another pin must not be packaged under this one's version.
val tunnixBinary = file("src/main/jniLibs/arm64-v8a/libtunnix.so")
val hevAar = file("libs/hev-socks5-tunnel.aar")
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst {
        if (!tunnixBinary.exists()) throw GradleException("${tunnixBinary.path} is missing: run scripts/build-tunnix.sh first")
        if (!hevAar.exists()) throw GradleException("${hevAar.path} is missing: run scripts/fetch-hev.sh first")
        val digest = MessageDigest.getInstance("SHA-256").digest(hevAar.readBytes()).joinToString("") { "%02x".format(it) }
        if (digest != hevSha256) {
            throw GradleException("${hevAar.path} isn't hev-socks5-tunnel $hevVersion (its SHA-256 differs from hev.sha256): run scripts/fetch-hev.sh")
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.jsch)
    // tun2socks: turns what apps send into the VPN into SOCKS5 connections (scripts/fetch-hev.sh).
    implementation(files("libs/hev-socks5-tunnel.aar"))

    testImplementation(libs.junit)
    // Real org.json for JVM tests; the Android one is a stub there.
    testImplementation(libs.org.json)
}
