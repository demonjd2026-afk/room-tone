package dev.roomtone.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Short generated sounds that answer the hand: a press, a refusal, letting go of the speaker, a finished design. */
object Sfx {
    private const val RATE = 48_000

    enum class Kind { PRESS, REFUSE, DROP, DONE }

    /** A sine note with a soft start and a quick fade. */
    private fun note(hz: Double, seconds: Double, level: Double, fade: Double): FloatArray =
        FloatArray((RATE * seconds).toInt()) { i ->
            val t = i / RATE.toDouble()
            (sin(2 * PI * hz * t) * level * minOf(1.0, t / 0.004) * exp(-t * fade)).toFloat()
        }

    private fun then(a: FloatArray, b: FloatArray): FloatArray = FloatArray(a.size + b.size) { if (it < a.size) a[it] else b[it - a.size] }

    private val sounds: Map<Kind, ShortArray> by lazy {
        mapOf(
            Kind.PRESS to note(880.0, 0.05, 0.22, 70.0),
            Kind.REFUSE to then(note(392.0, 0.07, 0.25, 30.0), note(294.0, 0.12, 0.25, 22.0)),
            Kind.DROP to note(196.0, 0.14, 0.32, 28.0),
            Kind.DONE to then(note(659.0, 0.09, 0.22, 18.0), note(988.0, 0.22, 0.22, 12.0)),
        ).mapValues { (_, x) -> ShortArray(x.size) { (x[it] * 32767f).toInt().toShort() } }
    }

    fun play(kind: Kind) {
        // Not over the claps: they are what the user is listening to.
        if (Scan.playing) return
        runCatching {
            val pcm = sounds.getValue(kind)
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
            track.write(pcm, 0, pcm.size)
            track.setNotificationMarkerPosition(pcm.size - 1)
            track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(t: AudioTrack) { t.release() }
                override fun onPeriodicNotification(t: AudioTrack) {}
            })
            track.play()
        }.onFailure { Log.w("RoomTone", "sfx: could not play", it) }
    }
}
