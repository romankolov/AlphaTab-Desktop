@file:OptIn(ExperimentalUnsignedTypes::class)

package alphaTab.platform.desktop

import alphaTab.DesktopAlphaTabApi
import alphaTab.Settings
import alphaTab.collections.DoubleList
import alphaTab.importer.ScoreLoader
import alphaTab.platform.skia.AlphaSkiaImage
import alphaTab.rendering.IScoreRenderer
import alphaTab.rendering.ScoreRenderer
import alphaTab.synth.PlayerState
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

/**
 * Headless end-to-end smoke tests of the engine path the Compose control sits on: alphaSkia
 * rendering to PNGs through the public low-level API, and the full load/render/play lifecycle
 * of [DesktopAlphaTabApi] including the Java Sound device (which runs silently where the
 * machine has no audio output).
 */
class AlphaTabEngineSmokeTest {
    @Test
    fun scoreRendererRendersTexScoreToPngs() {
        DesktopEnvironment.initialize()

        val settings = Settings().apply {
            core.engine = "skia"
            core.enableLazyLoading = false
        }
        val score = ScoreLoader.loadAlphaTex(TEX, settings)
        assertEqualsTitle(score.title)

        val renderer: IScoreRenderer = ScoreRenderer(settings)
        // a renderer of width 0 skips rendering entirely (hidden element)
        renderer.width = 800.0
        try {
            val pngs = Collections.synchronizedList(mutableListOf<ByteArray>())
            val failure = AtomicReference<Throwable?>(null)
            val finished = CountDownLatch(1)
            val totalWidth = AtomicReference(0.0)
            val totalHeight = AtomicReference(0.0)

            renderer.partialRenderFinished.on { e ->
                val image = e.renderResult as? AlphaSkiaImage
                if (image != null) {
                    val png = image.use { it.toPng() }
                    if (png != null) {
                        pngs.add(png.asByteArray())
                    }
                }
            }
            renderer.renderFinished.on { e ->
                totalWidth.set(e.totalWidth)
                totalHeight.set(e.totalHeight)
                finished.countDown()
            }
            renderer.error.on { e ->
                failure.set(e)
                finished.countDown()
            }

            renderer.renderScore(score, DoubleList().also { it.push(0.0) })

            assertTrue("render did not finish", finished.await(120, TimeUnit.SECONDS))
            assertNull("render failed: ${failure.get()}", failure.get())
            assertTrue("total width ${totalWidth.get()}", totalWidth.get() > 0)
            assertTrue("total height ${totalHeight.get()}", totalHeight.get() > 0)
            assertTrue("no partials rendered", pngs.isNotEmpty())
            for (png in pngs) {
                assertTrue("unexpected image size ${png.size}", png.size > 8)
                assertEqualsByte(0x89.toByte(), png[0])
                assertEqualsByte('P'.code.toByte(), png[1])
                assertEqualsByte('N'.code.toByte(), png[2])
                assertEqualsByte('G'.code.toByte(), png[3])
            }
        } finally {
            renderer.destroy()
        }
    }

    @Test
    fun apiLoadsTexScoreAndPlaysIt() {
        val api = DesktopAlphaTabApi()
        try {
            val loaded = CountDownLatch(1)
            val loadError = AtomicReference<Throwable?>(null)
            api.error.on { e ->
                loadError.set(e)
                loaded.countDown()
            }
            api.scoreLoaded.on { loaded.countDown() }

            api.tex(TEX)

            assertTrue("score did not load", loaded.await(120, TimeUnit.SECONDS))
            assertNull("load failed: ${loadError.get()}", loadError.get())
            assertNotNull("no score loaded", api.score)

            awaitReady(api)
            assertTrue("player never became ready for playback", api.isReadyForPlayback)

            api.isLooping = true
            val startTick = api.tickPosition
            var started = false
            val playDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
            while (!started && System.nanoTime() < playDeadline) {
                started = api.play()
                if (!started) {
                    Thread.sleep(100)
                }
            }
            assertTrue("play() did not start playback", started)

            var maxTick = startTick
            val advanceDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
            while (maxTick <= startTick + 200 && System.nanoTime() < advanceDeadline) {
                maxTick = max(maxTick, api.tickPosition)
                if (maxTick <= startTick + 200) {
                    Thread.sleep(50)
                }
            }
            assertTrue(
                "playback position did not advance (start=$startTick, max=$maxTick)",
                maxTick > startTick + 200
            )

            api.pause()
            val pauseDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
            while (api.playerState != PlayerState.Paused && System.nanoTime() < pauseDeadline) {
                Thread.sleep(50)
            }
            assertTrue("player did not pause", api.playerState == PlayerState.Paused)

            api.stop()
        } finally {
            api.destroy()
        }
    }

    private fun awaitReady(api: DesktopAlphaTabApi) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
        while (!api.isReadyForPlayback && System.nanoTime() < deadline) {
            Thread.sleep(100)
        }
    }

    private fun assertEqualsTitle(title: String?) {
        assertTrue("unexpected title: $title", title == TEX_TITLE)
    }

    private fun assertEqualsByte(expected: Byte, actual: Byte) {
        assertTrue("expected $expected but was $actual", expected == actual)
    }

    private companion object {
        const val TEX_TITLE = "AlphaTab Desktop Smoke Test"

        // alphaTex in the shape of alphaTab's own importer tests: metadata, then staff
        // notes as fret.string.duration, dotted notes and rests.
        val TEX = """
            \title "AlphaTab Desktop Smoke Test"
            \tempo 200
            .
            0.5.2 1.5.4 3.4.4 | 5.3.8 5.3.8 5.3.8 5.3.8 r.2
        """.trimIndent()
    }
}
