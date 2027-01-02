plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// GitHub release tag that hosts manifest.json + the toolchain zips (see .github/workflows/build-toolchains.yml).
// Override with -PtoolchainTag=... or in gradle.properties.
val toolchainTag: String = providers.gradleProperty("toolchainTag").getOrElse("toolchains-v0.1.0")

android {
    namespace = "org.espcode.ide"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.espcode.ide"
        minSdk = 26
        // targetSdk 28 is intentional for F-Droid / GitHub Releases distribution so
        // downloaded ARM64/ARMv7 arduino-cli and GCC toolchains execute directly from filesDir.
        @Suppress("ExpiredTargetSdkVersion")
        targetSdk = 28
        versionCode = 11
        versionName = "1.0.0"

        buildConfigField("String", "TOOLCHAIN_RELEASE_TAG", "\"$toolchainTag\"")

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        // Configured only when the release keystore is supplied (CI secrets or local environment variables).
        // Without it, release builds fall back to the debug key: fine for CI validation, never for publishing.
        create("release") {
            val keystorePath = System.getenv("ESPCODE_KEYSTORE_FILE")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ESPCODE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ESPCODE_KEY_ALIAS")
                keyPassword = System.getenv("ESPCODE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (System.getenv("ESPCODE_KEYSTORE_FILE").isNullOrBlank()) {
                signingConfigs.getByName("debug")
            } else {
                signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":core-project"))
    implementation(project(":core-usb-flasher"))
    implementation(project(":core-serial"))
    implementation(project(":core-toolchain"))
    implementation(project(":core-compiler"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)

    implementation(libs.usb.serial.android)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
