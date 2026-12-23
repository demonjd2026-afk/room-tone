package dev.roomtone.core

/** Octave bands the model works in, by centre frequency in hertz. */
object Bands {
    val CENTRES = intArrayOf(125, 250, 500, 1000, 2000, 4000)
    const val COUNT = 6
    /** The bands that carry most of speech intelligibility; scores average over these. */
    val SPEECH = intArrayOf(2, 3, 4)
}

/**
 * How much of the sound that reaches a surface it absorbs, per octave band (0 = mirror, 1 = open window).
 * Values are typical textbook figures for each kind of surface, not measurements of any particular room.
 */
enum class Material(val label: String, private vararg val alpha: Float) {
    PLASTER("Painted plaster", 0.01f, 0.01f, 0.02f, 0.02f, 0.02f, 0.03f),
    BRICK("Bare brick or concrete", 0.03f, 0.03f, 0.03f, 0.04f, 0.05f, 0.07f),
    WOOD_PANEL("Wood panelling", 0.28f, 0.22f, 0.17f, 0.09f, 0.10f, 0.11f),
    TILE("Tile or stone floor", 0.01f, 0.01f, 0.01f, 0.02f, 0.02f, 0.02f),
    GYPSUM("Gypsum board", 0.29f, 0.10f, 0.05f, 0.04f, 0.07f, 0.09f),
    WOOD_FLOOR("Wood floor", 0.15f, 0.11f, 0.10f, 0.07f, 0.06f, 0.07f),
    GLASS("Window glass", 0.35f, 0.25f, 0.18f, 0.12f, 0.07f, 0.04f),
    DOOR("Wooden door", 0.14f, 0.10f, 0.06f, 0.08f, 0.10f, 0.10f),
    RUG("Thick rug", 0.02f, 0.06f, 0.14f, 0.37f, 0.60f, 0.65f),
    CURTAIN("Heavy curtain", 0.07f, 0.31f, 0.49f, 0.75f, 0.70f, 0.60f),
    THIN_CURTAIN("Thin curtain", 0.03f, 0.04f, 0.11f, 0.17f, 0.24f, 0.35f),
    BEDDING("Bed and bedding", 0.20f, 0.40f, 0.60f, 0.70f, 0.70f, 0.70f),
    WOOD_FURNITURE("Wooden furniture", 0.15f, 0.11f, 0.10f, 0.07f, 0.06f, 0.07f),
    UPHOLSTERY("Upholstered seat", 0.30f, 0.40f, 0.50f, 0.60f, 0.60f, 0.60f),
    OPENING("Opening to another space", 0.50f, 0.50f, 0.50f, 0.50f, 0.50f, 0.50f),
    OPEN_SKY("Open to the sky", 0.99f, 0.99f, 0.99f, 0.99f, 0.99f, 0.99f),
    PANEL("Acoustic panel, 50 mm", 0.20f, 0.75f, 0.99f, 0.99f, 0.99f, 0.95f);

    init { require(alpha.size == Bands.COUNT && alpha.all { it in 0f..0.99f }) }

    fun absorption(band: Int): Float = alpha[band]
}
