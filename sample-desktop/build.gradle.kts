import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
}

val javaVersion = JavaVersion.VERSION_17

java {
    sourceCompatibility = javaVersion
    targetCompatibility = javaVersion
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            listOf(
                "-Xno-call-assertions",
                "-Xno-receiver-assertions",
                "-Xno-param-assertions"
            )
        )
    }
}

val hostOsName = System.getProperty("os.name").lowercase(java.util.Locale.ROOT)

dependencies {
    // The library brings the alphaSkia natives of all three OSes; this app image is
    // built for the OS it is packaged on, so carry only that OS's natives.
    implementation(project(":core-desktop")) {
        if (!hostOsName.startsWith("linux")) {
            exclude(group = "net.alphatab", module = "alphaSkia-linux")
        }
        if (!hostOsName.startsWith("win")) {
            exclude(group = "net.alphatab", module = "alphaSkia-windows")
        }
        if (!hostOsName.startsWith("mac")) {
            exclude(group = "net.alphatab", module = "alphaSkia-macos")
        }
    }
    implementation(libs.compose.material3)
    implementation(compose.desktop.currentOs)
}

compose.desktop {
    application {
        mainClass = "alphaTab.desktop.sample.MainKt"
        nativeDistributions {
            packageName = "AlphaTabDesktopSample"
            description = "Sample app of the unofficial alphaTab Compose Desktop control"
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg
            )
        }
    }
}
