@file:OptIn(ExperimentalUnsignedTypes::class)

package alphaTab.platform.desktop

import alphaTab.AlphaTabApiBase
import alphaTab.EventEmitter
import alphaTab.EventEmitterOfT
import alphaTab.IEventEmitter
import alphaTab.Logger
import alphaTab.core.ecmaScript.Error
import alphaTab.core.ecmaScript.Uint8Array
import alphaTab.importer.ScoreLoader
import alphaTab.model.Score
import alphaTab.platform.IPlatformFacade
import alphaTab.platform.InitialSource
import alphaTab.platform.jvm.JavaSynthPlayerOutputFactory
import alphaTab.platform.jvm.JavaThreadAlphaTabRendererWorker
import alphaTab.platform.jvm.MediaPlayerSoundFont
import alphaTab.platform.worker.AlphaTabWorkerScoreRenderer
import alphaTab.rendering.IScoreRenderer
import alphaTab.rendering.RenderFinishedEventArgs
import alphaTab.synth.AlphaSynth
import alphaTab.synth.DesktopSynthDevice
import alphaTab.synth.ExternalMediaSynthOutput
import alphaTab.synth.IAlphaSynth
import alphaTab.synth.IAudioExporterWorker
import alphaTab.synth.createWithAudioDevice
import alphaTab.synth.player.SynthPlayerFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import javax.swing.SwingUtilities
import java.io.File
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * The platform services of the desktop API objects, independent of the host displaying them.
 *
 * It mirrors `AndroidPlatformFacade`: worker renderer and players on their own threads,
 * replies posted to the UI thread. On desktop the UI thread is the Swing EDT behind
 * `Dispatchers.Main` of Compose Desktop; where no Main dispatcher module is on the classpath
 * (a headless JVM using the engine without a window) an EDT dispatcher of our own stands in,
 * and only where Swing itself is unavailable a dedicated single thread does.
 */
internal class DesktopPlatformFacade<TSettings> : IPlatformFacade<TSettings> {
    private val _scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var _isDestroyed = false

    /** The dispatcher reading and parsing the data of `load` and `loadSoundFont`. */
    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    /** Counts the loads; a finished read only applies if no later load started. */
    private var _loadId = 0
    private var _pendingLoad: Job? = null

    /** Whether a load read on the [ioDispatcher] is still running. */
    internal val isLoadPending: Boolean
        get() = _pendingLoad != null

    private lateinit var _api: AlphaTabApiBase<TSettings>

    private val _mainDispatcher: CoroutineDispatcher
    private val _isSwingMain: Boolean
    private val _mainScope: CoroutineScope
    private val _mainThread = AtomicReference<Thread?>(null)

