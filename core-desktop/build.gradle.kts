import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    `java-library`
    `maven-publish`
}

val javaVersion = JavaVersion.VERSION_17

java {
    sourceCompatibility = javaVersion
    targetCompatibility = javaVersion
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        moduleName.set("alphaTab-compose-desktop")
        freeCompilerArgs.addAll(
            listOf(
                "-Xno-call-assertions",
                "-Xno-receiver-assertions",
                "-Xno-param-assertions"
            )
        )
    }
}

// Strategy A (see README): the desktop control attaches to the internal hosted/shim
// members of alphaTab-core, like the Android view and the Android Compose control do
// (packages/kotlin/src/android/build.gradle.kts and .../compose/build.gradle.kts in
// CoderLine/alphaTab: "friendPaths.from(core.tasks.named("jar"))"). Those modules sit
// next to core in one build; this separate project instead depends on the published
// alphaTab-core jar and adds that jar to the friend paths of its compilations.
val alphaTabCoreFriend = configurations.create("alphaTabCoreFriend") {
    description = "The published alphaTab-core jar this module is an internal friend of, for compilation only."
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    alphaTabCoreFriend(libs.alphatab.core)

    api(libs.alphatab.core)
    api(libs.alphaskia)
    // The per-OS alphaSkia artifacts (initializer class + native libraries for every
    // architecture of that OS) are an implementation detail: only DesktopEnvironment
    // touches them, so they are not part of this library's API surface, but they still
    // ride along as runtime dependencies and the matching one is loaded for the running
    // OS. Applications shipping for one OS only should exclude the other two artifacts
    // to keep their installer/app image small (see the README).
    implementation(libs.alphaskia.linux)
    implementation(libs.alphaskia.windows)
    implementation(libs.alphaskia.macos)
    api(libs.kotlinx.coroutines.core)

    api(libs.compose.runtime)
    api(libs.compose.ui)
    api(libs.compose.ui.graphics)
    api(libs.compose.foundation)

    testImplementation(libs.junit)
}

tasks.withType<KotlinCompile>().configureEach {
    friendPaths.from(alphaTabCoreFriend)
}

tasks.withType<Test>().configureEach {
    useJUnit()
    // Mirror alphaTab's own JVM visual tests: measure text with the FreeType font
    // manager, so headless CI machines without a desktop font setup render text too.
    systemProperty("alphatab.desktop.freeTypeFonts", "true")
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showExceptions = true
        showCauses = true
        showStackTraces = true
        showStandardStreams = true
    }
}

publishing {
    publications {
        create<MavenPublication>("release") {
            from(components["java"])
            pom {
                name.set("alphaTab-compose-desktop")
                description.set(
                    "Unofficial JetBrains Compose Desktop control for alphaTab, built on the published " +
                        "alphaTab-core engine. Not affiliated with CoderLine."
                )
                url.set("https://github.com/romankolov/AlphaTab-Desktop")
                licenses {
                    license {
                        name.set("Mozilla Public License 2.0")
                        url.set("https://www.mozilla.org/MPL-2.0/")
                        comments = "Applies to this control and to the alphaTab engine it builds on."
                    }
                    license {
                        name.set("SIL Open Font License 1.1")
                        url.set("https://openfontlicense.org/open-font-license-official-text/")
                        comments = "Applies to the bundled Bravura music font (Bravura.otf, licence text Bravura-OFL.txt)."
                    }
                    license {
                        name.set("GeneralUser GS License v2.0")
                        url.set("https://github.com/mrbumpy409/GeneralUser-GS/blob/684543d5e5efaef08d02be50dcda8d552478fa60/documentation/LICENSE.txt")
                        comments = "Applies to the bundled default SoundFont (default.sf3, licence text default-LICENSE.txt)."
                    }
                }
            }
        }
    }
}
