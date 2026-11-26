plugins {
    base
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.android.application) apply false
}

val ktlintClasspath: Configuration =
    configurations.create("ktlintClasspath") {
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
            attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
        }
    }

dependencies {
    ktlintClasspath(libs.ktlint.cli)
}

val ktlintTargets =
    listOf(
        "relay/src/**/*.kt",
        "relay/*.gradle.kts",
        "shared/src/**/*.kt",
        "androidApp/src/**/*.kt",
        "*.gradle.kts",
        "shared/*.gradle.kts",
        "androidApp/*.gradle.kts",
    )

val ktlintCheck =
    tasks.register<JavaExec>("ktlintCheck") {
        group = "verification"
        description = "Checks Gardavo Kotlin sources and build scripts with ktlint."
        classpath = ktlintClasspath
        mainClass.set("com.pinterest.ktlint.Main")
        args(ktlintTargets)
    }

tasks.register<JavaExec>("ktlintFormat") {
    group = "formatting"
    description = "Formats Gardavo Kotlin sources and build scripts with ktlint."
    classpath = ktlintClasspath
    mainClass.set("com.pinterest.ktlint.Main")
    args(listOf("--format") + ktlintTargets)
}

tasks.named("check") {
    dependsOn(ktlintCheck)
}

tasks.register("verify") {
    group = "verification"
    description = "Runs every check in every project and builds the Android debug APK, as CI does."
    // A bare "check" here is only the root project's own check, which runs ktlint alone.
    dependsOn("check", ":shared:check", ":relay:check", ":androidApp:check", ":androidApp:assembleDebug")
}

// Short names for the commands in the README, so nobody has to know which module owns a task.

tasks.register("desktop") {
    group = "application"
    description = "Runs the Gardavo desktop app."
    dependsOn(":shared:run")
}

tasks.register("runRelay") {
    group = "application"
    description = "Runs the two-device WebSocket relay."
    dependsOn(":relay:run")
}

tasks.register("demo") {
    group = "application"
    description = "Runs the desktop two-panel demo that shows both roles side by side."
    dependsOn(":shared:runDemo")
}

tasks.register("android") {
    group = "application"
    description = "Installs the Android debug app on the connected device or emulator and starts it."
    dependsOn(":androidApp:runDebug")
}

tasks.register("lint") {
    group = "verification"
    description = "Runs ktlint and Android lint without running the tests."
    dependsOn(ktlintCheck, ":androidApp:lint")
}

tasks.register("format") {
    group = "formatting"
    description = "Formats Gardavo Kotlin sources and build scripts with ktlint."
    dependsOn("ktlintFormat")
}

tasks.register("tests") {
    group = "verification"
    description = "Runs the shared tests on the JVM and the Android host."
    dependsOn(":shared:allTests")
}
