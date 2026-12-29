package alphaTab.platform.desktop

import alphaTab.Logger
import alphaTab.synth.ISynthOutputDevice
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine

/**
 * The output devices Java Sound sees on this machine and opening their lines: the desktop
 * counterpart of the device lists `AudioManager` provides on Android. A device id is the index
 * of its mixer in [AudioSystem.getMixerInfo], stable for the lifetime of the JVM.
 */
internal object DesktopAudioDevices {
    /** The number of frames pulled and written per iteration of the output loops. */
    const val QUANTUM_FRAMES = 512

    /** A pending device change meaning "no change pending". */
    const val NO_PENDING_DEVICE = Int.MIN_VALUE

    /** A pending device change meaning the system default output (`null` device). */
    const val DEFAULT_DEVICE = -1

    /** The output devices that can play [format], in mixer order. */
    fun enumerate(format: AudioFormat): List<ISynthOutputDevice> {
        val lineInfo = DataLine.Info(SourceDataLine::class.java, format)
        val result = mutableListOf<ISynthOutputDevice>()
        for ((index, info) in AudioSystem.getMixerInfo().withIndex()) {
            val mixer = try {
                AudioSystem.getMixer(info)
            } catch (_: Exception) {
                continue
            }
            if (mixer.isLineSupported(lineInfo)) {
                result.add(DesktopOutputDevice(index, info.name))
            }
        }
        return result
    }

    /**
     * Opens and starts a line playing [format] on the mixer with [mixerIndex], or on the
     * system default output for `null`/[DEFAULT_DEVICE]; `null` when no line could be opened
     * (a machine without any audio device, e.g. a headless server), which the outputs treat
     * as playing to nowhere at the wall-clock rate.
     */
    fun openLine(format: AudioFormat, mixerIndex: Int?, bufferSizeBytes: Int = 0): SourceDataLine? {
        val lineInfo = DataLine.Info(SourceDataLine::class.java, format)
        val line = try {
            if (mixerIndex == null || mixerIndex == DEFAULT_DEVICE) {
                AudioSystem.getLine(lineInfo) as SourceDataLine
            } else {
                val infos = AudioSystem.getMixerInfo()
                if (mixerIndex !in infos.indices) {
                    Logger.warning("AlphaSynth", "Audio device $mixerIndex does not exist; using the default output")
                    AudioSystem.getLine(lineInfo) as SourceDataLine
                } else {
                    val mixer = AudioSystem.getMixer(infos[mixerIndex])
                    if (!mixer.isLineSupported(lineInfo)) {
                        Logger.warning("AlphaSynth", "Audio device $mixerIndex cannot play ${format.sampleRate} Hz; using the default output")
                        AudioSystem.getLine(lineInfo) as SourceDataLine
                    } else {
                        mixer.getLine(lineInfo) as SourceDataLine
                    }
                }
            }
        } catch (e: Exception) {
            Logger.warning("AlphaSynth", "No audio output available (${e.message}); playback runs without sound")
            return null
        }
        return try {
            val buffer = if (bufferSizeBytes > 0) bufferSizeBytes else maxOf(line.bufferSize, format.frameSize * QUANTUM_FRAMES * 4)
            line.open(format, buffer)
            line.start()
            line
        } catch (e: Exception) {
            Logger.warning("AlphaSynth", "Could not open the audio output (${e.message}); playback runs without sound")
            try {
                line.close()
            } catch (_: Exception) {
            }
            null
        }
    }

    /** The mixer index a device id of [enumerate] denotes, or [DEFAULT_DEVICE] for `null`/foreign ids. */
    fun mixerIndexOf(device: ISynthOutputDevice?): Int =
        device?.deviceId?.toIntOrNull() ?: DEFAULT_DEVICE
}

/** An output mixer of Java Sound; see [DesktopAudioDevices]. */
internal class DesktopOutputDevice(
    mixerIndex: Int,
    override val label: String
) : ISynthOutputDevice {
    override val deviceId: String = mixerIndex.toString()

    // Java Sound has no notion of a selectable default besides "no selection" (null).
    override val isDefault: Boolean = false
}
