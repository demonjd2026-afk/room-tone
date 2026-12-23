package dev.roomtone.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import dev.roomtone.core.Decay
import dev.roomtone.core.Measured

/** Listens for one clap through the microphone and measures how long the real room's echo lasts. */
object Clap {
    const val RATE = 44100
    const val SECONDS = 4

    /** What came of one listen: a reading, or the reason there is none. */
    class Heard(val measured: Measured?, val problem: String?, val peak: Float)

    /**
     * True on an emulator, where the microphone belongs to the computer and so hears a different room from the one
     * on screen. The comparison with the model only means something on a headset.
     */
    val emulated: Boolean by lazy {
        val marks = listOf(Build.FINGERPRINT, Build.HARDWARE, Build.MODEL, Build.PRODUCT, Build.DEVICE).joinToString(" ").lowercase()
        listOf("generic", "emulator", "ranchu", "goldfish", "sdk_gphone", "emu64").any { it in marks }
    }

    /** Records for [SECONDS] and measures the clap in it. Blocks; call it off the main thread. */
    @SuppressLint("MissingPermission")
    fun listen(): Heard {
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE / 5)
        // Unprocessed first: automatic gain and noise suppression would reshape the very decay being measured.
        val sources = listOf(MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        var recorder: AudioRecord? = null
        for (source in sources) {
            val r = runCatching { AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size * 2) }.getOrNull()
            if (r != null && r.state == AudioRecord.STATE_INITIALIZED) { recorder = r; Log.i("RoomTone", "clap: recording from source $source"); break }
            r?.release()
        }
        if (recorder == null) return Heard(null, "The microphone could not be opened.", 0f)
        val samples = FloatArray(RATE * SECONDS)
        val chunk = ShortArray(size)
        var filled = 0
        try {
            recorder.startRecording()
            while (filled < samples.size) {
                val n = recorder.read(chunk, 0, minOf(chunk.size, samples.size - filled))
                if (n <= 0) break
                for (i in 0 until n) samples[filled + i] = chunk[i] / 32768f
                filled += n
            }
        } catch (e: Exception) {
            Log.w("RoomTone", "clap: recording failed", e)
        } finally {
            runCatching { recorder.stop() }; recorder.release()
        }
        if (filled < RATE) return Heard(null, "The microphone gave no sound.", 0f)
        val heard = samples.copyOf(filled)
        val peak = heard.maxOf { kotlin.math.abs(it) }
        val measured = Decay.measure(heard, RATE)
        Log.i("RoomTone", "clap: %d samples, peak %.3f, emulated=%s, speech rt=%s, bands=%s, range=%s".format(
            filled, peak, emulated, measured?.speechRt, measured?.rt?.joinToString { "%.2f".format(it) }, measured?.range?.joinToString { "%.0f".format(it) }))
        val problem = when {
            measured != null -> null
            peak < 0.002f -> "The microphone heard nothing at all. Check it is switched on."
            peak < 0.03f -> "That was too quiet to measure. Clap once, loudly, close to the microphone."
            else -> "No clear clap was heard. Clap once, sharply, while it listens."
        }
        return Heard(measured, problem, peak)
    }
}
