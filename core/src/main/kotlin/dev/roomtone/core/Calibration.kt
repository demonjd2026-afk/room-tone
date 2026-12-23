package dev.roomtone.core

/**
 * Makes the model agree with a measurement. The headset gives the room's shape, and the textbook gives each surface's
 * absorption, but a lived-in room soaks up far more than its bare surfaces: clothes, bedding, gaps, clutter. One clap
 * says how long the echo really lasts in each band; the difference is put down to absorption nobody can see, and every
 * later figure (clarity, the panels' effect) is worked out from the corrected room.
 */
object Calibration {
    /** The room with [Room.unseen] set so that its echo time in every band is the measured one. */
    fun fit(room: Room, measured: Measured): Room {
        val bare = room.copy(unseen = emptyList())
        val modelSpeech = Bands.SPEECH.map { Acoustics.arau(bare, it) }.average().toFloat()
        val unseen = List(Bands.COUNT) { band ->
            // The clap is measured from 250 Hz up; the 125 Hz band, and any band the clap was too quiet in, moves by
            // the same proportion as the speech bands did.
            val heard = measured.rt.getOrNull(band - 1)?.takeUnless { it.isNaN() }
            val target = heard ?: (Acoustics.arau(bare, band) * measured.speechRt / modelSpeech)
            solve(bare, band, target)
        }
        return bare.copy(unseen = unseen)
    }

    /** How far the model's speech echo time was from the measured one before any correction, as a ratio (1 = agreed). */
    fun ratio(room: Room, measured: Measured): Float =
        Bands.SPEECH.map { Acoustics.arau(room.copy(unseen = emptyList()), it) }.average().toFloat() / measured.speechRt

    /** The extra absorption in one band that brings the echo time to [target]; the echo time only falls as it grows. */
    private fun solve(room: Room, band: Int, target: Float): Float {
        fun rt(extra: Float) = Acoustics.arau(room.copy(unseen = List(Bands.COUNT) { if (it == band) extra else 0f }), band)
        var low = -0.9f * room.absorptionArea(band)
        var high = 4f * room.surface
        if (rt(low) <= target) return low
        if (rt(high) >= target) return high
        repeat(40) {
            val mid = (low + high) / 2f
            if (rt(mid) > target) low = mid else high = mid
        }
        return (low + high) / 2f
    }
}
