plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.truecut"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.truecut"
        minSdk = 29
        targetSdk = 36
        versionCode = 10
        versionName = "1.5.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // The key is not part of this public repository. It is the same key as StundenBlick and OrbRec, so one pair of repository secrets covers all of them.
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
    // The same small videos for the tests with and without a phone.
    sourceSets["androidTest"].assets.srcDir("src/test/resources")
    lint { disable += "UnsafeOptInUsageError" }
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
        // Media3 marks its editing and file writing classes as "unstable API", although they are its public way to do this.
        optIn.add("androidx.media3.common.util.UnstableApi")
        optIn.add("androidx.media3.common.util.ExperimentalApi")
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.icons)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.media3.muxer)
    implementation(libs.media3.inspector)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
