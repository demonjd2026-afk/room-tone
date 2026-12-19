package dev.roomtone.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import dev.roomtone.core.Acoustics
import dev.roomtone.core.Bands
import dev.roomtone.core.Point
import dev.roomtone.core.Room
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Makes a short run of claps audible as the model says the room would return them, in stereo.
 *
 * Four claps a fifth of a second apart, about the pace of syllables, because that is where a room's echo does
 * its harm: in a live room each clap is still ringing when the next arrives. A single clap hides that.
 *
 * The sound is built from the same quantities the readings use, in five octave bands from 250 Hz to 4 kHz:
 * the direct sound and every traced reflection at its own delay, strength per band, and direction, then a
 * decaying wash of noise per band whose energy and decay time are the model's late field and reverberation
 * time. Direction is conveyed the simple way: a reflection from the right reaches the right ear a little
 * sooner and a little louder. It is not a measured head, so it places sounds to the side, not above or behind.
 * Flutter echo is not rendered.
 */
object Tone {
    private const val RATE = 48_000
    private const val DRY_PEAK = 0.40f // the direct clap's peak, as a share of full scale, the same for every room
    private const val CLAPS = 4
    private const val GAP = RATE / 5 // samples between claps
    /** The octave bands rendered: 250 Hz to 4 kHz, as indices into [Bands]. */
    private val RENDERED = intArrayOf(1, 2, 3, 4, 5)
    /** How much of a clap's energy sits in each rendered band: strongest around 1 to 2 kHz. */
    private val SPECTRUM = floatArrayOf(0.5f, 0.8f, 1.0f, 0.9f, 0.6f)
    /** Half the width of a head: how much sooner, at most, sound from one side reaches the nearer ear. */
    private const val EAR_LEAD_SAMPLES = 0.00026f * RATE
    private const val EAR_SHADOW = 0.3f
    /**
     * "The echo alone" leaves out the clap itself and everything in the first 50 ms, which the ear fuses with it,
     * and plays only what arrives later: the part of a room's answer that blurs speech. It is turned up by the
     * same fixed amount (3 dB) whatever the room, so two rooms can still be compared by loudness.
     */
    private const val ECHO_FROM = 0.050f
    private const val ECHO_BOOST = 1.4f

