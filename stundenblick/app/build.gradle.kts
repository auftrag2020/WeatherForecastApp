plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "de.stundenblick.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.stundenblick.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "1.2.0"
    }
    // The key is not part of this public repository. GitHub Actions gets it from the repository secrets.
    // Without it the app is signed with the debug key of the computer that builds it.
    val keystore = System.getenv("STUNDENBLICK_KEYSTORE")?.takeIf { it.isNotEmpty() }
    if (keystore != null) signingConfigs.create("app") {
        storeFile = file(keystore)
        storePassword = System.getenv("STUNDENBLICK_KEYSTORE_PASSWORD")
        keyAlias = "app"
        keyPassword = System.getenv("STUNDENBLICK_KEYSTORE_PASSWORD")
    }
    buildTypes {
        release { signingConfig = signingConfigs[if (keystore != null) "app" else "debug"] }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "3g"
                // Robolectric fetches Android itself and gives up when Maven Central refuses once.
                // This is Google's official mirror of Maven Central.
                it.systemProperty("robolectric.dependency.repo.id", "maven-central-mirror")
                it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
                // The tests write pictures of all screens to app/build/shots.
                it.systemProperty("roborazzi.test.record", "true")
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.remoteviews)
    implementation(libs.androidx.work)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.icons)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.zxing.embedded)

    testImplementation(libs.junit)
    // Android's built-in org.json is a stub in plain unit tests; use the real one there.
    testImplementation(libs.org.json)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
