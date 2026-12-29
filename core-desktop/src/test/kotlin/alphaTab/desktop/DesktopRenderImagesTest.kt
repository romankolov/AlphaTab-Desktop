@file:OptIn(ExperimentalUnsignedTypes::class)

package alphaTab.platform.desktop

import alphaTab.platform.skia.AlphaSkiaImage
import alphaTab.rendering.RenderFinishedEventArgs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopRenderImagesTest {
    @Test
    fun createConvertsPixelsAndTakesOwnership() {
        DesktopEnvironment.initialize()

        // 3x2 fully opaque pixels in the native pixel format alphaSkia renders into.
        val pixels = UByteArray(3 * 2 * 4) { 255u }
        val image = AlphaSkiaImage.fromPixels(3.0, 2.0, pixels)
        assertNotNull(image)

        val args = RenderFinishedEventArgs().apply {
            renderResult = image
            renderScale = 2.0
        }
        val rendered = DesktopRenderImages.create(args)
        assertNotNull(rendered)
        rendered!!
        assertEquals(3, rendered.bitmap.width)
        assertEquals(2, rendered.bitmap.height)
        assertEquals(2f, rendered.renderScale, 0f)
        // create took ownership of the raw result
        assertNull(args.renderResult)

        // releasing a converted image must be safe (nothing native left to free)
        DesktopRenderImages.release(rendered)
    }

    @Test
    fun createReturnsNullForNonRasterResults() {
        val args = RenderFinishedEventArgs().apply {
            renderResult = "svg"
        }
        assertNull(DesktopRenderImages.create(args))
        assertNull(args.renderResult)
    }

    @Test
    fun discardFreesTheRawResult() {
        DesktopEnvironment.initialize()

        val image = AlphaSkiaImage.fromPixels(1.0, 1.0, ubyteArrayOf(0u, 0u, 0u, 255u))!!
        val args = RenderFinishedEventArgs().apply {
            renderResult = image
        }
        DesktopRenderImages.discard(args)
        assertNull(args.renderResult)
        // discarding again (or an empty result) must not throw
        DesktopRenderImages.discard(args)
    }
}
