plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.proshottimer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.proshottimer"
        minSdk = 26 // AAudio / reliable low-latency audio requires API 26+
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndkVersion = "28.2.13676358" // r28+: 16 KB page-aligned native libs by default

        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                // The prebuilt Oboe AAR (via prefab) links the shared STL;
                // the NDK's default is static, and prefab refuses to mix them.
                arguments += "-DANDROID_STL=c++_shared"
            }
        }
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        compose = true
        prefab = true // pulls Oboe headers/libs from the AAR
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // The upload key and its passwords live outside the repository, see docs/RELEASE.md.
    // Without them the release is built unsigned, which Google Play refuses.
    val uploadStore = providers.gradleProperty("shotTimer.uploadStore").orNull
    if (uploadStore != null) {
        signingConfigs.create("upload") {
            storeFile = file(uploadStore)
            storePassword = providers.gradleProperty("shotTimer.uploadStorePassword").get()
            keyAlias = "upload"
            keyPassword = storePassword // keytool's PKCS12 stores have a single password
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("upload")
        }
    }

    // The language can be changed inside the app, so an app bundle has to carry both.
    bundle {
        language { enableSplit = false }
    }

    lint {
        warningsAsErrors = true
        disable += setOf(
            "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi", // Dependabot's job
            "ObsoleteSdkInt", // the launcher icon is not found in an unversioned mipmap-anydpi
            "PluralsCandidate", // these sentences only appear with counts whose form does not change
        )
    }
}

// A signed bundle is meant for the store: its privacy policy must name a real publisher.
if (providers.gradleProperty("shotTimer.uploadStore").isPresent) {
    val publisher = file("src/main/res/values/publisher.xml")
    tasks.matching { it.name == "bundleRelease" }.configureEach {
        doFirst {
            check("TODO" !in publisher.readText()) { "Fill in the publisher's name and e-mail in $publisher first." }
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":domain"))

    // Low-latency audio: Oboe via prefab (see docs/ARCHITECTURE.md for why not MediaPlayer/SoundPool).
    // 1.10.0 ships 16 KB page-aligned prebuilts; 1.8.x predates that and fails
    // the compatibility check on 16 KB-page devices.
    implementation("com.google.oboe:oboe:1.10.0")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.navigation:navigation-compose:2.8.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.5")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0") // per-app locale support

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    val room = "2.6.1"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")

    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest") // the empty activity Compose tests run in
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    // The version Compose asks for calls a method that Android 17 has removed.
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
}
