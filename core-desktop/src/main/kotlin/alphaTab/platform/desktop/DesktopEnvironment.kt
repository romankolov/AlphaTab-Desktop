@file:OptIn(ExperimentalUnsignedTypes::class)

package alphaTab.platform.desktop

import alphaTab.Environment
import alphaTab.EnvironmentPartials
import alphaTab.alphaSkia.AlphaSkiaCanvas
import alphaTab.alphaSkia.AlphaSkiaLinux
import alphaTab.alphaSkia.AlphaSkiaMacOs
import alphaTab.alphaSkia.AlphaSkiaWindows
import java.io.File
import java.io.IOException

/**
 * The desktop counterpart of `AndroidEnvironment`: loads the native alphaSkia library of the
 * running OS and registers the bundled Bravura music font with it.
 *
 * Initialization is process-wide and idempotent; the first [alphaTab.DesktopAlphaTabApi]
 * creation runs it. Unlike on Android there is no display-metrics density to adopt here: the
 * Compose host rescales the surface with its own density, and before any host attaches scores
 * render at scale 1.
 *
 * The Bravura font is read from the classpath resource `/alphatab-desktop/Bravura.otf` bundled
 * with this library, or from the file named by the `alphatab.desktop.bravura.path` system
 * property. Text is measured with the fonts of the operating system; set the
 * `alphatab.desktop.freeTypeFonts` system property to `true` to switch alphaSkia to its
 * FreeType font manager instead (as alphaTab's own JVM tests do, which makes text rendering
 * identical on any machine, at the cost of ignoring the OS font configuration).
 */
internal object DesktopEnvironment {
    /** The classpath resource of the bundled Bravura font. */
    const val BRAVURA_RESOURCE = "/alphatab-desktop/Bravura.otf"

    /** The classpath resource of the bundled default SoundFont. */
    const val DEFAULT_SOUND_FONT_RESOURCE = "/alphatab-desktop/default.sf3"

    /** The classpath resource the Android artifact `alphaTab-soundfont` ships the SoundFont at. */
    const val ANDROID_SOUND_FONT_RESOURCE = "/alphaTab/default.sf3"

    private var _isInitialized = false

    @Synchronized
    fun initialize() {
        if (_isInitialized) {
            return
        }
        _isInitialized = true

        Environment.highDpiFactor = 1.0

        EnvironmentPartials.printHostInfo = { print ->
            print("Java Version: ${System.getProperty("java.version")}")
            print("OS Arch: ${System.getProperty("os.arch")}")
        }

        val os = System.getProperty("os.name") ?: ""
        try {
            when {
                os.startsWith("Win") -> AlphaSkiaWindows.INSTANCE.initialize()
                os.startsWith("Mac") -> AlphaSkiaMacOs.INSTANCE.initialize()
                os.startsWith("Linux") -> AlphaSkiaLinux.INSTANCE.initialize()
                else -> throw IOException("Unsupported operating system: $os")
            }
        } catch (e: Exception) {
            throw IllegalStateException(
                "Could not load the native alphaSkia library for OS '$os'. " +
                    "Make sure the matching alphaSkia-<os> artifact (net.alphatab:alphaSkia-linux, " +
                    "alphaSkia-windows or alphaSkia-macos) is on the runtime classpath.",
                e
            )
        }

        if (System.getProperty("alphatab.desktop.freeTypeFonts") == "true") {
            AlphaSkiaCanvas.switchToFreeTypeFonts()
        }

        Environment.enableAlphaSkia(readBravuraBytes().asUByteArray(), null)
    }

    private fun readBravuraBytes(): ByteArray {
        val overridePath = System.getProperty("alphatab.desktop.bravura.path")
        if (overridePath != null) {
            return File(overridePath).readBytes()
        }
        val stream = DesktopEnvironment::class.java.getResourceAsStream(BRAVURA_RESOURCE)
            ?: throw IllegalStateException(
                "The Bravura music font ($BRAVURA_RESOURCE) is missing from the classpath. " +
                    "It is bundled with alphaTab-compose-desktop; if you shadow library resources, " +
                    "provide it yourself or set the alphatab.desktop.bravura.path system property."
            )
        return stream.use { it.readBytes() }
    }
}
