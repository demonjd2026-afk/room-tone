package dev.roomtone.tools

import dev.roomtone.core.*
import java.io.File

/**
 * Renders the app's claps on a desktop, without a headset, and measures them. The app's own code is called,
 * so what is measured is what plays. Run with: ./gradlew :app:compileDebugKotlin :core:audioCheck
 */
object AudioCheck {
    private fun wav(file: File, pcm: ShortArray) {
        val data = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
            .putInt(48000).putInt(48000 * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
        for (s in pcm) data.putShort(s)
        file.writeBytes(data.array())
    }

    @JvmStatic fun main(args: Array<String>) {
        val tone = Class.forName("dev.roomtone.app.Tone")
        val instance = tone.getField("INSTANCE").get(null)
        val render = tone.getMethod("render", Room::class.java, Point::class.java, Point::class.java, Float::class.java, Float::class.java, Boolean::class.java)
        val f = RoomFit.fit(EmulatorBedroom.planes)
        // The app's own starting positions: the wearer at the world origin facing -z, the speaker 3 m away, 32 degrees to the right.
        val ear = Point(0f - f.origin.x, 1.25f, 0f - f.origin.z)
        val source = Point(1.59f - f.origin.x, 1.2f, -2.54f - f.origin.z)
        val plan = Studio.design(f.room, Brief(source, ear, panels = 24, keepClear = f.keepClear, support = f.support)).best
        val rooms = listOf("now" to f.room, "with 24 panels" to f.room.with(f.room.patches + plan.patches))
        val out = File(args.getOrNull(0) ?: "build/audio").apply { mkdirs() }
        for ((name, room) in rooms) {
            val t0 = System.currentTimeMillis()
            val pcm = render.invoke(instance, room, source, ear, 1f, 0f, false) as ShortArray
            val echo = render.invoke(instance, room, source, ear, 1f, 0f, true) as ShortArray
            wav(File(out, "echo-${name.replace(' ', '-')}.wav"), echo)
            var top = 0
            for (s in echo) top = maxOf(top, Math.abs(s.toInt()))
            fun level(fromMs: Int, toMs: Int): Double {
                var e = 0.0; var n = 0
                for (i in fromMs * 48 until minOf(toMs * 48, echo.size / 2)) for (c in 0..1) { val v = echo[i * 2 + c] / 32768.0; e += v * v; n++ }
                return if (n == 0) -120.0 else 10 * Math.log10(e / n + 1e-12)
            }
            println("AUDIO %-15s the echo alone: peak %.0f%% of full scale; level at 100-200 ms %.1f dB, 300-400 ms %.1f dB, 500-600 ms %.1f dB".format(
                name, top / 327.67, level(100, 200), level(300, 400), level(500, 600)))
            val ms = System.currentTimeMillis() - t0
            wav(File(out, "claps-${name.replace(' ', '-')}.wav"), pcm)
            val frames = pcm.size / 2
            var peak = 0; var clipped = 0
            for (s in pcm) { val a = Math.abs(s.toInt()); if (a > peak) peak = a; if (a >= 32767) clipped++ }
            fun rms(fromMs: Int, toMs: Int, ear: Int): Double {
                var e = 0.0; var n = 0
                for (i in fromMs * 48 until minOf(toMs * 48, frames)) { val v = pcm[i * 2 + ear] / 32768.0; e += v * v; n++ }
                return if (n == 0) 0.0 else 10 * Math.log10(e / n + 1e-12)
            }
            // The gap between the first and second clap (100 to 195 ms), and well after the last clap.
            println("AUDIO %-15s %.2f s, peak %.0f%% of full scale, %d clipped samples, rendered in %d ms".format(name, frames / 48000.0, peak / 327.67, clipped, ms))
            println("AUDIO %-15s level between claps %.1f dB, 300 ms after the last clap %.1f dB, first 20 ms left %.1f dB right %.1f dB".format(
                name, (rms(100, 195, 0) + rms(100, 195, 1)) / 2, (rms(900, 1000, 0) + rms(900, 1000, 1)) / 2, rms(0, 20, 0), rms(0, 20, 1)))
        }
    }
}
