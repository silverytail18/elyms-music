plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "my.elyms.music"
    compileSdk = 35

    defaultConfig {
        applicationId = "my.elyms.music"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.coroutines.android)
    implementation(project(":domain"))
    implementation(project(":ui"))
    implementation(project(":playback"))
    implementation(project(":source-api"))
    implementation(project(":source"))
    implementation(project(":data"))
    implementation(project(":rust-bridge"))
    testImplementation(libs.junit)
}
