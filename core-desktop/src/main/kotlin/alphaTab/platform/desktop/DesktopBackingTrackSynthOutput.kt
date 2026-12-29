@file:OptIn(ExperimentalUnsignedTypes::class)

package alphaTab.platform.desktop

import alphaTab.EventEmitter
import alphaTab.EventEmitterOfT
import alphaTab.IEventEmitter
import alphaTab.IEventEmitterOfT
import alphaTab.Logger
import alphaTab.collections.List as AlphaList
import alphaTab.core.ecmaScript.Float32Array
import alphaTab.model.BackingTrack
import alphaTab.synth.IBackingTrackSynthOutput
import alphaTab.synth.ISynthOutputDevice
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.FloatControl
import javax.sound.sampled.SourceDataLine
import kotlin.math.log10
import kotlin.math.min

/**
 * The desktop backing-track output: the embedded audio of a score (`BackingTrack.rawAudioFile`)
 * decoded by Java Sound and played from a `SourceDataLine` by a writer thread, mirroring
 * `AndroidBackingTrackSynthOutput` (whose `MediaPlayer` has no desktop counterpart).
 *
 * Java Sound decodes WAV, AIFF and AU out of the box; MP3 and other formats load only with a
 * matching service provider on the classpath. A track that cannot be decoded is skipped with
 * a warning and reported as ended, so the synced synthesizer does not hang waiting for it.
 *
 * @param synthInvoke Runs an action on the thread of the synthesizer (the facade's
 *   `beginInvoke`), where the time updates are raised.
 */
