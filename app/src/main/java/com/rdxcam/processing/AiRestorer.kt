package com.rdxcam.processing

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import com.rdxcam.processing.core.NeuralRestore
import com.rdxcam.processing.core.PixelRows
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/** Real-ESRGAN general x4v3 (BSD-3-Clause), on device, applied to the whole photo. */
class AiRestorer(private val context: Context) {
    private val env by lazy { OrtEnvironment.getEnvironment() }
    private val session by lazy {
        val bytes = context.assets.open(MODEL).use { it.readBytes() }
        env.createSession(bytes, OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) })
    }

    private fun run(input: FloatArray): FloatArray {
        val side = NeuralRestore.TILE.toLong()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, side, side)).use { t ->
            session.run(mapOf(session.inputNames.first() to t)).use { result ->
                val buffer = (result[0] as OnnxTensor).floatBuffer
                return FloatArray(buffer.remaining()).also { buffer.get(it) }
            }
        }
    }

    /**
     * Restores the whole photo. The network only sharpens and cleans what is there; part of the
     * original is blended back so faces and clothes stay as captured.
     */
    fun restore(photo: Bitmap, onProgress: (Float) -> Unit) {
        val x0 = 0
        val y0 = 0
        val w = photo.width
        val h = photo.height

        val crop = Bitmap.createBitmap(photo, x0, y0, w, h)
        val scale = minOf(1f, MAX_INPUT.toFloat() / maxOf(w, h))
        val lw = (w * scale).roundToInt().coerceAtLeast(1)
        val lh = (h * scale).roundToInt().coerceAtLeast(1)
        val lowBitmap = Bitmap.createScaledBitmap(crop, lw, lh, true)
        val low = IntArray(lw * lh).also { lowBitmap.getPixels(it, 0, lw, 0, 0, lw, lh) }
        if (lowBitmap !== crop) lowBitmap.recycle()
        if (crop !== photo) crop.recycle()

        val large = NeuralRestore.upscale(low, lw, lh, ::run, onProgress)
        val largeBitmap = Bitmap.createBitmap(large, lw * 4, lh * 4, Bitmap.Config.ARGB_8888)
        val fitted = Bitmap.createScaledBitmap(largeBitmap, w, h, true)
        val ai = IntArray(w * h).also { fitted.getPixels(it, 0, w, 0, 0, w, h) }
        if (fitted !== largeBitmap) fitted.recycle()
        largeBitmap.recycle()

        val region = object : PixelRows {
            override val width = w
            override val height = h
            override fun read(y: Int, rows: Int, out: IntArray) =
                photo.getPixels(out, 0, w, x0, y0 + y, w, rows)
            override fun write(y: Int, rows: Int, data: IntArray, offset: Int) =
                photo.setPixels(data, offset, w, x0, y0 + y, w, rows)
        }
        NeuralRestore.merge(region, ai, low, lw, lh, strength = 0.7f, detail = 0.45f, feathered = false)
    }

    private companion object {
        const val MODEL = "realesr-general-x4v3.onnx"
        // Larger is sharper but much slower. 1280 is about 100 tiles.
        const val MAX_INPUT = 1280
    }
}
