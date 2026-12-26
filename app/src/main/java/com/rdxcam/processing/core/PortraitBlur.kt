package com.rdxcam.processing.core

/** A single channel float image, row major. */
class Plane(val w: Int, val h: Int, val data: FloatArray = FloatArray(w * h)) {
    /** Bilinear sample at normalised coordinates. */
    fun sample(u: Float, v: Float): Float {
        val x = (u * w - 0.5f).coerceIn(0f, w - 1f)
        val y = (v * h - 0.5f).coerceIn(0f, h - 1f)
        val x0 = x.toInt()
        val y0 = y.toInt()
        val x1 = minOf(x0 + 1, w - 1)
        val y1 = minOf(y0 + 1, h - 1)
        val fx = x - x0
        val fy = y - y0
        val a = data[y0 * w + x0] + (data[y0 * w + x1] - data[y0 * w + x0]) * fx
        val b = data[y1 * w + x0] + (data[y1 * w + x1] - data[y1 * w + x0]) * fx
        return a + (b - a) * fy
    }
}

object PortraitBlur {

    /** Mean over a (2r+1) square window, O(1) per pixel. */
    fun boxBlur(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val tmp = FloatArray(w * h)
        val out = FloatArray(w * h)
        val n = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (k in -r..r) sum += src[row + k.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[row + x] = sum / n
                sum += src[row + minOf(x + r + 1, w - 1)] - src[row + maxOf(x - r, 0)]
            }
        }
        for (x in 0 until w) {
            var sum = 0f
            for (k in -r..r) sum += tmp[k.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[y * w + x] = sum / n
                sum += tmp[minOf(y + r + 1, h - 1) * w + x] - tmp[maxOf(y - r, 0) * w + x]
            }
        }
        return out
    }

    /**
     * Guided filter: snaps the low resolution segmentation mask to real edges in the photo
     * (hair, ears, shoulders). [guide] is luma in 0..1, same size as [mask].
     */
    fun refineMask(guide: Plane, mask: Plane, r: Int = 8, eps: Float = 0.001f): Plane {
        val w = guide.w
        val h = guide.h
        val i = guide.data
        val p = mask.data
        val mi = boxBlur(i, w, h, r)
        val mp = boxBlur(p, w, h, r)
        val mii = boxBlur(FloatArray(w * h) { i[it] * i[it] }, w, h, r)
        val mip = boxBlur(FloatArray(w * h) { i[it] * p[it] }, w, h, r)
        val a = FloatArray(w * h) { (mip[it] - mi[it] * mp[it]) / (mii[it] - mi[it] * mi[it] + eps) }
        val b = FloatArray(w * h) { mp[it] - a[it] * mi[it] }
        val ma = boxBlur(a, w, h, r)
        val mb = boxBlur(b, w, h, r)
        return Plane(w, h, FloatArray(w * h) {
            var q = (ma[it] * i[it] + mb[it]).coerceIn(0f, 1f)
            // Protect confident subject pixels and clean confident background.
            if (p[it] > 0.95f) q = maxOf(q, p[it])
            if (p[it] < 0.02f) q = minOf(q, 0.05f)
            smooth(0.1f, 0.75f, q)
        })
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    /**
     * Blurs the background only. Each pixel is weighted by how much it is background, so the
     * subject's colours do not bleed out into a halo.
     */
    fun blurBackground(pixels: IntArray, alpha: Plane, radius: Int): IntArray {
        val w = alpha.w
        val h = alpha.h
        var weight = FloatArray(w * h) { (1f - alpha.data[it]).let { v -> v * v } + 0.0001f }
        val channels = Array(3) { c ->
            val shift = 16 - 8 * c
            FloatArray(w * h) { ((pixels[it] shr shift) and 255) * weight[it] }
        }
        val r = maxOf(1, radius)
        repeat(3) {
            weight = boxBlur(weight, w, h, r)
            for (c in 0..2) channels[c] = boxBlur(channels[c], w, h, r)
        }
        return IntArray(w * h) { i ->
            val inv = 1f / maxOf(weight[i], 1e-6f)
            val cr = (channels[0][i] * inv + 0.5f).toInt().coerceIn(0, 255)
            val cg = (channels[1][i] * inv + 0.5f).toInt().coerceIn(0, 255)
            val cb = (channels[2][i] * inv + 0.5f).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (cr shl 16) or (cg shl 8) or cb
        }
    }

    /** Writes the blurred background behind the untouched full resolution subject. */
    fun composite(img: PixelRows, blurred: IntArray, alpha: Plane) {
        val w = img.width
        val h = img.height
        val bw = alpha.w
        val bh = alpha.h
        val channels = Array(3) { c ->
            val shift = 16 - 8 * c
            Plane(bw, bh, FloatArray(bw * bh) { ((blurred[it] shr shift) and 255).toFloat() })
        }
        val row = IntArray(w)
        for (y in 0 until h) {
            img.read(y, 1, row)
            val v = (y + 0.5f) / h
            for (x in 0 until w) {
                val u = (x + 0.5f) / w
                val a = alpha.sample(u, v)
                if (a >= 0.999f) continue
                val c = row[x]
                var out = 0xFF shl 24
                for (k in 0..2) {
                    val shift = 16 - 8 * k
                    val fg = (c shr shift) and 255
                    val bg = channels[k].sample(u, v)
                    out = out or ((bg + (fg - bg) * a + 0.5f).toInt().coerceIn(0, 255) shl shift)
                }
                row[x] = out
            }
            img.write(y, 1, row, 0)
        }
    }
}
