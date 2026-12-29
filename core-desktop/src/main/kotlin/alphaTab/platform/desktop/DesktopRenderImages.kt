@file:OptIn(ExperimentalUnsignedTypes::class)

package alphaTab.platform.desktop

import alphaTab.platform.hosted.IRenderImageAdapter
import alphaTab.platform.skia.AlphaSkiaImage
import alphaTab.rendering.RenderFinishedEventArgs
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/**
 * A rendered partial as the desktop host draws it: the Compose [ImageBitmap] of the partial
 * (`Argb8888`, the native pixel format alphaSkia renders into, so the copy is verbatim) and
 * the raster density it was rendered at.
 */
public class RenderedImage internal constructor(
    public val bitmap: ImageBitmap,
    public val renderScale: Float
)

/**
 * The rendered partials as the desktop host draws them: the conversion of render results into
 * [RenderedImage]s, their release and their drawing, mirroring `AndroidRenderImages` of the
 * Android control. Images of hidden partials are released at once.
 */
public object DesktopRenderImages : IRenderImageAdapter {
    /**
     * Takes the raw result of [result] and returns its [RenderedImage], or `null` for results
     * that are no raster image (e.g. of the SVG engine), which are freed.
     */
    override fun create(result: RenderFinishedEventArgs): RenderedImage? {
        val raw = result.renderResult
        result.renderResult = null
        val bitmap = when (raw) {
            is AlphaSkiaImage -> raw.use { toImageBitmap(it) }
            is AutoCloseable -> {
                raw.close()
                null
            }

            else -> null
        } ?: return null
        return RenderedImage(bitmap, result.renderScale.toFloat())
    }

    /**
     * Frees an image returned by [create]. The bitmap wrapping the pixels is managed by
     * Compose/Skia and released with the garbage collector, so there is nothing to close here.
     */
    override fun release(image: Any?) {
        // nothing to free: the pixels were copied out of the native image in create.
    }

    /** Frees the raw result of [result] which no host takes. */
    public fun discard(result: RenderFinishedEventArgs) {
        (result.renderResult as? AutoCloseable)?.close()
        result.renderResult = null
    }

    /**
     * Draws [image] at its own size at the placeholder bounds [left], [top], [width] and
     * [height]. [coordinateScale] is the density of the host. A [isStale] image, rendered at
     * another density or for an older layout, is clipped to the bounds, so it never covers
     * other placeholders.
     */
    public fun draw(
        scope: DrawScope,
        image: Any?,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        coordinateScale: Float,
        isStale: Boolean
    ) {
        val rendered = image as? RenderedImage ?: return
        if (rendered.renderScale <= 0f) {
            return
        }
        val factor = coordinateScale / rendered.renderScale
        val drawContent = {
            scope.withTransform({
                translate(left, top)
                if (factor != 1f) {
                    scale(factor, factor)
                }
            }) {
                drawImage(rendered.bitmap)
            }
        }
        if (isStale) {
            scope.clipRect(left, top, left + width, top + height) {
                drawContent()
            }
        } else {
            drawContent()
        }
    }

    private fun toImageBitmap(image: AlphaSkiaImage): ImageBitmap {
        val width = image.width.toInt()
        val height = image.height.toInt()
        val pixels = image.readPixels()
            ?: // no pixels to show: an empty image of the right size
            return ImageBitmap(width, height)
        // alphaSkia renders into Skia's native premultiplied BGRA8888 (kN32 on the little
        // endian desktop platforms), which is also Compose Desktop's native bitmap format,
        // so the read-back bytes install into a Skia image verbatim.
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB)
        val skiaImage = org.jetbrains.skia.Image.makeRaster(info, pixels.asByteArray(), width * 4)
        return skiaImage.toComposeImageBitmap()
    }
}