internal class DesktopBackingTrackSynthOutput(
    private val synthInvoke: (action: () -> Unit) -> Unit
) : IBackingTrackSynthOutput {
    companion object {
        private const val SAMPLE_RATE = 44100
        private const val CHUNK_FRAMES = 1024
    }

    private val _format = AudioFormat(SAMPLE_RATE.toFloat(), 16, 2, true, false)
    private val _lock = Any()
    private val _scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "alphaTab backing track clock").apply { isDaemon = true }
    }

    @Volatile
    private var _pcm: ByteArray? = null

    @Volatile
    private var _totalFrames = 0L

    /** Frames taken from [_pcm] by the writer, on the media timeline. */
    @Volatile
    private var _sourceFrames = 0L

    @Volatile
    private var _playing = false

    @Volatile
    private var _destroyed = false

    @Volatile
    private var _endedFired = false

    @Volatile
    private var _masterVolume = 1.0

    @Volatile
    private var _playbackRate = 1.0

    @Volatile
    private var _selected: ISynthOutputDevice? = null

    @Volatile
    private var _pendingMixer = DesktopAudioDevices.NO_PENDING_DEVICE

    @Volatile
    private var _line: SourceDataLine? = null

    private var _ticker: ScheduledFuture<*>? = null

    private val _writer: Thread

    /**
     * Fired on the synthesizer thread when the media played to its end, which the media time alone does
     * not tell apart from a pause.
     */
    internal val mediaEnded: IEventEmitter = EventEmitter()

    init {
        val writer = Thread({ runWriter() }, "alphaTab backing track output")
        writer.isDaemon = true
        _writer = writer
        writer.start()
    }

    override var masterVolume: Double
        get() = _masterVolume
        set(value) {
            _masterVolume = value
            applyGain()
        }

    override var playbackRate: Double
        get() = _playbackRate
        set(value) {
            _playbackRate = if (value > 0.0) value else 1.0
        }

    override val backingTrackDuration: Double
        get() = _totalFrames * 1000.0 / SAMPLE_RATE

    override val sampleRate: Double
        get() = SAMPLE_RATE.toDouble()

    override val ready: IEventEmitter = EventEmitter()
    override val samplesPlayed: IEventEmitterOfT<Double> = EventEmitterOfT()
    override val timeUpdate: IEventEmitterOfT<Double> = EventEmitterOfT()
    override val sampleRequest: IEventEmitter = EventEmitter()

    override fun loadBackingTrack(backingTrack: BackingTrack) {
        val pcm = decode(backingTrack)
        synchronized(_lock) {
            _pcm = pcm
            _totalFrames = if (pcm == null) 0 else (pcm.size / _format.frameSize).toLong()
            _sourceFrames = 0
            _endedFired = false
        }
        flushLine()
        if (pcm == null) {
            // Nothing will ever play; end at once instead of leaving the player waiting.
            synthInvoke { (mediaEnded as EventEmitter).trigger() }
        }
    }

    override fun seekTo(time: Double) {
        val frames = (time * SAMPLE_RATE / 1000.0).toLong().coerceIn(0, _totalFrames)
        synchronized(_lock) {
            _sourceFrames = frames
            if (frames < _totalFrames) {
                _endedFired = false
            }
        }
        flushLine()
    }

    override fun open(bufferTimeInMilliseconds: Double) {
        (ready as EventEmitter).trigger()
    }

    override fun play() {
        _playing = true
        if (_line == null) {
            reopenLine(DesktopAudioDevices.mixerIndexOf(_selected))
        }
        if (_ticker == null) {
            _ticker = _scheduler.scheduleWithFixedDelay({ updatePosition() }, 0, 50, TimeUnit.MILLISECONDS)
        }
    }

    override fun pause() {
        _playing = false
        _ticker?.cancel(false)
        _ticker = null
    }

    override fun addSamples(samples: Float32Array) {
    }

    override fun resetSamples() {
    }

    override fun activate() {
    }

    override fun destroy() {
        synchronized(_lock) {
            if (_destroyed) {
                return
            }
            _destroyed = true
            _playing = false
        }
        _ticker?.cancel(false)
        _ticker = null
        _scheduler.shutdownNow()
        closeLine()
        try {
            _writer.join(1000)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    override suspend fun enumerateOutputDevices(): AlphaList<ISynthOutputDevice> =
        AlphaList(DesktopAudioDevices.enumerate(_format))

    override suspend fun setOutputDevice(device: ISynthOutputDevice?) {
        synchronized(_lock) {
            if (_destroyed) {
                return
            }
            _selected = device
            _pendingMixer = DesktopAudioDevices.mixerIndexOf(device)
        }
    }

    override suspend fun getOutputDevice(): ISynthOutputDevice? = _selected

    private fun decode(backingTrack: BackingTrack): ByteArray? {
        val raw = backingTrack.rawAudioFile
        if (raw == null) {
            Logger.warning("AlphaSynth", "The score carries no backing track audio; playing without it")
            return null
        }
        return try {
            val input = AudioSystem.getAudioInputStream(ByteArrayInputStream(raw.buffer.asByteArray()))
            val converted = if (input.format == _format) input else AudioSystem.getAudioInputStream(_format, input)
            converted.use { it.readBytes() }
        } catch (e: Exception) {
            Logger.warning(
                "AlphaSynth",
                "The backing track cannot be decoded on this platform (${e.message}). " +
                    "Java Sound reads WAV/AIFF out of the box and other formats (e.g. MP3) only with a " +
                    "matching service provider on the classpath; playing without the backing track."
            )
            null
        }
    }

    private fun runWriter() {
        val chunk = ByteArray(CHUNK_FRAMES * 4 * _format.frameSize)
        while (!_destroyed) {
            val pending = _pendingMixer
            if (pending != DesktopAudioDevices.NO_PENDING_DEVICE) {
                _pendingMixer = DesktopAudioDevices.NO_PENDING_DEVICE
                reopenLine(pending)
            }
            val pcm = _pcm
            if (!_playing || pcm == null) {
                LockSupport.parkNanos(10_000_000)
                continue
            }
            val pos = _sourceFrames
            val total = _totalFrames
            if (pos >= total) {
                if (!_endedFired) {
                    _endedFired = true
                    synthInvoke { (mediaEnded as EventEmitter).trigger() }
                }
                LockSupport.parkNanos(10_000_000)
                continue
            }

            val rate = _playbackRate
            var take = min(CHUNK_FRAMES.toLong(), total - pos)
            if (rate > 1.0) {
                take = min(total - pos, maxOf(CHUNK_FRAMES.toLong(), (CHUNK_FRAMES * rate).toLong()))
            }
            val bytePos = (pos * _format.frameSize).toInt()
            val byteCount = (take * _format.frameSize).toInt()
            System.arraycopy(pcm, bytePos, chunk, 0, byteCount)
            _sourceFrames = pos + take

            val line = _line
            val started = System.nanoTime()
            if (line != null) {
                var offset = 0
                var failed = false
                while (offset < byteCount && !_destroyed) {
                    val written = try {
                        line.write(chunk, offset, byteCount - offset)
                    } catch (e: Exception) {
                        Logger.warning("AlphaSynth", "The backing track output failed (${e.message})")
                        failed = true
                        break
                    }
                    if (written < 0) {
                        failed = true
                        break
                    }
                    if (written == 0) {
                        break
                    }
                    offset += written
                }
                if (failed) {
                    closeLine()
                }
            }
            // With a line, write() back-pressures at the device rate (1.0); a rate below
            // that stretches the media by sleeping the difference, a missing line paces
            // the whole chunk by the wall clock.
            val chunkNanos = ((take * 1_000_000_000.0) / SAMPLE_RATE / rate).toLong()
            if (line == null) {
                LockSupport.parkNanos(chunkNanos)
            } else if (rate < 1.0) {
                val wait = chunkNanos - (System.nanoTime() - started)
                if (wait > 0) {
                    LockSupport.parkNanos(wait)
                }
            }
        }
    }

    private fun updatePosition() {
        val timePos = currentTimeMs()
        synthInvoke {
            (timeUpdate as EventEmitterOfT<Double>).trigger(timePos)
        }
    }

    /** The presented media time: writer progress minus what the line still holds back. */
    private fun currentTimeMs(): Double {
        var frames = _sourceFrames
        val line = _line
        if (line != null) {
            try {
                val bufferedBytes = (line.bufferSize - line.available()).coerceAtLeast(0)
                frames -= (bufferedBytes / maxOf(1, _format.frameSize)).toLong()
            } catch (_: Exception) {
            }
        }
        return frames.coerceAtLeast(0) * 1000.0 / SAMPLE_RATE
    }

    private fun reopenLine(mixerIndex: Int) {
        closeLine()
        _line = DesktopAudioDevices.openLine(_format, mixerIndex, _format.frameSize * SAMPLE_RATE / 10)
        applyGain()
    }

    private fun closeLine() {
        val line = _line
        _line = null
        if (line != null) {
            try {
                line.stop()
            } catch (_: Exception) {
            }
            try {
                line.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun flushLine() {
        try {
            _line?.flush()
        } catch (_: Exception) {
        }
    }

    private fun applyGain() {
        val line = _line ?: return
        try {
            val control = line.getControl(FloatControl.Type.MASTER_GAIN) as? FloatControl ?: return
            val gainDb = if (_masterVolume <= 0.0) control.minimum else (20.0 * log10(_masterVolume)).toFloat()
            control.value = gainDb.coerceIn(control.minimum, control.maximum)
        } catch (_: Exception) {
            // The line has no gain control; the volume stays logical only.
        }
    }
}
