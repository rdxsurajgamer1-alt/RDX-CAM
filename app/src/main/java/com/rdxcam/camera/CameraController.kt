package com.rdxcam.camera

import android.hardware.camera2.CameraCharacteristics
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
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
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
        }

    fun start(front: Boolean, megapixels: Int, flashMode: Int, onReady: () -> Unit) {
        val context = view.context
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                bind(p, front, megapixels, flashMode)
                onReady()
            } catch (e: Exception) {
                onError("Camera unavailable: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun bind(p: ProcessCameraProvider, front: Boolean, megapixels: Int, flash: Int) {
        var selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA
        else CameraSelector.DEFAULT_BACK_CAMERA
        if (!p.hasCamera(selector)) selector =
            if (front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA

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

        p.unbindAll()
        camera = p.bindToLifecycle(owner, selector, preview, image).also { cam ->
            cam.cameraInfo.cameraState.observe(owner) { state ->
                state.error?.let { onError("Camera error ${it.code}. Close other camera apps.") }
            }
        }
        capture = image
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
