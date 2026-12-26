package com.rdxcam.processing.core

/** A light finishing grade: a little contrast, vibrance and warmth. Black and white stay put. */
object ColorGrade {
    private val curve = IntArray(256) {
        val x = it / 255f
        val s = x * x * (3 - 2 * x)
        ((x + (s - x) * 0.12f) * 255f + 0.5f).toInt()
    }

    fun apply(img: PixelRows, strength: Float) {
        val row = IntArray(img.width)
        for (y in 0 until img.height) {
            img.read(y, 1, row)
            for (x in row.indices) row[x] = pixel(row[x], strength)
            img.write(y, 1, row, 0)
        }
    }

    fun pixel(c: Int, strength: Float): Int {
        val r = (c shr 16) and 255
        val g = (c shr 8) and 255
        val b = c and 255
        val l = luma(c)
        val lifted = l + (curve[l] - l) * strength
        // Dull colours get more boost than already vivid ones, which protects skin tones.
        val sat = (maxOf(r, g, b) - minOf(r, g, b)) / 255f
        val boost = 1f + 0.18f * strength * (1f - sat)
        // Warmth fades out towards black and white.
        val warm = 3f * strength * (l * (255 - l)) / 16256f
        fun out(v: Int, shift: Float) = (lifted + (v - l) * boost + shift + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (out(r, warm) shl 16) or (out(g, 0f) shl 8) or out(b, -warm)
    }
}
