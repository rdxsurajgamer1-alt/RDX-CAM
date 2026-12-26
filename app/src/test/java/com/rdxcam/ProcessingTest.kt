package com.rdxcam

import com.rdxcam.processing.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class ArrayImage(override val width: Int, override val height: Int, val px: IntArray) : PixelRows {
    override fun read(y: Int, rows: Int, out: IntArray) {
        px.copyInto(out, 0, y * width, (y + rows) * width)
    }
    override fun write(y: Int, rows: Int, data: IntArray, offset: Int) {
        data.copyInto(px, y * width, offset, offset + rows * width)
    }
}

private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

class ProcessingTest {
    @Test fun flatImageIsUnchanged() {
        val img = ArrayImage(40, 300, IntArray(40 * 300) { gray(128) })
        Enhancer.enhance(img, EnhanceParams(8, 0.6f, 1f))
        assertTrue(img.px.all { it == gray(128) })
    }

    @Test fun noiseIsReduced() {
        val rnd = Random(1)
        val img = ArrayImage(64, 300, IntArray(64 * 300) { gray(128 + rnd.nextInt(-5, 6)) })
        fun error() = img.px.sumOf { abs(luma(it) - 128) }
        val before = error()
        Enhancer.enhance(img, EnhanceParams(12, 0.3f, 0f))
        assertTrue(error() < before * 0.7)
    }

    @Test fun stripsLeaveNoSeams() {
        // A vertical gradient pattern that repeats across strip borders must give identical rows.
        val img = ArrayImage(32, 400, IntArray(32 * 400) { gray(if ((it / 32) % 2 == 0) 90 else 150) })
        Enhancer.enhance(img, EnhanceParams(8, 0.6f, 0f))
        for (y in 2 until 396 step 2) assertEquals(img.px[2 * 32], img.px[y * 32])
    }

    @Test fun darkPhotoIsLiftedButEndsStay() {
        val lut = ToneCurve.from(IntArray(256).also { it[40] = 1000 })
        assertTrue(lut[40] > 40)
        assertEquals(0, lut[0])
        assertEquals(255, lut[255])
    }

    @Test fun subjectStaysSharpAndBackgroundBlurs() {
        val w = 120
        val h = 120
        // Checkerboard everywhere; the middle square is the "person".
        val src = IntArray(w * h) { gray(if ((it % w / 4 + it / w / 4) % 2 == 0) 60 else 200) }
        val alpha = Plane(w, h, FloatArray(w * h) {
            if (it % w in 40..79 && it / w in 40..79) 1f else 0f
        })
        val img = ArrayImage(w, h, src.copyOf())
        PortraitBlur.composite(img, PortraitBlur.blurBackground(src, alpha, 6), alpha)
        assertEquals(src[60 * w + 60], img.px[60 * w + 60])
        assertTrue(abs(luma(img.px[10 * w + 10]) - 130) < 25)
    }

    @Test fun smoothingRemovesSpotsOnSkinOnly() {
        val w = 160
        val h = 160
        val src = IntArray(w * h) { gray(if (it % w % 40 in 18..20 && it / w % 40 in 18..20) 140 else 170) }
        val img = ArrayImage(w, h, src.copyOf())
        Retouch.apply(img, src, w, h, SkinMap { u, _ -> if (u < 0.5f) 1f else 0f }, 1f, 0f)
        assertTrue(luma(img.px[60 * w + 20]) > 155)
        assertEquals(src[60 * w + 140], img.px[60 * w + 140])
    }

    @Test fun tilesJoinWithoutSeams() {
        val w = 250
        val h = 130
        val src = IntArray(w * h) { gray((it % w + it / w) % 256) }
        // Stand-in network: plain 4x nearest neighbour.
        val out = NeuralRestore.upscale(src, w, h, { tile ->
            FloatArray(3 * 512 * 512) {
                val c = it / (512 * 512)
                val p = it % (512 * 512)
                tile[c * 128 * 128 + (p / 512 / 4) * 128 + (p % 512) / 4]
            }
        })
        var wrong = 0
        for (y in 0 until h * 4) for (x in 0 until w * 4) {
            if (out[y * w * 4 + x] != src[(y / 4) * w + x / 4]) wrong++
        }
        assertEquals(0, wrong)
    }

    @Test fun colourGradeIsMild() {
        assertEquals(gray(0), ColorGrade.pixel(gray(0), 1f))
        assertEquals(gray(255), ColorGrade.pixel(gray(255), 1f))
        for (v in 0..255) assertTrue(abs(luma(ColorGrade.pixel(gray(v), 1f)) - v) <= 10)
    }

    @Test fun colorMixChangesOnlyTheChosenColour() {
        val green = ColorEdit.rgb(120f, 0.8f, 0.5f)
        val red = ColorEdit.rgb(0f, 0.8f, 0.5f)
        val recipe = ColorRecipe()
        recipe.values[ColorRecipe.mix(3, 2)] = -100
        val px = intArrayOf(green, red, gray(128))
        ColorEdit.transform(px, recipe)
        assertTrue(luma(px[0]) < 10)
        assertEquals(red, px[1])
        assertEquals(gray(128), px[2])
    }

    @Test fun shadowGradeTintsDarkAreasAndRecipeRoundTrips() {
        val recipe = ColorRecipe()
        recipe.values[ColorRecipe.grade(0, 0)] = 220
        recipe.values[ColorRecipe.grade(0, 1)] = 80
        val px = intArrayOf(gray(40), gray(255))
        ColorEdit.transform(px, recipe)
        assertTrue((px[0] and 255) > ((px[0] shr 16) and 255))
        assertEquals(gray(255), px[1])
        assertEquals(recipe.encode(), ColorRecipe.decode(recipe.encode()).encode())
    }
}
