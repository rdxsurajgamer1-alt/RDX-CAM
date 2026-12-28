package com.rdxcam.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.*
import com.rdxcam.data.Settings
import com.rdxcam.processing.core.ColorEdit
import com.rdxcam.processing.core.ColorRecipe

/** Color Mix and Color Grading controls shown over the live video preview. */
class ColorPanel(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val settings = Settings(context)
    var recipe = ColorRecipe.decode(settings.colorRecipe)
        private set
    var onRecipe: (ColorRecipe) -> Unit = {}

    private var grading = false
    private var picked = 0
    private var zone = 0
    private val choices = LinearLayout(context).apply { gravity = Gravity.CENTER }
    private val sliders = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        orientation = LinearLayout.VERTICAL
        val tabs = LinearLayout(context)
        listOf(
            "Color Mix" to { grading = false; render() },
            "Grading" to { grading = true; render() },
            "Reset" to {
                recipe = ColorRecipe()
                changed()
                render()
            }
        ).forEach { (name, action) ->
            tabs.addView(button(name, action), LinearLayout.LayoutParams(0, dp(36), 1f))
        }
        addView(tabs)
        addView(choices, LinearLayout.LayoutParams(-1, dp(40)))
        addView(sliders)
        render()
    }

    private fun render() {
        choices.removeAllViews()
        if (grading) {
            listOf("Shadows", "Midtones", "Highlights", "Global").forEachIndexed { i, name ->
                val tab = button(name) { zone = i; render() }
                tab.setTextColor(if (i == zone) Color.YELLOW else Color.WHITE)
                tab.textSize = 12f
                choices.addView(tab, LinearLayout.LayoutParams(0, -1, 1f))
            }
        } else {
            ColorEdit.CENTERS.forEachIndexed { i, hue ->
                val dot = View(context)
                dot.contentDescription = NAMES[i]
                dot.background = GradientDrawable().also {
                    it.shape = GradientDrawable.OVAL
                    it.setColor(ColorEdit.rgb(hue, 0.85f, 0.5f))
                    if (i == picked) it.setStroke(dp(4), Color.WHITE)
                }
                dot.setOnClickListener { picked = i; render() }
                choices.addView(dot, LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                })
            }
        }
        sliders.removeAllViews()
        listOf("Hue", "Saturation", "Luminance").forEachIndexed { what, name ->
            val index = if (grading) ColorRecipe.grade(zone, what) else ColorRecipe.mix(picked, what)
            val low = if (grading && what < 2) 0 else -100
            val high = if (grading && what == 0) 360 else 100
            val title = if (grading) name else "${NAMES[picked]} $name"
            val label = TextView(context)
            label.setTextColor(Color.WHITE)
            label.textSize = 12f
            label.text = "$title: ${recipe.values[index]}"
            val bar = SeekBar(context)
            bar.max = high - low
            bar.progress = recipe.values[index] - low
            bar.contentDescription = title
            bar.onChange {
                recipe.values[index] = it + low
                label.text = "$title: ${recipe.values[index]}"
                changed()
            }
            sliders.addView(label)
            sliders.addView(bar, LinearLayout.LayoutParams(-1, dp(30)))
        }
    }

    private fun changed() {
        settings.colorRecipe = recipe.encode()
        onRecipe(recipe)
    }

    private fun button(name: String, action: () -> Unit) =
        Button(context, null, android.R.attr.borderlessButtonStyle).also {
            it.text = name
            it.isAllCaps = false
            it.setTextColor(Color.WHITE)
            it.setPadding(0, 0, 0, 0)
            it.minWidth = 0
            it.minimumWidth = 0
            it.minHeight = 0
            it.minimumHeight = 0
            it.setOnClickListener { action() }
        }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        val NAMES = listOf("Red", "Orange", "Yellow", "Green", "Aqua", "Blue", "Purple", "Magenta")
    }
}
