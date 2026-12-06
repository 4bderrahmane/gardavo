import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import javax.inject.Inject

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

group = "com.gardavo"
version = libs.versions.gardavo.get()

kotlin {
    jvmToolchain(25)

    // OkHttp runs on both targets but on no other platform, so the code that uses it lives in a source set they share.
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmAndAndroid") {
                withJvm()
                // withAndroidTarget() does not match the target of the Android library plugin used here.
                withCompilations { it.platformType == KotlinPlatformType.androidJvm }
            }
        }
    }

    android {
        namespace = "com.gardavo.shared"
        compileSdk = 37
        minSdk = 26
        withHostTest {}
        androidResources {
            enable = true
        }
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    jvm()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.androidx.navigationevent.compose)
            implementation(libs.compose.animation.core)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.foundation)
            implementation(libs.compose.foundation.layout)
            implementation(libs.compose.material)
            implementation(libs.compose.runtime)
            implementation(libs.compose.runtime.saveable)
            implementation(libs.compose.ui)
            implementation(libs.compose.ui.graphics)
            implementation(libs.compose.ui.text)
            implementation(libs.compose.ui.unit)
            implementation(libs.cryptography.core)
            implementation(libs.cryptography.provider.optimal)
            implementation(libs.kotlincrypto.hmac.sha2)
            implementation(libs.kotlincrypto.random.crypto.rand)
            implementation(libs.kotlinx.atomicfu)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.cio)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.server.cio)
            implementation(libs.ktor.server.core)
            implementation(libs.ktor.server.websockets)
            implementation(libs.ktor.websockets)
        }

        named("jvmAndAndroidMain").dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.okhttp)
        }

        androidMain.dependencies {
            implementation(libs.androidx.activity)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.camera.camera2)
            implementation(libs.androidx.camera.core)
            implementation(libs.androidx.camera.view)
            implementation(libs.androidx.core)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.zxing.core)
        }

        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }

        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.jna.jpms)
            implementation(libs.oshi.core)
        }

        jvmTest.dependencies {
            implementation(project(":relay"))
            implementation(libs.compose.ui.test)
            implementation(libs.zxing.core)
        }
    }
}

compose.resources {
    packageOfResClass = "com.gardavo.resources"
}

val desktopMainClass = "com.gardavo.Main_jvmKt"

compose.desktop {
    application {
        mainClass = desktopMainClass

        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Dmg, TargetFormat.Msi)
            packageName = "Gardavo"
            packageVersion = libs.versions.gardavo.get()
            description = "Two-device anti-theft guard"
            vendor = "Gardavo"
            // Added to Compose's defaults, as suggestRuntimeModules reports. Not includeAllModules: Temurin 24
            // and later ship without jmods, and their jlink refuses to bundle jdk.jlink, which that would add.
            modules("java.instrument", "java.management", "jdk.unsupported")

            linux {
                shortcut = true
                menuGroup = "System;Security;"
                // The window icon doubles as the Linux package icon, which must be a PNG.
                iconFile.set(project.file("src/jvmMain/composeResources/drawable/gardavo_icon.png"))
            }
            macOS {
                iconFile.set(project.file("packaging/gardavo.icns"))
            }
            windows {
                menu = true
                upgradeUuid = "4b2f3c72-84ad-4dc0-8b7d-7d99b03798b1"
                iconFile.set(project.file("packaging/gardavo.ico"))
            }
        }
    }
}

interface InjectedExecOperations {
    @get:Inject
    val execOperations: ExecOperations
}

// jpackage writes the menu entry without StartupWMClass, which GNOME needs to match the open window to the entry.
// Java's X11 toolkit names the window class after the main class, with dashes for dots.
val desktopEntryAdditions = listOf(
    "Keywords=anti-theft;alarm;guard;watcher;",
    "StartupWMClass=${desktopMainClass.replace('.', '-')}",
)

tasks.withType<AbstractJPackageTask>().matching { it.targetFormat == TargetFormat.Deb }.configureEach {
    val execOperations = project.objects.newInstance<InjectedExecOperations>().execOperations
    doLast {
        val deb = destinationDir.asFileTree.matching { include("*.deb") }.singleFile
        val tree = temporaryDir.resolve("deb")
        tree.deleteRecursively()
        execOperations.exec { commandLine("dpkg-deb", "--raw-extract", deb, tree) }
        val entry = tree.resolve("opt").walk().single { it.isFile && it.extension == "desktop" }
        entry.writeText((entry.readLines() + desktopEntryAdditions).joinToString(separator = "\n", postfix = "\n"))
        execOperations.exec { commandLine("dpkg-deb", "--root-owner-group", "--build", tree, deb) }
        tree.deleteRecursively()
    }
}

// The demo reuses everything Compose configures for the desktop run task and only adds the flag.
tasks.register<JavaExec>("runDemo") {
    group = "application"
    description = "Runs the desktop two-panel demo that shows both roles side by side."
    val desktopRun = tasks.named<JavaExec>("run").get()
    dependsOn(desktopRun.dependsOn)
    classpath = desktopRun.classpath
    mainClass.set(desktopRun.mainClass)
    javaLauncher.set(desktopRun.javaLauncher)
    jvmArgs(desktopRun.jvmArgs)
    args("--demo")
}
