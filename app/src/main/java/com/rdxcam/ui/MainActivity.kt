package com.rdxcam.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Bundle
import android.util.Size
import android.view.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.rdxcam.R
import com.rdxcam.RdxApp
import com.rdxcam.camera.CameraController
import com.rdxcam.data.PhotoStore
import com.rdxcam.data.Settings
import com.rdxcam.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Mode { VIDEO, PHOTO, PROTECT, AI, NORMAL, FRONT }

class MainActivity : AppCompatActivity() {
    private lateinit var ui: ActivityMainBinding
    private lateinit var settings: Settings
    private lateinit var camera: CameraController
    private val processor get() = (application as RdxApp).processor

    private var mode = Mode.PHOTO
    private var front = false
    private var zoom = 1f
    private var capturing = false
    private var panelOpen = true
    private var boundVideo = false
    private var shownPhoto: Uri? = null
    private var boundMegapixels = 0

    private val permission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else ui.permissionPanel.visibility = View.VISIBLE
        }

    private val microphone =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) toast("Videos will be recorded without sound.")
        }

    private val orientation by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees == ORIENTATION_UNKNOWN) return
                camera.rotation = when (degrees) {
                    in 45 until 135 -> Surface.ROTATION_270
                    in 135 until 225 -> Surface.ROTATION_180
                    in 225 until 315 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = ActivityMainBinding.inflate(layoutInflater)
        setContentView(ui.root)
        keepClearOfSystemBars(ui.controls)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        settings = Settings(this)
        savedInstanceState?.let {
            mode = Mode.values()[it.getInt("mode")]
            front = it.getBoolean("front")
            zoom = it.getFloat("zoom")
        }
        camera = CameraController(ui.preview, this) { toast(it) }
        bindControls()
        observeProcessing()
        if (hasCameraPermission()) startCamera() else permission.launch(Manifest.permission.CAMERA)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("mode", mode.ordinal)
        outState.putBoolean("front", front)
        outState.putFloat("zoom", zoom)
    }

    override fun onStart() {
        super.onStart()
        if (orientation.canDetectOrientation()) orientation.enable()
    }

    override fun onResume() {
        super.onResume()
        // The user may have granted permission in system settings, or changed app settings.
        if (hasCameraPermission() && ::camera.isInitialized) {
            if (ui.permissionPanel.visibility == View.VISIBLE ||
                boundMegapixels != settings.megapixels
            ) startCamera()
            else camera.setFlash(settings.flashMode)
        }
        ui.blurBar.progress = settings.blurStrength
        applyMirror()
        updateFlashLabel()
        refreshThumbnail()
    }

    override fun onPause() {
        camera.stopRecording()
        super.onPause()
    }

    override fun onStop() {
        orientation.disable()
        super.onStop()
    }

    private fun hasCameraPermission() = ContextCompat.checkSelfPermission(
        this, Manifest.permission.CAMERA
    ) == PackageManager.PERMISSION_GRANTED

    private fun startCamera() {
        ui.permissionPanel.visibility = View.GONE
        applyMirror()
        ui.shutter.isEnabled = false
        boundMegapixels = settings.megapixels
        boundVideo = mode == Mode.VIDEO
        camera.start(
            front, settings.megapixels, settings.flashMode,
            boundVideo, settings.mirrorSelfie, ui.colorPanel.recipe
        ) {
            ui.shutter.isEnabled = true
            // Zoom state arrives shortly after binding.
            ui.preview.postDelayed({
                camera.setZoom(zoom)
                updateZoomUi()
            }, 250)
            val range = camera.exposureRange
            ui.exposureBar.visibility =
                if (range.first < range.last && !boundVideo) View.VISIBLE else View.GONE
            ui.exposureBar.max = range.last - range.first
            ui.exposureBar.progress = -range.first
            updateFlashLabel()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindControls() {
        ui.grant.setOnClickListener {
            startActivity(
                Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        }
        ui.shutter.setOnClickListener { shoot() }
        ui.switchCamera.setOnClickListener {
            front = !front
            if (mode == Mode.FRONT && !front) mode = Mode.PHOTO
            zoom = 1f
            updateModeUi()
            startCamera()
        }
        ui.settings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        ui.gallery.setOnClickListener {
            startActivity(Intent(this, GalleryActivity::class.java))
        }
        ui.flash.setOnClickListener {
            // Values are FLASH_MODE_AUTO=0, ON=1, OFF=2.
            settings.flashMode = (settings.flashMode + 1) % 3
            camera.setFlash(settings.flashMode)
            updateFlashLabel()
        }
        ui.zoom1.setOnClickListener { setZoom(1f) }
        ui.zoom2.setOnClickListener { setZoom(2f) }
        listOf(
            *modeButtons().toTypedArray()
        ).forEach { (button, target) -> button.setOnClickListener { select(target) } }

        ui.exposureBar.onChange { camera.setExposure(it + camera.exposureRange.first) }
        ui.blurBar.onChange { settings.blurStrength = it }
        ui.colorPanel.onRecipe = { camera.setColor(it) }
        ui.colorToggle.setOnClickListener {
            panelOpen = !panelOpen
            updateModeUi()
        }

        val pinch = ScaleGestureDetector(this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(d: ScaleGestureDetector): Boolean {
                    setZoom((camera.zoomRatio * d.scaleFactor).coerceIn(1f, camera.maxZoom))
                    return true
                }
            })
        ui.preview.setOnTouchListener { _, e ->
            pinch.onTouchEvent(e)
            if (e.action == MotionEvent.ACTION_UP && e.eventTime - e.downTime < 200) {
                camera.focus(e.x, e.y)
                showFocusRing(e.x, e.y)
            }
            true
        }
        updateModeUi()
    }

    private fun modeButtons() = listOf(
        ui.modeVideo to Mode.VIDEO, ui.modePhoto to Mode.PHOTO, ui.modeProtect to Mode.PROTECT,
        ui.modeAi to Mode.AI, ui.modeNormal to Mode.NORMAL, ui.modeFront to Mode.FRONT
    )

    private fun select(target: Mode) {
        if (camera.isRecording) return toast("Stop recording first.")
        val wantFront = when (target) {
            Mode.FRONT -> true
            Mode.NORMAL, Mode.PHOTO -> false
            else -> front
        }
        mode = target
        updateModeUi()
        if (target == Mode.VIDEO && ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) microphone.launch(Manifest.permission.RECORD_AUDIO)
        // Video uses a different camera setup from the photo modes.
        if (wantFront != front || boundVideo != (target == Mode.VIDEO)) {
            if (wantFront != front) zoom = 1f
            front = wantFront
            if (hasCameraPermission()) startCamera()
        }
    }

    private fun setZoom(ratio: Float) {
        zoom = ratio
        camera.setZoom(ratio)
        updateZoomUi()
    }

    private fun updateZoomUi() {
        val kind = if (zoom <= 1.01f) "" else if (camera.hasTelephoto()) "zoom" else "digital zoom"
        ui.zoomKind.text = if (kind.isEmpty()) "" else
            String.format(Locale.US, "%.1f× %s", zoom, kind)
        ui.zoom1.isSelected = zoom < 1.5f
        ui.zoom2.isSelected = zoom >= 1.5f
        ui.zoom2.isEnabled = camera.maxZoom >= 2f
    }

    private fun updateModeUi() {
        modeButtons().forEach { (button, m) ->
            button.setTextColor(if (m == mode) Color.rgb(255, 204, 0) else Color.WHITE)
        }
        val video = mode == Mode.VIDEO
        ui.colorToggle.visibility = if (video) View.VISIBLE else View.GONE
        ui.colorScroll.visibility = if (video && panelOpen) View.VISIBLE else View.GONE
        ui.blurRow.visibility = if (mode == Mode.PROTECT) View.VISIBLE else View.GONE
        ui.flash.visibility = if (video) View.INVISIBLE else View.VISIBLE
        if (video) ui.exposureBar.visibility = View.GONE
        ui.shutter.contentDescription = getString(if (video) R.string.record else R.string.shutter)
    }

    /** PreviewView mirrors the front camera; flip it back when mirroring is switched off. */
    private fun applyMirror() {
        ui.preview.scaleX = if (front && !settings.mirrorSelfie) -1f else 1f
    }

    private fun updateFlashLabel() {
        ui.flash.text = getString(
            when (settings.flashMode) {
                0 -> R.string.flash_auto
                1 -> R.string.flash_on
                else -> R.string.flash_off
            }
        )
        ui.flash.isEnabled = camera.hasFlash
        ui.flash.alpha = if (camera.hasFlash) 1f else 0.35f
    }

    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    private fun record() {
        if (camera.isRecording) return camera.stopRecording()
        // A rotation would restart the screen and cut the recording.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        val audio = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        ui.switchCamera.isEnabled = false
        ui.recordTime.visibility = View.VISIBLE
        ui.recordTime.text = "● 00:00"
        ui.shutter.scaleX = 0.75f
        ui.shutter.scaleY = 0.75f
        camera.startRecording("RDX_${stamp()}.mp4", audio, onTime = {
            ui.recordTime.text = String.format(Locale.US, "● %02d:%02d", it / 60, it % 60)
        }, onDone = {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            ui.switchCamera.isEnabled = true
            ui.recordTime.visibility = View.GONE
            ui.shutter.scaleX = 1f
            ui.shutter.scaleY = 1f
            toast(it)
        })
    }

    private fun shoot() {
        if (mode == Mode.VIDEO) return record()
        if (capturing) return
        if (processor.state.value.pending >= 3) return toast("Still processing. Please wait.")
        capturing = true
        ui.shutter.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
            ui.shutter.animate().scaleX(1f).scaleY(1f).duration = 120
        }
        val id = "RDX_${stamp()}"
        val file = File(processor.pendingDir, "$id.jpg")
        val shotMode = mode
        camera.takePhoto(file, front && settings.mirrorSelfie, onSaved = {
            capturing = false
            // Show the new shot on the gallery button straight away.
            runCatching { ThumbnailUtils.createImageThumbnail(file, Size(160, 160), null) }
                .onSuccess { ui.gallery.setImageBitmap(it) }
            if (shotMode == Mode.AI) openAi(file, id)
            else processor.submit(
                file,
                portrait = shotMode == Mode.PROTECT,
                enhance = shotMode != Mode.NORMAL && shotMode != Mode.PROTECT && settings.aiEnabled
            )
        }, onFailed = {
            capturing = false
            toast(it)
        })
    }

    /** AI mode: save the shot, then let the user pick a prompt for it. */
    private fun openAi(file: File, id: String) {
        lifecycleScope.launch {
            val uri = withContext(Dispatchers.IO) {
                runCatching {
                    PhotoStore(this@MainActivity).saveFile(file, id + PhotoStore.ORIGINAL)
                }.getOrNull()?.also { file.delete() }
            } ?: return@launch toast("Could not save photo. Check free storage.")
            startActivity(
                Intent(this@MainActivity, AiActivity::class.java)
                    .setData(uri).putExtra("shot", id)
            )
        }
    }

    private fun observeProcessing() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var lastNotice: String? = null
                processor.state.collect { s ->
                    if (s.notice != null && s.notice != lastNotice) toast(s.notice)
                    lastNotice = s.notice
                    if (s.lastPhoto != null && s.lastPhoto != shownPhoto) refreshThumbnail()
                }
            }
        }
    }

    private fun refreshThumbnail() {
        lifecycleScope.launch {
            val (uri, bitmap) = withContext(Dispatchers.IO) {
                val uri = PhotoStore(this@MainActivity).list().firstOrNull()?.uri
                uri to uri?.let {
                    runCatching { contentResolver.loadThumbnail(it, Size(160, 160), null) }
                        .getOrNull()
                }
            }
            shownPhoto = uri
            ui.gallery.setImageBitmap(bitmap)
        }
    }

    private fun showFocusRing(x: Float, y: Float) {
        ui.focusRing.apply {
            animate().cancel()
            val shownX = if (ui.preview.scaleX < 0) ui.preview.width - x else x
            translationX = ui.preview.left + shownX - width / 2
            translationY = ui.preview.top + y - height / 2
            visibility = View.VISIBLE
            alpha = 1f
            animate().alpha(0f).setStartDelay(700).duration = 300
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}

fun SeekBar.onChange(action: (Int) -> Unit) {
    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
            if (fromUser) action(value)
        }
        override fun onStartTrackingTouch(bar: SeekBar) = Unit
        override fun onStopTrackingTouch(bar: SeekBar) = Unit
    })
}
