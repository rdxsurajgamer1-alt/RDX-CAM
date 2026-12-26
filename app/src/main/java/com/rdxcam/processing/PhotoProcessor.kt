package com.rdxcam.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.rdxcam.data.PhotoStore
import com.rdxcam.data.Settings
import com.rdxcam.processing.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A shot that is still being enhanced, shown in the gallery. */
data class Job(val id: String, val file: File, val progress: Int = 0)

data class ProcessState(
    val jobs: List<Job> = emptyList(),
    val lastPhoto: Uri? = null,
    val notice: String? = null
) {
    val pending get() = jobs.size
}

private class Look(val hd: Float, val smooth: Float, val brightness: Float, val blur: Int)

/**
 * Lives in the Application, so work continues across rotation and screen changes.
 * One photo is processed at a time to bound memory use.
 */
class PhotoProcessor(private val context: Context) {
    private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val segmenter = Segmenter(context)
    private val store = PhotoStore(context)
    private val settings = Settings(context)
    private val _state = MutableStateFlow(ProcessState())
    val state = _state.asStateFlow()

    /** Captures wait here until safely stored in the gallery. */
    val pendingDir = File(context.filesDir, "pending").apply { mkdirs() }

    /** Saves any capture left behind if the app was killed mid-processing. */
    fun recover() {
        val left = pendingDir.listFiles()?.toList().orEmpty()
        scope.launch {
            left.filter { it.exists() && it.length() > 0 }.forEach { file ->
                runCatching {
                    val name = file.nameWithoutExtension + PhotoStore.ORIGINAL
                    if (store.list().none { it.name == name }) store.saveFile(file, name)
                    file.delete()
                }
            }
        }
    }

    fun submit(file: File, portrait: Boolean, enhance: Boolean) {
        val saveOriginal = settings.saveOriginal
        // Slider values are read now, so later changes do not affect this shot.
        val look = Look(
            settings.hd / 100f, settings.smooth / 100f,
            settings.brightness / 100f, settings.blurStrength
        )
        val id = file.nameWithoutExtension
        val needsProcessing = enhance || portrait
        _state.update { it.copy(jobs = it.jobs + Job(id, file), notice = null) }
        // The original reaches the gallery at once, even while an earlier shot is processing.
        val saved = scope.async(Dispatchers.IO) {
            if (saveOriginal || !needsProcessing) {
                runCatching { store.saveFile(file, id + PhotoStore.ORIGINAL) }.getOrNull()
                    .also { uri -> _state.update { it.copy(lastPhoto = uri ?: it.lastPhoto) } }
            } else null
        }
        scope.launch {
            var original: Uri? = null
            var result: Uri? = null
            var notice: String? = null
            try {
                original = saved.await()
                result = original
                if (needsProcessing) {
                    result = process(file, id, portrait, enhance, look) { notice = it }
                } else check(original != null)
                file.delete()
            } catch (t: Throwable) {
                // Includes OutOfMemoryError: never lose the shot.
                Log.e("RdxProcessor", "Processing failed", t)
                notice = "Enhancement failed. Original photo kept."
                result = original ?: runCatching {
                    store.saveFile(file, id + PhotoStore.ORIGINAL)
                }.getOrNull()
                if (result != null) file.delete()
                else notice = "Could not save photo. Check free storage."
            }
            _state.update { s ->
                s.copy(
                    jobs = s.jobs.filterNot { it.id == id },
                    lastPhoto = result ?: s.lastPhoto,
                    notice = notice
                )
            }
        }
    }

    private fun step(id: String, progress: Int) = _state.update { s ->
        s.copy(jobs = s.jobs.map { if (it.id == id) it.copy(progress = progress) else it })
    }

