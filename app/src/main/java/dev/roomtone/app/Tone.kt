package dev.roomtone.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** A short generated clap: a decaying burst, played once. Failure to play is logged, never thrown. */
object Tone {
    private const val RATE = 48_000

    fun clap() {
        runCatching {
            val n = RATE * 6 / 10
            val pcm = ShortArray(n) { i ->
                val t = i / RATE.toFloat()
                val body = sin(2 * PI * 1800.0 * t) + 0.6 * sin(2 * PI * 2650.0 * t) + 0.4 * sin(2 * PI * 950.0 * t)
                (body * exp(-t * 28.0) * 9000).toInt().coerceIn(-32767, 32767).toShort()
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(
                    AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(n * 2)
                .build()
            track.write(pcm, 0, n)
            track.play()
            Log.i("RoomTone", "tone: played $n samples at $RATE Hz")
        }.onFailure { Log.w("RoomTone", "tone: could not play", it) }
    }
}
