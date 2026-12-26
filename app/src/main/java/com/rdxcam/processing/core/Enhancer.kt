package com.rdxcam.processing.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

/** Pure Kotlin (no Android imports) so it can be unit tested on a computer. Pixels are ARGB ints. */

/** Row access to an image, so large photos can be processed a strip at a time. */
interface PixelRows {
    val width: Int
    val height: Int
    fun read(y: Int, rows: Int, out: IntArray)
    fun write(y: Int, rows: Int, data: IntArray, offset: Int)
}

/** Probability (0..1) that a normalised image position is skin. */
fun interface SkinMap {
    fun at(u: Float, v: Float): Float
}

data class EnhanceParams(
    val denoise: Int,        // luma difference treated as noise (0 disables)
    val sharpen: Float,      // unsharp mask amount
    val exposure: Float         // 0..1 how much of the automatic lift to apply
)

fun luma(c: Int): Int =
    (77 * ((c shr 16) and 255) + 150 * ((c shr 8) and 255) + 29 * (c and 255)) shr 8

object ToneCurve {
    val IDENTITY = IntArray(256) { it }

    /**
     * Gentle curve from a luma histogram: lifts dark photos, leaves well exposed ones almost
     * untouched and never moves black or white.
     */
    fun from(histogram: IntArray): IntArray {
        val total = histogram.sum()
        if (total == 0) return IDENTITY.copyOf()
        var seen = 0
        var median = 0
        while (median < 255 && seen + histogram[median] < total / 2) seen += histogram[median++]
        val m = (median.coerceIn(8, 247)) / 255.0
        val wanted = if (m < 0.40) ln(0.40) / ln(m) else 1.0
        val gamma = (1.0 + (wanted - 1.0) * 0.5).coerceIn(0.72, 1.0)
        val lut = IntArray(256) { (255.0 * (it / 255.0).pow(gamma) + 0.5).toInt().coerceIn(0, 255) }
        // Limit shadow gain so that noise is not blown up.
        for (i in 1..255) lut[i] = minOf(lut[i], i * 2)
        return lut
    }
}

object Enhancer {
    private const val HALO = 4
    private const val STRIP = 128

    fun histogram(img: PixelRows, step: Int = 8): IntArray {
        val h = IntArray(256)
        val row = IntArray(img.width)
        for (y in 0 until img.height step step) {
            img.read(y, 1, row)
            for (x in 0 until img.width step step) h[luma(row[x])]++
        }
        return h
    }

    /** Enhances [img] in place. Extra memory is a few strips, not a second photo. */
    fun enhance(
        img: PixelRows,
        params: EnhanceParams,
        skin: SkinMap? = null,
        onProgress: (Float) -> Unit = {}
    ) {
        val w = img.width
        val h = img.height
        val auto = if (params.exposure > 0f) ToneCurve.from(histogram(img)) else ToneCurve.IDENTITY
        val lut = IntArray(256) { (it + (auto[it] - it) * params.exposure + 0.5f).toInt() }
        val cap = STRIP + HALO * 2
        val src = IntArray(w * cap)
        val out = IntArray(w * STRIP)
        val ys = IntArray(w * cap)
        val clean = IntArray(w * cap)
        // Original rows above the current strip, saved before they are overwritten.
        val above = IntArray(w * HALO)
        var aboveRows = 0
        var y0 = 0
        while (y0 < h) {
            val rows = minOf(STRIP, h - y0)
            val below = minOf(HALO, h - y0 - rows)
            val top = aboveRows
            val total = top + rows + below
            val fresh = IntArray(w * (rows + below))
            img.read(y0, rows + below, fresh)
            above.copyInto(src, 0, 0, w * top)
            fresh.copyInto(src, w * top)
            for (i in 0 until w * total) ys[i] = luma(src[i])
            denoise(ys, clean, w, total, params.denoise)
            if (params.denoise >= 10) {
                clean.copyInto(ys, 0, 0, w * total)
                denoise(ys, clean, w, total, params.denoise * 3 / 4)
            }
            aboveRows = minOf(HALO, rows)
            src.copyInto(above, 0, w * (top + rows - aboveRows), w * (top + rows))
            for (y in 0 until rows) {
                val sy = y + top
                for (x in 0 until w) {
                    val i = sy * w + x
                    val s = skin?.at((x + 0.5f) / w, (y0 + y + 0.5f) / h) ?: 0f
                    out[y * w + x] = pixel(src, clean, w, total, x, sy, i, lut, params, s)
                }
            }
            img.write(y0, rows, out, 0)
            y0 += rows
            onProgress(y0.toFloat() / h)
        }
    }

    /** 3x3 sigma filter: averages only neighbours close to the centre, so edges survive. */
    private fun denoise(src: IntArray, dst: IntArray, w: Int, h: Int, threshold: Int) {
        for (y in 0 until h) for (x in 0 until w) {
            val c = src[y * w + x]
            if (threshold <= 0) {
                dst[y * w + x] = c
                continue
            }
            var sum = 0
            var n = 0
            for (dy in -1..1) {
                val row = (y + dy).coerceIn(0, h - 1) * w
                for (dx in -1..1) {
                    val v = src[row + (x + dx).coerceIn(0, w - 1)]
                    if (abs(v - c) <= threshold) {
                        sum += v
                        n++
                    }
                }
            }
            dst[y * w + x] = (sum + n / 2) / n
        }
    }

    private fun pixel(
        src: IntArray, clean: IntArray, w: Int, h: Int, x: Int, y: Int, i: Int,
        lut: IntArray, p: EnhanceParams, skin: Float
    ): Int {
        val c = src[i]
        val centre = clean[i]
        var blur = 0
        var lo = 255
        var hi = 0
        for (dy in -1..1) {
            val row = (y + dy).coerceIn(0, h - 1) * w
            for (dx in -1..1) {
                val v = clean[row + (x + dx).coerceIn(0, w - 1)]
                blur += v * (2 - abs(dx)) * (2 - abs(dy))
                if (v < lo) lo = v
                if (v > hi) hi = v
            }
        }
        val detail = centre - blur / 16f
        // Skin gets less sharpening, which keeps pores natural without smoothing them away.
        val amount = if (abs(detail) < 2f) 0f else p.sharpen * (1f - 0.6f * skin)
        val sharp = (centre + amount * detail).toInt().coerceIn(maxOf(0, lo - 4), minOf(255, hi + 4))
        val delta = lut[sharp] - luma(c)

        // Chroma noise: average colour difference over neighbours of similar brightness.
        var r = 0
        var b = 0
        var n = 0
        val yc = luma(c)
        if (p.denoise > 0) {
            for (dy in -2..2 step 2) {
                val row = (y + dy).coerceIn(0, h - 1) * w
                for (dx in -2..2 step 2) {
                    val q = src[row + (x + dx).coerceIn(0, w - 1)]
                    val yq = luma(q)
                    if (abs(yq - yc) < 24) {
                        r += ((q shr 16) and 255) - yq
                        b += (q and 255) - yq
                        n++
                    }
                }
            }
        }
        val cr = if (n > 0) r / n else ((c shr 16) and 255) - yc
        val cb = if (n > 0) b / n else (c and 255) - yc
        val ny = yc + delta
        val nr = (ny + cr).coerceIn(0, 255)
        val nb = (ny + cb).coerceIn(0, 255)
        val ng = ((ny * 256 - 77 * (ny + cr) - 29 * (ny + cb)) / 150).coerceIn(0, 255)
        return (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
    }
}
