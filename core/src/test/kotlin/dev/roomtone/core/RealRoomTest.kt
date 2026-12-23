package dev.roomtone.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * One real room, and what it taught. A furnished bedroom of about 3.6 m by 3.3 m, 2.9 m high (sizes estimated from a
 * video, so good to about a third of a metre): tiled floor, painted plaster walls and ceiling, a wardrobe along one wall,
 * a bed, a desk, thin curtains, an open doorway. Three claps were recorded in it through the app on 23 December 2026;
 * all three overloaded the microphone, so each reading is approximate, but they agree with one another.
 */
object RealRoom {
    val room = Room(
        length = 3.6f, height = 2.9f, width = 3.3f,
        base = mapOf(Face.FLOOR to Material.TILE, Face.CEILING to Material.PLASTER, Face.WALL_X0 to Material.PLASTER,
            Face.WALL_X1 to Material.PLASTER, Face.WALL_Z0 to Material.PLASTER, Face.WALL_Z1 to Material.PLASTER),
        patches = listOf(
            Patch(Face.WALL_X0, 0f, 0f, 2.7f, 2.9f, Material.WOOD_FURNITURE),
            Patch(Face.WALL_Z0, 0.3f, 0f, 0.9f, 2.1f, Material.OPENING),
            Patch(Face.WALL_X1, 0.3f, 0.9f, 1.5f, 1.6f, Material.THIN_CURTAIN),
            Patch(Face.WALL_X1, 2.1f, 0f, 1.0f, 2.1f, Material.THIN_CURTAIN),
            Patch(Face.WALL_Z1, 1.0f, 0.9f, 1.5f, 1.6f, Material.THIN_CURTAIN),
            Patch(Face.FLOOR, 0.2f, 1.9f, 1.9f, 1.2f, Material.BEDDING),
        ),
        // Bed frame, clothes and bags, desk, office chair, and the person clapping.
        furnishings = listOf(
            Furnishing(2.8f, Material.WOOD_FURNITURE), Furnishing(1.5f, Material.UPHOLSTERY),
            Furnishing(2.0f, Material.WOOD_FURNITURE), Furnishing(1.0f, Material.UPHOLSTERY), Furnishing(1.0f, Material.UPHOLSTERY),
        ),
    )

    /** Echo time per band (250 Hz to 4 kHz) from each of the three claps, in seconds. */
    val claps = listOf(
        floatArrayOf(0.40f, 0.26f, 0.26f, 0.28f, 0.28f),
        floatArrayOf(0.44f, 0.31f, 0.31f, 0.30f, 0.29f),
        floatArrayOf(0.34f, 0.34f, 0.30f, 0.34f, 0.32f),
    )

    val measured: Measured get() {
        val rt = FloatArray(5) { b -> claps.map { it[b] }.average().toFloat() }
        return Measured(rt, FloatArray(5) { 40f }, (rt[1] + rt[2] + rt[3]) / 3f, 0, clipped = true)
    }
}

class RealRoomTest {
    /**
     * The honest finding: from shape and textbook surfaces alone, the model says this room rings more than twice as
     * long as it does. The test keeps that on record, so the claim made for the uncalibrated figures stays modest.
     */
    @Test fun shapeAloneOverestimatesALivedInRoom() {
        val ratio = Calibration.ratio(RealRoom.room, RealRoom.measured)
        println("REAL uncalibrated %.2f s, measured %.2f s, ratio %.2f".format(
            Bands.SPEECH.map { Acoustics.arau(RealRoom.room, it) }.average(), RealRoom.measured.speechRt, ratio))
        assertTrue(ratio in 1.8f..2.8f, "ratio was $ratio")
    }

    @Test fun theClapsAgreeWithOneAnother() {
        val speech = RealRoom.claps.map { (it[1] + it[2] + it[3]) / 3f }
        assertTrue(speech.max() - speech.min() < 0.08f, "claps gave $speech")
    }

    @Test fun calibrationBringsEveryBandToTheMeasurement() {
        val fixed = Calibration.fit(RealRoom.room, RealRoom.measured)
        for (b in 1 until Bands.COUNT) {
            val want = RealRoom.measured.rt[b - 1]
            assertTrue(abs(Acoustics.arau(fixed, b) - want) < 0.005f, "${Bands.CENTRES[b]} Hz: ${Acoustics.arau(fixed, b)} against $want")
        }
        println("REAL unseen sabins per band: " + fixed.unseen.joinToString { "%.1f".format(it) })
        assertTrue(fixed.unseen.all { it > 0f }, "a lived-in room hides absorption, it does not hide reflections")
    }

    /** Calibration must also work the other way, for a room that rings longer than its shape suggests. */
    @Test fun calibrationRecoversAbsorptionThatWasHidden() {
        val hidden = listOf(1.5f, 3f, 5f, 6f, 6f, 7f)
        val truth = EmulatorBedroomRoom.copy(unseen = hidden)
        val rt = FloatArray(5) { Acoustics.arau(truth, it + 1) }
        val heard = Measured(rt, FloatArray(5) { 45f }, (rt[1] + rt[2] + rt[3]) / 3f, 0)
        val fixed = Calibration.fit(EmulatorBedroomRoom, heard)
        for (b in 1 until Bands.COUNT) assertTrue(abs(fixed.unseen[b] - hidden[b]) < 0.05f, "band $b: ${fixed.unseen[b]} against ${hidden[b]}")
        val livelier = Calibration.fit(truth, Measured(FloatArray(5) { Acoustics.arau(EmulatorBedroomRoom, it + 1) }, FloatArray(5) { 45f },
            Bands.SPEECH.map { Acoustics.arau(EmulatorBedroomRoom, it) }.average().toFloat(), 0))
        for (b in 1 until Bands.COUNT) assertTrue(abs(livelier.unseen[b]) < 0.05f, "band $b kept ${livelier.unseen[b]}")
    }

    /** A plain room standing in for the emulator's bedroom. */
    private val EmulatorBedroomRoom = Room(7f, 3.3f, 5.5f, Face.entries.associateWith { if (it == Face.FLOOR) Material.WOOD_FLOOR else Material.PLASTER },
        furnishings = listOf(Furnishing(6f, Material.BEDDING)))
}