    init {
        val main = probeMainDispatcher()
        if (main != null) {
            _mainDispatcher = main
            _isSwingMain = true
        } else if (isSwingAvailable()) {
            // No Main dispatcher module (kotlinx-coroutines-swing) on the classpath:
            // the placeholder Dispatchers.Main only fails when used, so dispatch to the
            // Swing EDT directly, exactly like that module would.
            _mainDispatcher = SwingMainDispatcher
            _isSwingMain = true
        } else {
            _mainDispatcher = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "AlphaTabMain").apply { isDaemon = true }
            }.asCoroutineDispatcher()
            _isSwingMain = false
        }
        _mainScope = CoroutineScope(SupervisorJob() + _mainDispatcher)
        if (!_isSwingMain) {
            _mainScope.launch { _mainThread.set(Thread.currentThread()) }
        }
    }

    /**
     * The process-wide `Dispatchers.Main`, or null where no Main dispatcher module is on the
     * classpath. Merely reading `Dispatchers.Main` never fails: the placeholder reported in
     * that case only throws once a coroutine actually dispatches on it, so ask whether it
     * would dispatch (which runs nothing, and so cannot deadlock on a UI thread).
     */
    private fun probeMainDispatcher(): CoroutineDispatcher? {
        val candidate = try {
            Dispatchers.Main
        } catch (_: Throwable) {
            return null
        }
        return try {
            candidate.isDispatchNeeded(EmptyCoroutineContext)
            candidate
        } catch (_: Throwable) {
            null
        }
    }

    private fun isSwingAvailable(): Boolean = try {
        SwingUtilities.isEventDispatchThread()
        true
    } catch (_: Throwable) {
        false
    }

    /** A `Dispatchers.Main` backed by the Swing EDT, for classpaths without one. */
    private object SwingMainDispatcher : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (SwingUtilities.isEventDispatchThread()) {
                block.run()
            } else {
                SwingUtilities.invokeLater(block)
            }
        }

        override fun isDispatchNeeded(context: CoroutineContext): Boolean =
            !SwingUtilities.isEventDispatchThread()

        override fun toString(): String = "SwingMainDispatcher"
    }

    override val resizeThrottle: Double
        get() = 25.0

    override val areWorkersSupported: Boolean
        get() = true

    override val canRender: Boolean
        get() = true

    override val canRenderChanged: IEventEmitter = EventEmitter()

    override val isUiThread: Boolean
        get() = if (_isSwingMain) {
            SwingUtilities.isEventDispatchThread()
        } else {
            Thread.currentThread() === _mainThread.get()
        }

    override fun initialize(api: AlphaTabApiBase<TSettings>) {
        _api = api
        // a score displayed by any means supersedes the read of a pending load
        api.scoreLoaded.on { cancelPendingLoad() }
    }

    override fun destroy() {
        _isDestroyed = true
        _scope.cancel()
        _mainScope.cancel()
    }

    override fun createWorkerRenderer(): IScoreRenderer {
        val worker = JavaThreadAlphaTabRendererWorker(this::postToUi)
        return AlphaTabWorkerScoreRenderer(_api.settings, worker, _api.surface.renderScale)
    }

    override fun postToUi(action: () -> Unit) {
        _mainScope.launch { action() }
    }

    override fun now(): Double = System.nanoTime() / 1_000_000.0

    override fun discardRenderResult(result: RenderFinishedEventArgs) {
        DesktopRenderImages.discard(result)
    }

    override fun initialSource(): InitialSource? = null

    override fun triggerEvent(name: String, details: Any?, nativeEvent: Any?) {
        // Kotlin code receives the events through the emitters of the API object.
    }

    /**
     * The default SoundFont bundled with this library at `/alphatab-desktop/default.sf3`
     * (or a file named by the `alphatab.soundFont.path` system property, or the resource
     * `/alphaTab/default.sf3` the Android artifact ships a copy at); `null` when none is found.
     */
    private fun openDefaultSoundFont(): InputStream? {
        val overridePath = System.getProperty("alphatab.soundFont.path")
        if (overridePath != null) {
            val file = File(overridePath)
            if (file.exists()) {
                return file.inputStream()
            }
        }
        val stream = DesktopPlatformFacade::class.java.getResourceAsStream(DesktopEnvironment.DEFAULT_SOUND_FONT_RESOURCE)
            ?: DesktopPlatformFacade::class.java.getResourceAsStream(DesktopEnvironment.ANDROID_SOUND_FONT_RESOURCE)
        if (stream == null) {
            Logger.info(
                "AlphaSynth",
                "No default SoundFont found (resource ${DesktopEnvironment.DEFAULT_SOUND_FONT_RESOURCE}); " +
                    "the synthesizer plays once a SoundFont is loaded"
            )
        }
        return stream
    }

    /**
     * The outputs of the players and audio exporters: synthesis threads replying on the UI
     * thread, synthesized playback on a [DesktopSynthDevice] (or silently where no audio
     * device can be opened).
     */
    private val _synthOutputs: JavaSynthPlayerOutputFactory by lazy {
        JavaSynthPlayerOutputFactory(this::postToUi) { sink, sampleRate ->
            openDesktopDevice(sink, sampleRate)
        }
    }

    private fun openDesktopDevice(sink: alphaTab.synth.SynthAudioSink, sampleRate: Int) =
        try {
            DesktopSynthDevice(sink, sampleRate)
        } catch (e: Throwable) {
            Logger.warning("AlphaSynth", "Could not open the desktop audio device (${e.message}); the player renders without sound")
            null
        }

    override fun createWorkerPlayer(): IAlphaSynth {
        val player = AlphaSynth.createWithAudioDevice(_api.settings, this::postToUi) { sink, sampleRate ->
            openDesktopDevice(sink, sampleRate)
        }
        player.ready.on {
            readDefaultSoundFont()?.let { player.loadSoundFont(it, false) }
        }
        return player
    }

    /** The data of the default SoundFont, see [openDefaultSoundFont]. */
    internal fun readDefaultSoundFont(): Uint8Array? {
        return openDefaultSoundFont()?.use {
            Uint8Array(it.readBytes())
        }
    }

    /** A player following a media; plays the song with the default sound font in the mixed player modes. */
    private fun withDefaultSoundFont(player: IAlphaSynth): IAlphaSynth =
        MediaPlayerSoundFont.loadWhenReady(player, _api.settings, this::postToUi, this::readDefaultSoundFont)

    override fun createWorkerAudioExporter(synth: IAlphaSynth?): IAudioExporterWorker {
        return SynthPlayerFactory.createAudioExporter(_synthOutputs, synth)
    }

    override fun createBackingTrackPlayer(): IAlphaSynth {
        val output = DesktopBackingTrackSynthOutput(this::beginInvoke)
        return withDefaultSoundFont(
            SynthPlayerFactory.createExternalPlayer(_synthOutputs, output, _api.settings, output.mediaEnded)
        )
    }

    override fun createExternalMediaPlayer(): IAlphaSynth {
        return withDefaultSoundFont(
            SynthPlayerFactory.createExternalPlayer(_synthOutputs, ExternalMediaSynthOutput(), _api.settings)
        )
    }

    override fun beginInvoke(action: () -> Unit) {
        // post to "own" event loop if running inside worker
        val renderWorker = JavaThreadAlphaTabRendererWorker.currentThreadWorker
        if (renderWorker != null) {
            renderWorker.postToWorker(action)
            return
        }
        postToUi(action)
    }

    // The delay runs off the UI thread; only the action is posted to it.
    override fun throttle(action: () -> Unit, delay: Double): () -> Unit {
        var job: Job? = null
        return {
            job?.cancel()
            @Suppress("AssignedValueIsNeverRead")
            job = _scope.launch {
                delay(delay.toLong())
                postToUi(action)
            }
        }
    }

    /**
     * Loads a score from [data]: a [Score], bytes, an input stream, a function opening one, a
     * [java.io.File], a [java.nio.file.Path], a [java.net.URL], a URI string or an asset source.
     * Everything but a [Score] is read and parsed on the [ioDispatcher], and [success] or [error]
     * is posted to the main thread. A new load cancels the read of a pending one.
     */
    override fun load(
        data: Any?,
        success: (arg1: Score) -> Unit,
        error: (arg1: Error) -> Unit
    ): Boolean {
        if (data is Score) {
            cancelPendingLoad()
            success(data)
            return true
        }

        val read = DesktopDataSource.reader(data) ?: return false
        val settings = _api.settings
        cancelPendingLoad()
        val loadId = _loadId
        fun complete(apply: () -> Unit) {
            postToUi {
                if (!_isDestroyed && loadId == _loadId) {
                    _pendingLoad = null
                    apply()
                }
            }
        }
        _pendingLoad = _scope.launch(ioDispatcher) {
            val score = try {
                ScoreLoader.loadScoreFromBytes(read(), settings)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                complete { error(e) }
                return@launch
            }
            complete { success(score) }
        }
        return true
    }

    /** Cancels a pending read and drops its result; later loads are not affected. */
    private fun cancelPendingLoad() {
        _loadId++
        val pending = _pendingLoad ?: return
        _pendingLoad = null
        pending.cancel()
    }

    override fun loadSoundFont(data: Any?, append: Boolean): Boolean {
        val player = _api.player ?: return false
        val read = DesktopDataSource.reader(data) ?: return false
        if (!DesktopDataSource.isDeferred(data)) {
            player.loadSoundFont(read(), append)
            return true
        }

        _scope.launch(ioDispatcher) {
            val bytes = try {
                read()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                postToUi {
                    if (!_isDestroyed) {
                        (player.soundFontLoadFailed as EventEmitterOfT<Error>).trigger(e)
                    }
                }
                return@launch
            }
            postToUi {
                if (!_isDestroyed) {
                    _api.player?.loadSoundFont(bytes, append)
                }
            }
        }
        return true
    }
}
