package dev.roomtone.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import dev.roomtone.core.Acoustics
import dev.roomtone.core.Point
import dev.roomtone.core.Room
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Makes a short run of claps audible as the model says the room would return them.
 *
 * Four claps a fifth of a second apart, about the pace of syllables, because that is where a room's echo does
 * its harm: in a live room each clap is still ringing when the next arrives. A single clap hides that.
 *
 * The sound is built from the same quantities the readings use, at 1 kHz: the direct sound, the six single
 * bounces at their own delays and strengths, then a decaying wash of noise whose energy and decay time are
 * the model's reverberant field and reverberation time. It is one band and one ear, so it conveys how long
 * and how strong the room's answer is, not its tone colour or direction. Flutter echo is not rendered.
 */
object Tone {
    private const val RATE = 48_000
    private const val BAND = 3 // 1 kHz
    private const val DRY_PEAK = 0.40f // the direct clap's peak, as a share of full scale, the same for every room
    private const val CLAPS = 4
    private const val GAP = RATE / 5 // samples between claps

    /** A dry clap: 25 ms of smoothed noise with a sharp attack and a fast decay. The same samples every time. */
    private val dry: FloatArray = Random(11).let { r ->
        var smooth = 0f
        FloatArray(RATE / 40) { i ->
            smooth = 0.45f * smooth + 0.55f * (r.nextFloat() * 2f - 1f)
            smooth * exp(-i / (RATE * 0.004f))
        }
    }.let { d -> val peak = d.maxOf { kotlin.math.abs(it) }; FloatArray(d.size) { d[it] / peak } }

    /** The claps as heard at [listener] from [source] in [room]. Pure arithmetic: call it off the main thread. */
    fun render(room: Room, source: Point, listener: Point): ShortArray {
        val one = response(room, source, listener)
        val out = FloatArray(one.size + GAP * (CLAPS - 1))
        for (k in 0 until CLAPS) for (i in one.indices) out[k * GAP + i] += one[i]
        return ShortArray(out.size) { (out[it] * DRY_PEAK * 32767f).toInt().coerceIn(-32767, 32767).toShort() }
    }

    /** One after the other with a short silence between, so the two can be compared by ear. */
    fun sequence(first: ShortArray, second: ShortArray): ShortArray {
        val pause = RATE * 6 / 10
        return ShortArray(first.size + pause + second.size) { i ->
            if (i < first.size) first[i] else if (i < first.size + pause) 0 else second[i - first.size - pause]
        }
    }

    /** What the room returns for one clap, with the direct sound's peak at 1. */
    private fun response(room: Room, source: Point, listener: Point): FloatArray {
        val paths = Acoustics.arrivals(room, source, listener)
        val direct = paths.first()
        val rt = Acoustics.eyring(room, BAND)
        val out = FloatArray((RATE * (rt * 1.3f + 0.2f)).toInt().coerceIn(RATE / 2, RATE * 4))

        // Direct sound and single bounces: the dry clap, once per path, later and quieter.
        for (p in paths) {
            val at = ((p.delaySeconds - direct.delaySeconds) * RATE).toInt()
            val gain = sqrt(p.energy[BAND] / direct.energy[BAND])
            for (i in dry.indices) if (at + i < out.size) out[at + i] += gain * dry[i]
        }

        // Everything that has bounced twice or more: noise with the reverberant field's energy, fading at the room's rate.
        val mean = room.meanAbsorption(BAND).coerceIn(1e-4f, 0.999f)
        val field = 4f * (1f - mean) * (1f - mean) / (room.surface * mean)
        val starts = ((2f * 4f * room.volume / room.surface - direct.distance) / 343f).coerceAtLeast(0f)
        val from = (starts * RATE).toInt()
        val noise = Random(23)
        val tail = FloatArray(out.size)
        var smooth = 0f
        var energy = 0f
        for (i in from until out.size) {
            smooth = 0.45f * smooth + 0.55f * (noise.nextFloat() * 2f - 1f)
            val v = smooth * exp(-6.908f * (i - from) / (rt * RATE))
            tail[i] = v
            energy += v * v
        }
        val wanted = dry.sumOf { (it * it).toDouble() }.toFloat() * field / direct.energy[BAND]
        val scale = if (energy > 0f) sqrt(wanted / energy) else 0f
        for (i in from until out.size) out[i] += tail[i] * scale
        return out
    }

    /** Plays samples once. Failure to play is logged, never thrown. */
    fun play(pcm: ShortArray) {
        runCatching {
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(
                    AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
            track.write(pcm, 0, pcm.size)
            track.setNotificationMarkerPosition(pcm.size - 1)
            track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(t: AudioTrack) { t.release() }
                override fun onPeriodicNotification(t: AudioTrack) {}
            })
            track.play()
            Log.i("RoomTone", "tone: played ${pcm.size} samples at $RATE Hz")
        }.onFailure { Log.w("RoomTone", "tone: could not play", it) }
    }
}
