package com.rdxcam.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.hardware.camera2.CameraCharacteristics
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.media3.effect.Media3Effect
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.media3.effect.SingleColorLut
import com.rdxcam.processing.core.ColorEdit
import com.rdxcam.processing.core.ColorRecipe
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * Thin wrapper over CameraX. CameraX closes and reopens the camera with the lifecycle,
 * which covers calls, other camera apps and backgrounding.
 */
class CameraController(
    private val view: PreviewView,
    private val owner: LifecycleOwner,
    private val onError: (String) -> Unit
) {
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    var rotation = Surface.ROTATION_0
        set(value) {
            field = value
            capture?.targetRotation = value
            if (recording == null) videoCapture?.targetRotation = value
        }

    private var videoCapture: VideoCapture<Recorder>? = null
    private var colorEffect: Media3Effect? = null
    private var recording: Recording? = null
    val isRecording get() = recording != null

    fun start(
        front: Boolean, megapixels: Int, flashMode: Int,
        video: Boolean, mirror: Boolean, recipe: ColorRecipe, onReady: () -> Unit
    ) {
        val context = view.context
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                if (video) bindVideo(p, front, mirror, recipe)
                else bind(p, front, megapixels, flashMode)
                onReady()
            } catch (e: Exception) {
                onError("Camera unavailable: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun bind(p: ProcessCameraProvider, front: Boolean, megapixels: Int, flash: Int) {
        val selector = selector(p, front)

        // CameraX only offers sizes the device reports, and falls back to the closest one.
        val strategy = if (megapixels == 0) ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY else {
            val h = sqrt(megapixels * 1_000_000 * 3 / 4.0).toInt()
            ResolutionStrategy(
                Size(h * 4 / 3, h),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
            )
        }
        val aspect = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val preview = Preview.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(aspect).build()
            )
            .build()
        preview.setSurfaceProvider(view.surfaceProvider)
        val image = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(aspect)
                    .setResolutionStrategy(strategy)
                    .build()
            )
            .setFlashMode(flash)
            .setTargetRotation(rotation)
            .build()

        release(p)
        camera = p.bindToLifecycle(owner, selector, preview, image).also { watch(it) }
        capture = image
    }

    private fun selector(p: ProcessCameraProvider, front: Boolean): CameraSelector {
        val wanted = if (front) CameraSelector.DEFAULT_FRONT_CAMERA
        else CameraSelector.DEFAULT_BACK_CAMERA
        return if (p.hasCamera(wanted)) wanted
        else if (front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
    }

    private fun release(p: ProcessCameraProvider) {
        p.unbindAll()
        colorEffect?.close()
        colorEffect = null
        capture = null
        videoCapture = null
    }

    private fun watch(cam: Camera) {
        cam.cameraInfo.cameraState.observe(owner) { state ->
            state.error?.let { onError("Camera error ${it.code}. Close other camera apps.") }
        }
    }

    /** Preview and recording both pass through the colour table, so changes are seen live. */
    private fun bindVideo(p: ProcessCameraProvider, front: Boolean, mirror: Boolean, recipe: ColorRecipe) {
        val context = view.context
        release(p)
        val preview = Preview.Builder().build()
        preview.setSurfaceProvider(view.surfaceProvider)
        val recorder = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.from(
                    Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)
                )
            )
            .build()
        val video = VideoCapture.Builder(recorder)
            .setMirrorMode(
                if (mirror) MirrorMode.MIRROR_MODE_ON_FRONT_ONLY else MirrorMode.MIRROR_MODE_OFF
            )
            .setTargetRotation(rotation)
            .build()
        val effect = Media3Effect(
            context,
            CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE,
            ContextCompat.getMainExecutor(context)
        ) { onError("Live colour failed: ${it.message}") }
        colorEffect = effect
        setColor(recipe)
        val group = UseCaseGroup.Builder()
            .addUseCase(preview)
            .addUseCase(video)
            .addEffect(effect)
            .build()
        camera = p.bindToLifecycle(owner, selector(p, front), group).also { watch(it) }
        videoCapture = video
    }

    fun setColor(recipe: ColorRecipe) {
        val effect = colorEffect ?: return
        runCatching {
            effect.setEffects(listOf(SingleColorLut.createFromCube(ColorEdit.cube(recipe))))
        }.onFailure { onError("Live colour failed: ${it.message}") }
    }

    @SuppressLint("MissingPermission")
    fun startRecording(
        name: String, audio: Boolean, onTime: (Long) -> Unit, onDone: (String) -> Unit
    ) {
        val video = videoCapture ?: return onDone("Camera not ready")
        val context = view.context
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/RDX CAM")
        }
        val options = MediaStoreOutputOptions.Builder(
            context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(values).build()
        var pending = video.output.prepareRecording(context, options)
        if (audio) pending = pending.withAudioEnabled()
        recording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            if (event is VideoRecordEvent.Status) {
                onTime(event.recordingStats.recordedDurationNanos / 1_000_000_000)
            } else if (event is VideoRecordEvent.Finalize) {
                recording = null
                val saved = !event.hasError() ||
                    event.error == VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE
                onDone(
                    if (saved) "Video saved in Movies/RDX CAM"
                    else "Recording failed (error ${event.error})"
                )
            }
        }
    }

    fun stopRecording() {
        recording?.stop()
    }

    val hasFlash get() = camera?.cameraInfo?.hasFlashUnit() == true

    fun setFlash(mode: Int) {
        capture?.flashMode = mode
    }

    private val zoomState get() = camera?.cameraInfo?.zoomState?.value
    val zoomRatio get() = zoomState?.zoomRatio ?: 1f
    val maxZoom get() = zoomState?.maxZoomRatio ?: 1f

    fun setZoom(ratio: Float) {
        val state = zoomState ?: return
        camera?.cameraControl?.setZoomRatio(
            ratio.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        )
    }

    /**
     * True only if the logical camera lists a physical lens at least 1.8x longer than the
     * shortest "main" focal length. Otherwise 2x is a digital crop.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    fun hasTelephoto(): Boolean {
        val info = camera?.cameraInfo ?: return false
        return runCatching {
            val focal = Camera2CameraInfo.from(info).getCameraCharacteristic(
                CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS
            ) ?: return false
            focal.size > 1 && focal.max() / focal.min() >= 1.8f
        }.getOrDefault(false)
    }

    val exposureRange: IntRange
        get() {
            val state = camera?.cameraInfo?.exposureState ?: return 0..0
            if (!state.isExposureCompensationSupported) return 0..0
            return state.exposureCompensationRange.lower..state.exposureCompensationRange.upper
        }

    fun setExposure(index: Int) {
        camera?.cameraControl?.setExposureCompensationIndex(index)
    }

    fun focus(x: Float, y: Float) {
        val point = view.meteringPointFactory.createPoint(x, y)
        camera?.cameraControl?.startFocusAndMetering(
            FocusMeteringAction.Builder(point).setAutoCancelDuration(4, TimeUnit.SECONDS).build()
        )
    }

    fun takePhoto(file: File, mirror: Boolean, onSaved: () -> Unit, onFailed: (String) -> Unit) {
        val image = capture ?: return onFailed("Camera not ready")
        image.takePicture(
            ImageCapture.OutputFileOptions.Builder(file)
                .setMetadata(ImageCapture.Metadata().apply { isReversedHorizontal = mirror })
                .build(),
            ContextCompat.getMainExecutor(view.context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(results: ImageCapture.OutputFileResults) = onSaved()
                override fun onError(exception: ImageCaptureException) {
                    file.delete()
                    onFailed("Capture failed: ${exception.message}")
                }
            }
        )
    }
}
