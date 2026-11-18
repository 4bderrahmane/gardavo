plugins {
    base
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
    dependsOn("check", ":shared:check", ":androidApp:check", ":androidApp:assembleDebug")
}
