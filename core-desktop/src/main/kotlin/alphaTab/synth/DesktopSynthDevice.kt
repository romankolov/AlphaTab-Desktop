package alphaTab.synth

import alphaTab.Logger
import alphaTab.collections.List as AlphaList
import alphaTab.platform.desktop.DesktopAudioDevices
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.locks.LockSupport
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.SourceDataLine
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The desktop device of the synthesizer player: a Java Sound `SourceDataLine` fed by a write
 * loop that pulls from a [SynthAudioSink], mirroring `AudioTrackSynthDevice` on Android. The
 * `AlphaTab` composable plays through it; without a view it is the device of
 * `AlphaSynth.createWithAudioDevice`:
 *
 * ```kotlin
 * val player = AlphaSynth.createWithAudioDevice(settings, { main.post(it) }) { sink, sampleRate ->
 *     DesktopSynthDevice(sink, sampleRate)
 * }
 * ```
 *
 * The device plays from creation to [close]. Device selection may run on any thread and is
 * applied by the output loop between two quanta; it is ignored once the device is closed.
 *
 * Where the machine has no audio device to open (a headless server or CI runner), the loop
 * keeps pulling the sink at the wall-clock rate and discards the audio instead of failing:
 * playback position reports keep advancing exactly as they would with sound, just silently.
 *
 * @param sink The ring the device plays from.
 * @param sampleRate The sample rate of the ring (Hz).
 */
public class DesktopSynthDevice(
    sink: SynthAudioSink,
    sampleRate: Int
) : ISynthAudioDevice {
    private val _sink: SynthAudioSink = sink
    private val _sampleRate: Int = sampleRate
    private val _format = AudioFormat(sampleRate.toFloat(), 16, 2, true, false)
    private val _buffer = FloatArray(QUANTUM_FRAMES * 2)
    private val _bytes = ByteBuffer.allocate(QUANTUM_FRAMES * 2 * 2).order(ByteOrder.LITTLE_ENDIAN)
    private val _lock = Any()

    @Volatile
    private var _selected: ISynthOutputDevice? = null

    @Volatile
    private var _pendingMixer = NO_PENDING_DEVICE

    @Volatile
    private var _line: SourceDataLine? = null

    private var _closed = false

    @Volatile
    private var _stopped = false

    private val _thread: Thread

    init {
        _line = DesktopAudioDevices.openLine(_format, null)
        val thread = Thread({ runLoop() }, "alphaSynth desktop output")
        thread.isDaemon = true
        thread.priority = Thread.MAX_PRIORITY
        _thread = thread
        thread.start()
    }

    override suspend fun enumerateOutputDevices(): AlphaList<ISynthOutputDevice> =
        AlphaList(DesktopAudioDevices.enumerate(_format))

    override suspend fun setOutputDevice(device: ISynthOutputDevice?) {
        synchronized(_lock) {
            if (_closed) {
                return
            }
            _selected = device
            _pendingMixer = DesktopAudioDevices.mixerIndexOf(device)
        }
    }

    override suspend fun getOutputDevice(): ISynthOutputDevice? = _selected

    override fun close() {
        synchronized(_lock) {
            if (_closed) {
                return
            }
            _closed = true
            _stopped = true
        }
        closeLine()
        try {
            _thread.join(1000)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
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

    private fun runLoop() {
        val quantumNanos = QUANTUM_FRAMES * 1_000_000_000.0 / _sampleRate
        var origin = System.nanoTime()
        var quanta = 0L
        var framesRead = 0L
        val bytes = _bytes
        val floatBuffer = _buffer
        while (!_stopped) {
            val pending = _pendingMixer
            if (pending != NO_PENDING_DEVICE) {
                _pendingMixer = NO_PENDING_DEVICE
                closeLine()
                _line = DesktopAudioDevices.openLine(_format, pending)
                origin = System.nanoTime()
                quanta = 0
            }

            val line = _line
            if (line == null) {
                // No audio device: pull at the wall-clock rate and drop the audio, so the
                // synthesis position advances as if the audio were played.
                val now = System.nanoTime()
                var due = origin + (quanta * quantumNanos).toLong()
                if (now - due > 100_000_000L) {
                    origin = now
                    quanta = 0
                    due = now
                }
                if (now < due) {
                    LockSupport.parkNanos(due - now)
                    continue
                }
                _sink.read(floatBuffer, 0, QUANTUM_FRAMES)
                framesRead += QUANTUM_FRAMES
                quanta++
                _sink.outputLatencyFrames = 0
                continue
            }

            _sink.read(floatBuffer, 0, QUANTUM_FRAMES)
            framesRead += QUANTUM_FRAMES
            convert(floatBuffer, bytes)
            var offset = 0
            val total = QUANTUM_FRAMES * 2 * 2
            var failed = false
            while (offset < total && !_stopped) {
                val written = try {
                    line.write(bytes.array(), offset, total - offset)
                } catch (e: Exception) {
                    Logger.warning("AlphaSynth", "The audio output failed (${e.message}); continuing silently")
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
                origin = System.nanoTime()
                quanta = 0
                continue
            }
            _sink.outputLatencyFrames = pendingFrames(line, framesRead)
        }
    }

    private fun pendingFrames(line: SourceDataLine, framesRead: Long): Int {
        val presented = try {
            line.longFramePosition
        } catch (_: Exception) {
            -1L
        }
        return if (presented >= 0) {
            max(0L, min(framesRead - presented, Int.MAX_VALUE.toLong())).toInt()
        } else {
            line.bufferSize / max(1, line.format.frameSize) + QUANTUM_FRAMES
        }
    }

    private fun convert(samples: FloatArray, out: ByteBuffer) {
        out.rewind()
        for (i in 0 until QUANTUM_FRAMES * 2) {
            val value = samples[i].coerceIn(-1f, 1f)
            out.putShort((value * 32767f).roundToInt().toShort())
        }
        out.rewind()
    }

    private companion object {
        const val QUANTUM_FRAMES: Int = DesktopAudioDevices.QUANTUM_FRAMES
        const val NO_PENDING_DEVICE: Int = DesktopAudioDevices.NO_PENDING_DEVICE
    }
}
