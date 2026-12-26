package com.rdxcam.processing.core

/** Tiling and merging around a 128 px -> 512 px restoration network. Pure Kotlin. */
object NeuralRestore {
    const val TILE = 128
    const val SCALE = 4
    private const val PAD = 8
    private const val STEP = TILE - 2 * PAD

    /**
     * Runs [model] over overlapping tiles (planar RGB 0..1) and keeps only each tile's centre,
     * so no seams show. Returns an image 4 times as wide and tall.
     */
    fun upscale(
        src: IntArray, w: Int, h: Int,
        model: (FloatArray) -> FloatArray, onProgress: (Float) -> Unit = {}
    ): IntArray {
        val outW = w * SCALE
        val out = IntArray(outW * h * SCALE)
        val big = TILE * SCALE
        val input = FloatArray(3 * TILE * TILE)
        val rows = (h + STEP - 1) / STEP
        val cols = (w + STEP - 1) / STEP
        for (ty in 0 until rows) for (tx in 0 until cols) {
            val x0 = tx * STEP
            val y0 = ty * STEP
            for (y in 0 until TILE) for (x in 0 until TILE) {
                val p = src[(y0 + y - PAD).coerceIn(0, h - 1) * w + (x0 + x - PAD).coerceIn(0, w - 1)]
                for (c in 0..2) {
                    input[c * TILE * TILE + y * TILE + x] = ((p shr (16 - 8 * c)) and 255) / 255f
                }
            }
            val result = model(input)
            for (y in y0 * SCALE until minOf(y0 + STEP, h) * SCALE) {
                for (x in x0 * SCALE until minOf(x0 + STEP, w) * SCALE) {
                    val i = (y - y0 * SCALE + PAD * SCALE) * big + (x - x0 * SCALE + PAD * SCALE)
                    var color = 0xFF shl 24
                    for (c in 0..2) {
                        val v = (result[c * big * big + i].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                        color = color or (v shl (16 - 8 * c))
                    }
                    out[y * outW + x] = color
                }
            }
            onProgress((ty * cols + tx + 1f) / (rows * cols))
        }
        return out
    }

    /**
     * Blends the network result [ai] (same size as [region]) into [region]. Some of the camera's
     * own fine detail is added back, so skin does not turn waxy, and the border is feathered.
     *
     * @param low the reduced image that was fed to the network
     */
    fun merge(
        region: PixelRows, ai: IntArray, low: IntArray, lowW: Int, lowH: Int,
        strength: Float, detail: Float, feathered: Boolean = true
    ) {
        val w = region.width
        val h = region.height
        val planes = Array(3) { c ->
            Plane(lowW, lowH, FloatArray(lowW * lowH) { ((low[it] shr (16 - 8 * c)) and 255).toFloat() })
        }
        val row = IntArray(w)
        val feather = maxOf(1f, minOf(w, h) * 0.12f)
        for (y in 0 until h) {
            region.read(y, 1, row)
            val v = (y + 0.5f) / h
            for (x in 0 until w) {
                val u = (x + 0.5f) / w
                val edge = minOf(minOf(x, w - 1 - x), minOf(y, h - 1 - y))
                val weight = if (feathered) strength * (edge / feather).coerceIn(0f, 1f) else strength
                val old = row[x]
                var color = 0xFF shl 24
                for (c in 0..2) {
                    val shift = 16 - 8 * c
                    val o = (old shr shift) and 255
                    val fine = (o - planes[c].sample(u, v)).coerceIn(-18f, 18f)
                    val target = ((ai[y * w + x] shr shift) and 255) + detail * fine
                    color = color or ((o + (target - o) * weight + 0.5f).toInt().coerceIn(0, 255) shl shift)
                }
                row[x] = color
            }
            region.write(y, 1, row, 0)
        }
    }
}
