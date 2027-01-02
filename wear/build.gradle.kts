plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.geofield.maps.wear"
    compileSdk = 35

    defaultConfig {
        // Must match phone :app applicationId so Google Play Services Wearable Data Layer links them seamlessly
        applicationId = "com.geofield.maps"
        minSdk = 26
        targetSdk = 34
        versionCode = 700
        versionName = "7.0.0"
    }

    signingConfigs {
        create("release") {
            val ksPath = project.findProperty("AMM_KEYSTORE_PATH") as String?
            if (!ksPath.isNullOrBlank() && file(ksPath).exists()) {
                storeFile = file(ksPath)
                storePassword = project.findProperty("AMM_KEYSTORE_PASS") as String? ?: ""
                keyAlias = project.findProperty("AMM_KEY_ALIAS") as String? ?: ""
                keyPassword = project.findProperty("AMM_KEY_PASS") as String? ?: ""
            }
        }
    }

    buildTypes {
        release {
            // Disabled R8/resource shrinking to prevent stripping Play Services Wearable / Wear Compose internals
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Signed with the SAME keystore as :app (required by Wear OS Data Layer signature matching!)
            val ksPath = project.findProperty("AMM_KEYSTORE_PATH") as String?
            signingConfig = if (!ksPath.isNullOrBlank() && file(ksPath).exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.fragment:fragment-ktx:1.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")

    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    // Core icons only (~150KB instead of 31MB extended icons) so APK stays lightweight without R8
    implementation("androidx.compose.material:material-icons-core")

    // Official Wear OS Compose Material, Foundation & Ambient Mode (AOD)
    implementation("androidx.wear:wear:1.3.0")
    implementation("androidx.wear.compose:compose-material:1.4.0")
    implementation("androidx.wear.compose:compose-foundation:1.4.0")

    // Wear OS Tile (Swipe-left quick UTM / RL / Quick Tag widget)
    implementation("androidx.wear.tiles:tiles:1.4.0")
    implementation("androidx.wear.protolayout:protolayout:1.2.1")
    implementation("androidx.wear.protolayout:protolayout-material:1.2.1")
    implementation("com.google.guava:guava:32.1.3-android")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")

    // Wearable Data Layer for Watch <-> Phone integration
    implementation("com.google.android.gms:play-services-wearable:18.2.0")

    testImplementation("junit:junit:4.13.2")
}