    private fun process(
        file: File, id: String, portrait: Boolean, enhance: Boolean, look: Look,
        notice: (String) -> Unit
    ): Uri {
        step(id, 5)
        val bitmap = decode(file)
        try {
            val rows = BitmapRows(bitmap)
            val small = scaled(bitmap, 768)
            val masks = try {
                segmenter.segment(small, settings.useGpu)
            } catch (t: Throwable) {
                Log.e("RdxProcessor", "Segmentation failed", t)
                if (portrait) notice("Segmentation unavailable: no blur applied.")
                null
            } finally {
                if (small !== bitmap) small.recycle()
            }

            if (enhance) {
                step(id, 25)
                val iso = ExifInterface(file)
                    .getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 100)
                val strong = settings.strongProcessing
                val denoise = when {
                    iso >= 1600 -> 14
                    iso >= 800 -> 10
                    iso >= 300 -> 7
                    else -> 4
                } + if (strong) 2 else 0
                val sharpen = (if (iso >= 800) 0.3f else 0.4f + 1.1f * look.hd) *
                    if (strong) 1.3f else 1f
                val skin = masks?.skin?.let { m -> SkinMap { u, v -> m.sample(u, v) } }
                Enhancer.enhance(rows, EnhanceParams(denoise, sharpen, look.brightness), skin) {
                    step(id, 25 + (it * 30).toInt())
                }
                step(id, 60)
                val small = scaled(bitmap, RETOUCH_SIDE)
                val px = IntArray(small.width * small.height)
                small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
                val sw = small.width
                val sh = small.height
                if (small !== bitmap) small.recycle()
                Retouch.apply(rows, px, sw, sh, skin, look.smooth, look.hd)
            }

            if (portrait && masks != null) {
                val person = masks.person
                val coverage = person.data.count { it > 0.5f }.toFloat() / person.data.size
                if (coverage < 0.03f) {
                    notice("No person found: background not blurred.")
                } else {
                    step(id, 75)
                    blur(bitmap, rows, person, look.blur)
                }
            }

            step(id, 90)
            val uri = store.insert(id + PhotoStore.ENHANCED) {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, settings.jpegQuality, it))
            }
            runCatching { store.copyExif(file, uri) }
            return uri
        } finally {
            bitmap.recycle()
        }
    }

    private fun blur(bitmap: Bitmap, rows: PixelRows, person: Plane, strength: Int) {
        val small = scaled(bitmap, BLUR_SIDE)
        val w = small.width
        val h = small.height
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()
        val guide = Plane(w, h, FloatArray(w * h) { luma(px[it]) / 255f })
        val mask = Plane(w, h, FloatArray(w * h) {
            person.sample((it % w + 0.5f) / w, (it / w + 0.5f) / h)
        })
        val alpha = PortraitBlur.refineMask(guide, mask, r = 10)
        val radius = (maxOf(w, h) * strength / 100f * 0.014f).roundToInt()
        if (radius < 1) return
        PortraitBlur.composite(rows, PortraitBlur.blurBackground(px, alpha, radius), alpha)
    }

    /** Decodes upright (EXIF rotation applied), mutable, and no larger than MAX_PIXELS. */
    private fun decode(file: File): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            val pixels = info.size.width.toLong() * info.size.height
            if (pixels > MAX_PIXELS) {
                val s = sqrt(MAX_PIXELS.toDouble() / pixels)
                decoder.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
            }
        }

    private fun scaled(source: Bitmap, longSide: Int): Bitmap {
        val s = longSide.toFloat() / maxOf(source.width, source.height)
        if (s >= 1f) return source
        return Bitmap.createScaledBitmap(
            source, (source.width * s).roundToInt(), (source.height * s).roundToInt(), true
        )
    }

    private class BitmapRows(private val bitmap: Bitmap) : PixelRows {
        override val width = bitmap.width
        override val height = bitmap.height
        override fun read(y: Int, rows: Int, out: IntArray) =
            bitmap.getPixels(out, 0, width, 0, y, width, rows)
        override fun write(y: Int, rows: Int, data: IntArray, offset: Int) =
            bitmap.setPixels(data, offset, width, 0, y, width, rows)
    }

    private companion object {
        const val MAX_PIXELS = 13_000_000L
        const val BLUR_SIDE = 1440
        const val RETOUCH_SIDE = 1600
    }
}
