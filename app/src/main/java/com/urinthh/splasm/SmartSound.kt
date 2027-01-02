package com.urinthh.splasm

/* The numbers behind SMART volume. Plain Kotlin, so they can be tested. */

/** The loudest sounds come out this many dB under full volume, so they never clip. */
private const val HEADROOM = 3f
private const val RATIO = 4f

/** One band of the compressor: sounds up to [top] Hz, raised by [gain] dB and held back above [threshold]. */
data class Band(val top: Float, val ratio: Float, val threshold: Float, val gain: Float) {
    /** How loud a sound of [input] dB comes out. */
    fun out(input: Float): Float =
        (if (input <= threshold) input else threshold + (input - threshold) / ratio) + gain
}

/**
 * Quiet sounds get the whole lift and loud ones much less. Lows (blasts, engines) get half,
 * so they don't bury footsteps and voices.
 */
fun smartBands(level: Int): List<Band> {
    fun band(top: Float, gain: Float) = Band(top, RATIO, -(gain + HEADROOM) * RATIO / (RATIO - 1), gain)
    return listOf(band(250f, level * 0.5f), band(5000f, level.toFloat()), band(20000f, level.toFloat()))
}

/** The tone of SMART volume, as "up to this many Hz" and "by this many dB". Footsteps are in the middle. */
val SMART_TONE = listOf(150f to -6f, 900f to 0f, 6000f to 5f, 20000f to 2f)

/** The same for voice chat: less rumble, and the part of the sound that makes words clear. */
val VOICE_TONE = listOf(150f to -9f, 300f to -3f, 3400f to 6f, 20000f to 0f)
