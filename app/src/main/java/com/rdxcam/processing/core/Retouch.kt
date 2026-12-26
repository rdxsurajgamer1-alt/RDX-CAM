package com.rdxcam.processing.core

import kotlin.math.abs

/**
 * Skin cleanup and clarity. Corrections are computed on a reduced copy and added to the full
 * size photo, so pores and hair (the finest detail) stay as captured and faces are not reshaped.
 */
object Retouch {

    /**
     * @param small reduced copy of the photo, [w] x [h]
     * @param smooth 0..1 removes spots, pimples and uneven redness on skin
     * @param clarity 0..1 local contrast, mostly outside skin
     */
    fun apply(
        img: PixelRows, small: IntArray, w: Int, h: Int,
        skin: SkinMap?, smooth: Float, clarity: Float
    ) {
        val n = w * h
        val y = FloatArray(n) { luma(small[it]) / 255f }
        val skinAt = FloatArray(n) { skin?.at((it % w + 0.5f) / w, (it / w + 0.5f) / h) ?: 0f }
        val deltas = Array(3) { Plane(w, h) }

        if (smooth > 0f && skin != null) {
            val r = maxOf(3, maxOf(w, h) / 220)
            val level = 0.025f + 0.05f * smooth
            // Blemishes are small differences. Larger ones are facial features and are kept.
            val limit = 10f + 30f * smooth
            val eps = level * level
            val meanY = PortraitBlur.boxBlur(y, w, h, r)
            val squares = PortraitBlur.boxBlur(FloatArray(n) { y[it] * y[it] }, w, h, r)
            val variance = FloatArray(n) { maxOf(0f, squares[it] - meanY[it] * meanY[it]) }
            for (c in 0..2) {
                val shift = 16 - 8 * c
                val p = FloatArray(n) { ((small[it] shr shift) and 255) / 255f }
                val meanP = PortraitBlur.boxBlur(p, w, h, r)
                val cross = PortraitBlur.boxBlur(FloatArray(n) { y[it] * p[it] }, w, h, r)
                // Guided filter: flattens small blemishes, keeps strong edges (eyes, lips).
                val a = FloatArray(n) { (cross[it] - meanY[it] * meanP[it]) / (variance[it] + eps) }
                val b = FloatArray(n) { meanP[it] - a[it] * meanY[it] }
                val ma = PortraitBlur.boxBlur(a, w, h, r)
                val mb = PortraitBlur.boxBlur(b, w, h, r)
                for (i in 0 until n) {
                    val q = ma[i] * y[i] + mb[i]
                    val change = (q - p[i]) * 255f
                    val feature = ((abs(change) - limit) / limit).coerceIn(0f, 1f)
                    deltas[c].data[i] = change * (1f - feature) * skinAt[i] * smooth
                }
            }
        }

        if (clarity > 0f) {
            val wide = PortraitBlur.boxBlur(y, w, h, maxOf(4, maxOf(w, h) / 60))
            for (i in 0 until n) {
                val d = y[i] - wide[i]
                // Very large differences are hard edges; boosting them would create halos.
                val keep = (1f - abs(d) * 3f).coerceAtLeast(0f)
                val add = d * keep * 255f * 0.7f * clarity * (1f - 0.8f * skinAt[i])
                for (c in 0..2) deltas[c].data[i] += add
            }
        }

        val row = IntArray(img.width)
        for (py in 0 until img.height) {
            img.read(py, 1, row)
            val v = (py + 0.5f) / img.height
            for (px in 0 until img.width) {
                val u = (px + 0.5f) / img.width
                val color = row[px]
                var out = 0xFF shl 24
                for (c in 0..2) {
                    val shift = 16 - 8 * c
                    val value = ((color shr shift) and 255) + deltas[c].sample(u, v)
                    out = out or ((value + 0.5f).toInt().coerceIn(0, 255) shl shift)
                }
                row[px] = out
            }
            img.write(py, 1, row, 0)
        }
    }
}
