package com.rdxcam.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Size
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rdxcam.RdxApp
import com.rdxcam.data.PhotoStore
import com.rdxcam.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Choose a prompt for the photo just taken, then create a new picture from it. */
class AiActivity : AppCompatActivity() {
    private lateinit var settings: Settings
    private var slot = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        val source = intent.data ?: return finish()
        val shot = intent.getStringExtra("shot") ?: "RDX"
        slot = savedInstanceState?.getInt("slot") ?: 0
        val ai = (application as RdxApp).ai

        val image = ImageView(this)
        val prompt = EditText(this).apply {
            setText(settings.prompt(slot))
            minLines = 3
            setTextColor(Color.WHITE)
        }
        val status = TextView(this).apply { setTextColor(Color.rgb(255, 204, 0)) }
        val tabs = LinearLayout(this)
        val buttons = (0..2).map { i ->
            button("Prompt ${i + 1}") {}.also {
                tabs.addView(it, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        fun select(i: Int) {
            slot = i
            buttons.forEachIndexed { n, b -> b.setTextColor(if (n == i) Color.YELLOW else Color.WHITE) }
        }
        buttons.forEachIndexed { i, b ->
            b.setOnClickListener {
                select(i)
                prompt.setText(settings.prompt(i))
            }
        }
        select(slot)

        val create = button("Create in app (needs API key)") {
            when {
                settings.apiKey.isEmpty() -> {
                    toast("Add your Gemini API key in Settings.")
                    startActivity(Intent(this, SettingsActivity::class.java))
                }
                prompt.text.isBlank() -> toast("Write a prompt first.")
                else -> ai.generate(source, shot, prompt.text.toString(), settings.apiKey)
            }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
            addView(image, -1, dp(320))
            addView(tabs)
            addView(prompt, -1, -2)
            addView(button("Save this prompt") {
                settings.setPrompt(slot, prompt.text.toString())
                toast("Saved as Prompt ${slot + 1}.")
            })
            addView(button("Create with Gemini app (free)") { sendToGemini(source, prompt.text.toString()) })
            addView(status)
        }
        val root = ScrollView(this).apply { addView(column) }
        setContentView(root)
        keepClearOfSystemBars(root)

        fun show(uri: Uri) = lifecycleScope.launch {
            image.setImageBitmap(withContext(Dispatchers.IO) {
                runCatching { contentResolver.loadThumbnail(uri, Size(1080, 1080), null) }.getOrNull()
            })
        }
        show(source)
        val before = ai.state.value.result
        lifecycleScope.launch {
            ai.state.collect { s ->
                status.text = s.message
                create.isEnabled = !s.busy
                if (s.result != null && s.result != before) show(s.result)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("slot", slot)
    }

    /** Free route: hands the photo to the Gemini app. The prompt is also copied, ready to paste. */
    private fun sendToGemini(photo: Uri, text: String) {
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("prompt", text))
        val send = Intent(Intent.ACTION_SEND)
            .setType("image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, photo)
            .putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        toast("Prompt copied. Paste it if the box is empty.")
        try {
            startActivity(Intent(send).setPackage("com.google.android.apps.bard"))
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent.createChooser(send, "Send photo"))
        }
    }

    private fun button(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
