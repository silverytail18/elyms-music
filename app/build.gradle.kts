plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "my.elyms.music"
    compileSdk = 35

    defaultConfig {
        applicationId = "my.elyms.music"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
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
    implementation(project(":domain"))
    implementation(project(":ui"))
    implementation(project(":playback"))
    implementation(project(":source-api"))
    implementation(project(":source"))
    implementation(project(":data"))
    implementation(project(":rust-bridge"))
}
