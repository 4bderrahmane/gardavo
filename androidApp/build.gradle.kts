plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.gardavo"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.gardavo"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = libs.versions.gardavo.get()
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.activity)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.runtime)
}

tasks.register<Exec>("runDebug") {
    group = "application"
    description = "Installs the debug app on the connected device or emulator and starts it."
    dependsOn("installDebug")
    executable(
        androidComponents.sdkComponents.adb
            .get()
            .asFile,
    )
    args("shell", "am", "start", "-n", "${android.defaultConfig.applicationId}/.MainActivity")
}
