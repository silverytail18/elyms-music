plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "my.elyms.music.rustbridge"
    compileSdk = 35

    defaultConfig {
        minSdk = 29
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
    implementation(project(":source-api"))
}

// 复用已锁定的 JVM 测试类路径。check 失败时 JavaExec 以非零状态退出。
val bridgeChecks = tasks.register<JavaExec>("bridgeChecks") {
    val unit = tasks.named<Test>("testDebugUnitTest").get()
    classpath(unit.testClassesDirs, unit.classpath)
    mainClass.set("my.elyms.music.rustbridge.fake.BridgeChecksKt")
}

tasks.withType<Test>().configureEach {
    if (name == "testDebugUnitTest") dependsOn(bridgeChecks)
}