    /** A band-pass filter (one octave wide) run over [x]. */
    private fun band(x: FloatArray, centre: Int): FloatArray {
        val w = 2.0 * PI * centre / RATE
        val alpha = sin(w) / (2.0 * 1.414)
        val a0 = 1.0 + alpha
        val b0 = alpha / a0; val b2 = -alpha / a0
        val a1 = -2.0 * cos(w) / a0; val a2 = (1.0 - alpha) / a0
        val y = FloatArray(x.size)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val v = b0 * x[i] + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x[i].toDouble(); y2 = y1; y1 = v
            y[i] = v.toFloat()
        }
        return y
    }

    private fun energy(x: FloatArray): Float { var e = 0f; for (v in x) e += v * v; return e }

    /** A dry clap split into bands: 25 ms of noise with a sharp attack, each band holding its share of the energy. */
    private val dry: Array<FloatArray> = run {
        val r = Random(11)
        val burst = FloatArray(RATE / 40) { i -> (r.nextFloat() * 2f - 1f) * exp(-i / (RATE * 0.004f)) }
        val parts = Array(RENDERED.size) { b ->
            val part = band(burst, Bands.CENTRES[RENDERED[b]])
            val scale = sqrt(SPECTRUM[b] / energy(part))
            FloatArray(part.size) { part[it] * scale }
        }
        // Scaled together so the whole clap peaks at 1.
        var peak = 0f
        for (i in burst.indices) { var v = 0f; for (p in parts) v += p[i]; peak = maxOf(peak, kotlin.math.abs(v)) }
        Array(parts.size) { b -> FloatArray(burst.size) { parts[b][it] / peak } }
    }

    /**
     * The claps as heard at [listener] from [source] in [room], left and right samples interleaved.
     * [rightX] and [rightZ] point to the listener's right in the room's axes. Pure arithmetic: call it off the main thread.
     */
    fun render(room: Room, source: Point, listener: Point, rightX: Float, rightZ: Float, echoOnly: Boolean = false): ShortArray {
        val one = response(room, source, listener, rightX, rightZ, echoOnly)
        // The echo alone is one clap left to ring out, so its fading can be followed to the end.
        val claps = if (echoOnly) 1 else CLAPS
        val frames = one.size / 2 + GAP * (claps - 1)
        val out = FloatArray(frames * 2)
        for (k in 0 until claps) for (i in one.indices) out[k * GAP * 2 + i] += one[i]
        return ShortArray(out.size) { (out[it] * DRY_PEAK * 32767f).toInt().coerceIn(-32767, 32767).toShort() }
    }

    /** One after the other with a short silence between, so the two can be compared by ear. Both interleaved stereo. */
    fun sequence(first: ShortArray, second: ShortArray): ShortArray {
        val pause = RATE * 6 / 10 * 2
        return ShortArray(first.size + pause + second.size) { i ->
            if (i < first.size) first[i] else if (i < first.size + pause) 0 else second[i - first.size - pause]
        }
    }

    /** What the room returns for one clap, interleaved stereo, with the direct sound's peak near 1. */
    private fun response(room: Room, source: Point, listener: Point, rightX: Float, rightZ: Float, echoOnly: Boolean): FloatArray {
        val r = Acoustics.response(room, source, listener)
        val direct = r.taps.first().energy
        val longest = RENDERED.maxOf { r.rt60[it] }
        val frames = (RATE * (longest * 1.3f + 0.2f)).toInt().coerceIn(RATE / 2, RATE * 4)
        val out = FloatArray(frames * 2)

        // Every traced reflection: the dry clap again, later, quieter band by band by what the surfaces it touched
        // took, and a little sooner and louder in the ear on the side it comes from.
        val gains = FloatArray(RENDERED.size)
        for (tap in r.taps) {
            if (echoOnly && tap.delaySeconds <= ECHO_FROM) continue
            val side = (tap.fromX * rightX + tap.fromZ * rightZ).coerceIn(-1f, 1f) // +1: from the right
            for (b in RENDERED.indices) gains[b] = sqrt(tap.energy[RENDERED[b]] / direct[RENDERED[b]])
            val at = tap.delaySeconds * RATE
            for (ear in 0..1) {
                val sign = if (ear == 0) -1f else 1f // left ear, right ear
                val start = (at + EAR_LEAD_SAMPLES * (1f - sign * side)).toInt()
                val level = 1f + EAR_SHADOW * sign * side
                for (i in dry[0].indices) {
                    val frame = start + i
                    if (frame >= frames) break
                    var v = 0f
                    for (b in RENDERED.indices) v += gains[b] * dry[b][i]
                    out[frame * 2 + ear] += level * v
                }
            }
        }

        // Everything later: per band, noise carrying the energy the model gives the late field, fading at that band's
        // rate. The two ears get different noise, as they do in a real room.
        val from = (r.window * RATE).toInt()
        val length = frames - from
        if (length > 0) for (ear in 0..1) {
            val noise = Random(23 + ear)
            val white = FloatArray(length) { noise.nextFloat() * 2f - 1f }
            for (b in RENDERED.indices) {
                val index = RENDERED[b]
                val part = band(white, Bands.CENTRES[index])
                val rt = r.rt60[index]
                var e = 0f
                for (i in 0 until length) { part[i] *= exp(-6.908f * i / (rt * RATE)); e += part[i] * part[i] }
                val wanted = energy(dry[b]) * r.tail[index] / direct[index]
                val scale = if (e > 0f) sqrt(wanted / e) else 0f
                for (i in 0 until length) out[(from + i) * 2 + ear] += part[i] * scale
            }
        }
        if (echoOnly) for (i in out.indices) out[i] *= ECHO_BOOST
        return out
    }

    /** Plays interleaved stereo samples once. Failure to play is logged, never thrown. */
    fun play(pcm: ShortArray) {
        runCatching {
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(
                    AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
            track.write(pcm, 0, pcm.size)
            track.setNotificationMarkerPosition(pcm.size / 2 - 1)
            track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(t: AudioTrack) { t.release() }
                override fun onPeriodicNotification(t: AudioTrack) {}
            })
            track.play()
            Log.i("RoomTone", "tone: played ${pcm.size / 2} stereo frames at $RATE Hz")
        }.onFailure { Log.w("RoomTone", "tone: could not play", it) }
    }

    /** How long [pcm] lasts, in milliseconds. */
    fun millis(pcm: ShortArray): Long = pcm.size / 2 * 1000L / RATE
}
