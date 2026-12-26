package com.rdxcam.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rdxcam.RdxApp
import com.rdxcam.data.PhotoStore
import com.rdxcam.data.Settings
import com.rdxcam.processing.core.ColorEdit
import com.rdxcam.processing.core.ColorRecipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Colour editor with live preview. The recipe is remembered and used by COLOR mode; "Save copy"
 * applies it to the shown photo without changing that photo.
 */
class ColorActivity : AppCompatActivity() {
    private lateinit var settings: Settings
    private lateinit var recipe: ColorRecipe
    private lateinit var image: ImageView
    private lateinit var choices: LinearLayout
    private lateinit var sliders: LinearLayout
    private var source: Bitmap? = null
    private var shown: Bitmap? = null
    private var sourceUri: Uri? = null
    private var shotId = ""
    private var grading = false
    private var color = 0
    private var zone = 0
    private val changes = MutableStateFlow("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        recipe = ColorRecipe.decode(settings.colorRecipe)
        build()
        render()
        load()
        lifecycleScope.launch {
            // A newer slider position cancels the wait for an older preview.
            changes.collectLatest { redraw() }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun build() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        image = ImageView(this)
        // Press and hold to see the photo without the edit.
        image.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> image.setImageBitmap(source)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> image.setImageBitmap(shown)
            }
            true
        }
        root.addView(image, LinearLayout.LayoutParams(-1, 0, 1f))
        choices = LinearLayout(this).apply { gravity = Gravity.CENTER }
        sliders = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
        }
        root.addView(row(
            button("Color Mix") { grading = false; render() },
            button("Color Grading") { grading = true; render() }
        ))
        root.addView(choices, -1, dp(48))
        root.addView(sliders, -1, -2)
        root.addView(row(
            button("Reset") {
                recipe = ColorRecipe()
                changed()
                render()
            },
            button("Save copy") { save() },
            button("Done") { finish() }
        ))
        setContentView(root)
        keepClearOfSystemBars(root)
    }

    /** Rebuilds the colour or zone buttons and the three sliders. */
    private fun render() {
        choices.removeAllViews()
        if (grading) {
            listOf("Shadows", "Midtones", "Highlights", "Global").forEachIndexed { i, name ->
                choices.addView(button(name) { zone = i; render() }.apply {
                    setTextColor(if (i == zone) YELLOW else Color.WHITE)
                    textSize = 12f
                }, LinearLayout.LayoutParams(0, -1, 1f))
            }
        } else {
            ColorEdit.CENTERS.forEachIndexed { i, hue ->
                val dot = View(this).apply {
                    contentDescription = NAMES[i]
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(ColorEdit.rgb(hue, 0.85f, 0.5f))
                        if (i == this@ColorActivity.color) setStroke(dp(4), Color.WHITE)
                    }
                    setOnClickListener { color = i; render() }
                }
                choices.addView(dot, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                    setMargins(dp(5), 0, dp(5), 0)
                })
            }
        }
        sliders.removeAllViews()
        listOf("Hue", "Saturation", "Luminance").forEachIndexed { what, name ->
            val index = if (grading) ColorRecipe.grade(zone, what) else ColorRecipe.mix(color, what)
            val low = if (grading && what < 2) 0 else -100
            val high = if (grading && what == 0) 360 else 100
            val label = TextView(this).apply { setTextColor(Color.WHITE) }
            fun show() {
                val title = if (grading) name else "${NAMES[color]} $name"
                label.text = "$title: ${recipe.values[index]}"
            }
            show()
            val bar = SeekBar(this).apply {
                max = high - low
                progress = recipe.values[index] - low
                contentDescription = name
                onChange {
                    recipe.values[index] = it + low
                    show()
                    changed()
                }
            }
            sliders.addView(label)
            sliders.addView(bar, -1, dp(36))
        }
    }

    private fun changed() {
        settings.colorRecipe = recipe.encode()
        changes.value = recipe.encode()
    }

    private fun load() {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val store = PhotoStore(this@ColorActivity)
                    val photos = store.list()
                    val wanted = intent.data
                    val photo = photos.firstOrNull { it.uri == wanted } ?: photos.firstOrNull()
                    photo?.let { p ->
                        sourceUri = p.uri
                        shotId = p.shotId
                        ImageDecoder.decodeBitmap(
                            ImageDecoder.createSource(contentResolver, p.uri)
                        ) { decoder, info, _ ->
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            val long = maxOf(info.size.width, info.size.height)
                            if (long > PREVIEW) decoder.setTargetSize(
                                info.size.width * PREVIEW / long,
                                info.size.height * PREVIEW / long
                            )
                        }
                    }
                }.getOrNull()
            }
            if (loaded == null) {
                toast("Take a photo first to preview colours.")
            } else {
                source = loaded
                redraw()
            }
        }
    }

    private suspend fun redraw() {
        val original = source ?: return
        val current = recipe.copy()
        val result = withContext(Dispatchers.Default) {
            val w = original.width
            val h = original.height
            val px = IntArray(w * h)
            original.getPixels(px, 0, w, 0, 0, w, h)
            if (!current.isNeutral) ColorEdit.transform(px, current)
            Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        }
        shown = result
        image.setImageBitmap(result)
    }

    private fun save() {
        val uri = sourceUri ?: return toast("No photo to save.")
        if (recipe.isNeutral) return toast("Move a slider first.")
        (application as RdxApp).processor.saveColor(uri, shotId, recipe.copy())
        toast("Saving a copy to the gallery.")
    }

    private fun button(text: String, action: () -> Unit) =
        Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            this.text = text
            isAllCaps = false
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minimumWidth = 0
            setOnClickListener { action() }
        }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        views.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private companion object {
        const val PREVIEW = 900
        val YELLOW = Color.rgb(255, 204, 0)
        val NAMES = listOf("Red", "Orange", "Yellow", "Green", "Aqua", "Blue", "Purple", "Magenta")
    }
}
