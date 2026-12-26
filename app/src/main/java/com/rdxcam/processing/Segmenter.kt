package com.rdxcam.processing

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import com.rdxcam.processing.core.Plane
import java.nio.ByteOrder

class Masks(val person: Plane, val skin: Plane)

/**
 * On-device person segmentation with the MediaPipe selfie multiclass model.
 * Classes: 0 background, 1 hair, 2 body skin, 3 face skin, 4 clothes, 5 other.
 * Call from one thread only: the GPU delegate is bound to the thread that created it.
 */
class Segmenter(private val context: Context) {
    private var segmenter: ImageSegmenter? = null
    private var gpu = false

    private fun create(delegate: Delegate): ImageSegmenter =
        ImageSegmenter.createFromOptions(
            context,
            ImageSegmenter.ImageSegmenterOptions.builder()
                .setBaseOptions(
                    BaseOptions.builder()
                        .setModelAssetPath(MODEL)
                        .setDelegate(delegate)
                        .build()
                )
                .setRunningMode(RunningMode.IMAGE)
                .setOutputConfidenceMasks(true)
                .setOutputCategoryMask(false)
                .build()
        )

    private fun get(useGpu: Boolean): ImageSegmenter {
        segmenter?.let { if (gpu == useGpu) return it }
        close()
        gpu = useGpu
        val made = if (useGpu) {
            runCatching { create(Delegate.GPU) }.getOrElse {
                Log.w("RdxSegmenter", "GPU unavailable, using CPU", it)
                create(Delegate.CPU)
            }
        } else create(Delegate.CPU)
        segmenter = made
        return made
    }

    fun segment(bitmap: Bitmap, useGpu: Boolean): Masks {
        val result = get(useGpu).segment(BitmapImageBuilder(bitmap).build())
        val images = result.confidenceMasks().get()
        fun plane(index: Int): FloatArray {
            val image = images[index]
            val buffer = ByteBufferExtractor.extract(image)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
            return FloatArray(image.width * image.height).also { buffer.get(it) }
        }
        val w = images[0].width
        val h = images[0].height
        val background = plane(0)
        val body = plane(2)
        val face = plane(3)
        images.forEach { it.close() }
        return Masks(
            Plane(w, h, FloatArray(w * h) { (1f - background[it]).coerceIn(0f, 1f) }),
            Plane(w, h, FloatArray(w * h) { (body[it] + face[it]).coerceIn(0f, 1f) })
        )
    }

    fun close() {
        segmenter?.close()
        segmenter = null
    }

    private companion object {
        const val MODEL = "selfie_multiclass_256x256.tflite"
    }
}
