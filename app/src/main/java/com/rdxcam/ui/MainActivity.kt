package com.rdxcam.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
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
import com.rdxcam.processing.core.ColorRecipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Mode { PHOTO, PROTECT, NORMAL, FRONT, COLOR }

class MainActivity : AppCompatActivity() {
    private lateinit var ui: ActivityMainBinding
    private lateinit var settings: Settings
    private lateinit var camera: CameraController
    private val processor get() = (application as RdxApp).processor

    private var mode = Mode.PHOTO
    private var front = false
    private var zoom = 1f
    private var capturing = false
    private var panelOpen = false
    private var shownPhoto: Uri? = null
    private var boundMegapixels = 0

    private val permission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else ui.permissionPanel.visibility = View.VISIBLE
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
        ui.hdBar.progress = settings.hd
        ui.smoothBar.progress = settings.smooth
        ui.brightBar.progress = settings.brightness
        ui.noiseBar.progress = settings.noise
        ui.autoAi.isChecked = settings.autoAi
        ui.manual.visibility = if (settings.autoAi) View.GONE else View.VISIBLE
        applyMirror()
        updateFlashLabel()
        refreshThumbnail()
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
        camera.start(front, settings.megapixels, settings.flashMode) {
            ui.shutter.isEnabled = true
            // Zoom state arrives shortly after binding.
            ui.preview.postDelayed({
                camera.setZoom(zoom)
                updateZoomUi()
            }, 250)
            val range = camera.exposureRange
            ui.exposureBar.visibility = if (range.first < range.last) View.VISIBLE else View.GONE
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
            ui.modePhoto to Mode.PHOTO, ui.modeProtect to Mode.PROTECT,
            ui.modeNormal to Mode.NORMAL, ui.modeFront to Mode.FRONT,
            ui.modeColor to Mode.COLOR
        ).forEach { (button, target) -> button.setOnClickListener { select(target) } }

        ui.exposureBar.onChange { camera.setExposure(it + camera.exposureRange.first) }
        ui.blurBar.onChange { settings.blurStrength = it }
        ui.hdBar.onChange { settings.hd = it }
        ui.smoothBar.onChange { settings.smooth = it }
        ui.brightBar.onChange { settings.brightness = it }
        ui.noiseBar.onChange { settings.noise = it }
        ui.autoAi.setOnCheckedChangeListener { _, on ->
            settings.autoAi = on
            ui.manual.visibility = if (on) View.GONE else View.VISIBLE
        }
        ui.editColors.setOnClickListener {
            startActivity(Intent(this, ColorActivity::class.java))
        }
        ui.magic.setOnClickListener {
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

    private fun select(target: Mode) {
        val wantFront = when (target) {
            Mode.FRONT -> true
            Mode.PROTECT, Mode.COLOR -> front
            else -> false
        }
        mode = target
        panelOpen = target == Mode.PROTECT
        updateModeUi()
        if (wantFront != front) {
            front = wantFront
            zoom = 1f
            startCamera()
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
        listOf(
            ui.modePhoto to Mode.PHOTO, ui.modeProtect to Mode.PROTECT,
            ui.modeNormal to Mode.NORMAL, ui.modeFront to Mode.FRONT,
            ui.modeColor to Mode.COLOR
        ).forEach { (button, m) ->
            button.setTextColor(if (m == mode) Color.rgb(255, 204, 0) else Color.WHITE)
        }
        val editable = mode != Mode.NORMAL
        ui.editColors.visibility = if (mode == Mode.COLOR) View.VISIBLE else View.GONE
        ui.magic.visibility = if (editable) View.VISIBLE else View.GONE
        ui.panel.visibility = if (editable && panelOpen) View.VISIBLE else View.GONE
        ui.blurRow.visibility = if (mode == Mode.PROTECT) View.VISIBLE else View.GONE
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

    private fun shoot() {
        if (capturing) return
        if (processor.state.value.pending >= 3) return toast("Still processing. Please wait.")
        capturing = true
        ui.shutter.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
            ui.shutter.animate().scaleX(1f).scaleY(1f).duration = 120
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val file = File(processor.pendingDir, "RDX_$stamp.jpg")
        val portrait = mode == Mode.PROTECT
        val enhance = mode != Mode.NORMAL && settings.aiEnabled
        val color = if (mode != Mode.COLOR) null else
            ColorRecipe.decode(settings.colorRecipe).takeUnless { it.isNeutral }
        camera.takePhoto(file, front && settings.mirrorSelfie, onSaved = {
            capturing = false
            // Show the new shot on the gallery button straight away.
            runCatching { ThumbnailUtils.createImageThumbnail(file, Size(160, 160), null) }
                .onSuccess { ui.gallery.setImageBitmap(it) }
            processor.submit(file, portrait, enhance, color)
        }, onFailed = {
            capturing = false
            toast(it)
        })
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
