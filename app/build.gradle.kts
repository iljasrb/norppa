plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// CI passes these from the tag: `-PnorppaVersionName=0.0.5 -PnorppaVersionCode=5`. The fallback is
// the last released version, so a debug or local build reports what it actually is instead of a
// placeholder version nobody ever shipped. Bump both with each tag.
val appVersionName = (findProperty("norppaVersionName") as String?) ?: "0.0.5"
val appVersionCode = (findProperty("norppaVersionCode") as String?)?.toInt() ?: 5

// The release keystore only exists in CI (or on the maintainer's machine); without it the release
// build stays unsigned instead of silently picking up the debug key.
val releaseStore = System.getenv("NORPPA_KEYSTORE")

android {
    namespace = "app.norppa"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.norppa"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = System.getenv("NORPPA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("NORPPA_KEY_ALIAS")
                keyPassword = System.getenv("NORPPA_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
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
    // `./gradlew :app:assembleRelease -PnorppaLogHttp` turns the OkHttp log on in a release build,
    // which is otherwise silent.
    buildTypes.forEach { type ->
        val logHttp = (findProperty("norppaLogHttp") as String?)?.toBoolean() ?: false
        type.buildConfigField("boolean", "LOG_HTTP", "$logHttp")
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.session)
    implementation(libs.media3.database)
    implementation(libs.media3.datasource)

    implementation(libs.coil.compose)

    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // Only the model miner in src/test uses this; nothing ships.
    testImplementation(libs.junit)
}
