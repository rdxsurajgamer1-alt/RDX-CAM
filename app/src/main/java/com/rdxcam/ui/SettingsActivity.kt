package com.rdxcam.ui

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import androidx.appcompat.app.AppCompatActivity
import com.rdxcam.R
import com.rdxcam.data.Settings
import com.rdxcam.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(ui.root)
        keepClearOfSystemBars(ui.root)
        val s = Settings(this)

        ui.ai.isChecked = s.aiEnabled
        ui.ai.setOnCheckedChangeListener { _, v -> s.aiEnabled = v }
        ui.original.isChecked = s.saveOriginal
        ui.original.setOnCheckedChangeListener { _, v -> s.saveOriginal = v }
        ui.gpu.isChecked = s.useGpu
        ui.gpu.setOnCheckedChangeListener { _, v -> s.useGpu = v }
        ui.mirror.isChecked = s.mirrorSelfie
        ui.mirror.setOnCheckedChangeListener { _, v -> s.mirrorSelfie = v }
        ui.apiKey.setText(s.apiKey)
        ui.apiKey.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(t: Editable?) {
                s.apiKey = t.toString()
            }
        })
        ui.blur.progress = s.blurStrength
        ui.blur.onChange { s.blurStrength = it }

        choose(ui.quality, R.array.quality_names, listOf(85, 92, 95, 100), s.jpegQuality) {
            s.jpegQuality = it
        }
        choose(ui.resolution, R.array.resolution_names, listOf(0, 12, 8, 5), s.megapixels) {
            s.megapixels = it
        }
        choose(ui.flash, R.array.flash_names, listOf(0, 1, 2), s.flashMode) { s.flashMode = it }
    }

    private fun choose(
        spinner: Spinner, names: Int, values: List<Int>, current: Int, save: (Int) -> Unit
    ) {
        spinner.adapter = ArrayAdapter.createFromResource(
            this, names, android.R.layout.simple_spinner_item
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        spinner.setSelection(values.indexOf(current).coerceAtLeast(0))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, position: Int, id: Long) =
                save(values[position])
            override fun onNothingSelected(p: AdapterView<*>?) = Unit
        }
    }
}
