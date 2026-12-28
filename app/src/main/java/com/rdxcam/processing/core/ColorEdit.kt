package com.rdxcam.processing.core

import kotlin.math.abs

/**
 * Lightroom style Color Mix (8 colours x hue, saturation, luminance) and Color Grading
 * (shadows, midtones, highlights, global x hue, saturation, luminance).
 */
class ColorRecipe(val values: IntArray = IntArray(SIZE)) {
    val isNeutral: Boolean
        get() = (0 until COLORS * 3).all { values[it] == 0 } &&
            (0 until ZONES).all { values[grade(it, 1)] == 0 && values[grade(it, 2)] == 0 }

    fun copy() = ColorRecipe(values.copyOf())
    fun encode() = values.joinToString(",")

    companion object {
        const val COLORS = 8
        const val ZONES = 4
        const val SIZE = COLORS * 3 + ZONES * 3

        /** what: 0 hue, 1 saturation, 2 luminance */
        fun mix(color: Int, what: Int) = color * 3 + what
        fun grade(zone: Int, what: Int) = COLORS * 3 + zone * 3 + what

        fun decode(text: String): ColorRecipe {
            val v = text.split(",").mapNotNull { it.toIntOrNull() }
            return if (v.size == SIZE) ColorRecipe(v.toIntArray()) else ColorRecipe()
        }
    }
}

object ColorEdit {
    /** Red, orange, yellow, green, aqua, blue, purple, magenta. */
    val CENTERS = floatArrayOf(0f, 30f, 60f, 120f, 180f, 225f, 270f, 315f)

    fun apply(img: PixelRows, recipe: ColorRecipe) {
        if (recipe.isNeutral) return
        val row = IntArray(img.width)
        for (y in 0 until img.height) {
            img.read(y, 1, row)
            transform(row, recipe)
            img.write(y, 1, row, 0)
        }
    }

    fun transform(px: IntArray, recipe: ColorRecipe) {
        val v = recipe.values
        // Tint direction of each grading zone: its hue colour minus that colour's brightness.
        val tint = Array(ColorRecipe.ZONES) { z ->
            val c = rgb(((v[ColorRecipe.grade(z, 0)] % 360) + 360f) % 360, 1f, 0.5f)
            val l = luma(c)
            floatArrayOf(
                (((c shr 16) and 255) - l).toFloat(), (((c shr 8) and 255) - l).toFloat(),
                ((c and 255) - l).toFloat()
            )
        }
        val weight = FloatArray(ColorRecipe.ZONES)
        for (i in px.indices) {
            var c = px[i]
            val r = ((c shr 16) and 255) / 255f
            val g = ((c shr 8) and 255) / 255f
            val b = (c and 255) / 255f
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            val d = max - min
            // Greys have no hue, so Color Mix leaves them alone.
            if (d > 0.004f) {
                var h = 60f * when (max) {
                    r -> (g - b) / d
                    g -> (b - r) / d + 2f
                    else -> (r - g) / d + 4f
                }
                if (h < 0) h += 360f
                var l = (max + min) / 2f
                var s = d / (1f - abs(2f * l - 1f)).coerceAtLeast(0.001f)
                // Blend between the two neighbouring colour bands.
                var a = 7
                while (a > 0 && CENTERS[a] > h) a--
                val n = (a + 1) % 8
                val end = if (n == 0) 360f else CENTERS[n]
                val t = (h - CENTERS[a]) / (end - CENTERS[a])
                fun band(what: Int) =
                    (v[ColorRecipe.mix(a, what)] * (1 - t) + v[ColorRecipe.mix(n, what)] * t) / 100f
                val dh = band(0)
                val ds = band(1)
                val dl = band(2)
                if (dh != 0f || ds != 0f || dl != 0f) {
                    h = (h + dh * 30f + 360f) % 360f
                    s = (s * (1f + ds)).coerceIn(0f, 1f)
                    // Weak colours are barely affected, which avoids blotches in near greys.
                    val power = (d * 4f).coerceAtMost(1f)
                    l = if (dl < 0) l * (1f + dl * power) else l + (1f - l) * dl * 0.6f * power
                    c = rgb(h, s, l.coerceIn(0f, 1f))
                }
            }
            val y = luma(c) / 255f
            weight[0] = (1 - y) * (1 - y)
            weight[2] = y * y
            weight[1] = 2f * (1f - weight[0] - weight[2]).coerceAtLeast(0f)
            weight[3] = 1f
            var nr = ((c shr 16) and 255).toFloat()
            var ng = ((c shr 8) and 255).toFloat()
            var nb = (c and 255).toFloat()
            for (z in 0 until ColorRecipe.ZONES) {
                val amount = v[ColorRecipe.grade(z, 1)] / 100f * 0.35f * weight[z]
                val lift = v[ColorRecipe.grade(z, 2)] / 100f * 60f * weight[z]
                nr += tint[z][0] * amount + lift
                ng += tint[z][1] * amount + lift
                nb += tint[z][2] * amount + lift
            }
            fun byte(x: Float) = (x + 0.5f).toInt().coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (byte(nr) shl 16) or (byte(ng) shl 8) or byte(nb)
        }
    }

    /** The recipe as an [n] x [n] x [n] lookup table, indexed red, green, blue (used for live video). */
    fun cube(recipe: ColorRecipe, n: Int = 33): Array<Array<IntArray>> {
        fun level(i: Int) = i * 255 / (n - 1)
        val px = IntArray(n * n * n) {
            (0xFF shl 24) or (level(it / (n * n)) shl 16) or (level(it / n % n) shl 8) or level(it % n)
        }
        if (!recipe.isNeutral) transform(px, recipe)
        return Array(n) { r -> Array(n) { g -> px.copyOfRange(r * n * n + g * n, r * n * n + g * n + n) } }
    }

    /** HSL to ARGB. */
    fun rgb(h: Float, s: Float, l: Float): Int {
        val a = s * minOf(l, 1 - l)
        fun channel(n: Int): Int {
            val k = (n + h / 30f) % 12f
            val value = l - a * maxOf(-1f, minOf(k - 3f, 9f - k, 1f))
            return (value * 255f + 0.5f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (channel(0) shl 16) or (channel(8) shl 8) or channel(4)
    }
}
