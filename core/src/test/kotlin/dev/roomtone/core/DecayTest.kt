package dev.roomtone.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The clap measurement must recover an echo time that was put into a recording on purpose. */
class DecayTest {
    private val rate = 44100

    /** Three seconds of faint room noise with one burst that dies away by 60 dB in [rt] seconds. */
    private fun clap(rt: Float, floor: Float = 0.0004f, seed: Long = 3): FloatArray {
        val random = java.util.Random(seed)
        val x = FloatArray(rate * 3) { (random.nextGaussian() * floor).toFloat() }
        val start = (0.8f * rate).toInt()
        for (i in start until x.size) x[i] += (random.nextGaussian() * 0.25 * exp(-6.908 * (i - start) / rate / rt)).toFloat()
        return x
    }

    @Test fun recoversTheEchoTimePutIn() {
        for (rt in floatArrayOf(0.3f, 0.6f, 1.0f)) {
            val m = assertNotNull(Decay.measure(clap(rt), rate), "no reading for $rt s")
            assertTrue(abs(m.speechRt - rt) / rt < 0.08f, "speech bands gave ${m.speechRt} for $rt")
            for (b in m.rt.indices) if (!m.rt[b].isNaN()) assertTrue(abs(m.rt[b] - rt) / rt < 0.15f, "${Decay.CENTRES[b]} Hz gave ${m.rt[b]} for $rt")
            assertTrue(m.bands >= 4, "only ${m.bands} bands for $rt")
        }
    }

    @Test fun aNoisyRoomStillGivesAReadingFromTheShorterFit() {
        val m = assertNotNull(Decay.measure(clap(0.5f, floor = 0.004f), rate))
        assertTrue(abs(m.speechRt - 0.5f) < 0.08f, "gave ${m.speechRt}")
    }

    @Test fun silenceIsNotAClap() {
        val random = java.util.Random(5)
        assertNull(Decay.measure(FloatArray(rate * 3) { (random.nextGaussian() * 0.001).toFloat() }, rate))
    }

    @Test fun aClickWithNoRoomIsNotReadAsAnEcho() {
        val x = clap(0.5f).also { it.fill(0f) }
        val random = java.util.Random(9)
        for (i in x.indices) x[i] = (random.nextGaussian() * 0.0004).toFloat()
        x[rate] = 0.9f
        val m = Decay.measure(x, rate)
        assertTrue(m == null || m.speechRt < 0.08f, "a bare click read as ${m?.speechRt} s")
    }

    /** Seen on the emulator: the microphone opened with digital silence and a faint click, which read as a 0.09 s echo. */
    @Test fun aFaintClickAfterDigitalSilenceIsNotAClap() {
        val x = FloatArray(rate * 4)
        val random = java.util.Random(11)
        for (i in rate until x.size) x[i] = (random.nextGaussian() * 0.0002).toFloat()
        for (i in 0 until 400) x[rate + i] += (random.nextGaussian() * 0.006 * exp(-i / 80.0)).toFloat()
        assertNull(Decay.measure(x, rate))
    }

    @Test fun anOverloadedClapIsFlagged() {
        val x = clap(0.5f)
        for (i in x.indices) x[i] = (x[i] * 6f).coerceIn(-1f, 1f)
        val m = assertNotNull(Decay.measure(x, rate))
        assertTrue(m.clipped)
        assertTrue(abs(m.speechRt - 0.5f) < 0.08f, "gave ${m.speechRt}")
    }
}
