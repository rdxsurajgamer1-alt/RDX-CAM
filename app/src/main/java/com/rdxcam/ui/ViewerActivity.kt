package com.rdxcam.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rdxcam.R
import com.rdxcam.RdxApp
import com.rdxcam.data.Photo
import com.rdxcam.data.PhotoStore
import com.rdxcam.databinding.ActivityViewerBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ViewerActivity : AppCompatActivity() {
    private lateinit var ui: ActivityViewerBinding
    private lateinit var store: PhotoStore
    private var versions: List<Photo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = ActivityViewerBinding.inflate(layoutInflater)
        setContentView(ui.root)
        keepClearOfSystemBars(ui.root)
        store = PhotoStore(this)
        ui.share.setOnClickListener { share() }
        ui.delete.setOnClickListener { confirmDelete() }
        ui.createAi.setOnClickListener {
            val photo = versions.firstOrNull { it.isEnhanced } ?: versions.firstOrNull()
            if (photo != null) startActivity(
                Intent(this, AiActivity::class.java)
                    .setData(photo.uri).putExtra("shot", photo.shotId)
            )
        }
        load()
        // Reload when the enhanced version of this shot is ready.
        lifecycleScope.launch {
            var wasBusy = false
            (application as RdxApp).processor.state.collect { s ->
                val busy = s.jobs.any { it.id == intent.getStringExtra("shot") }
                if (wasBusy && !busy) load()
                wasBusy = busy
                title = if (busy) "Enhancing…" else getString(R.string.app_name)
            }
        }
    }

    private fun load() {
        val shot = intent.getStringExtra("shot") ?: return finish()
        lifecycleScope.launch {
            versions = withContext(Dispatchers.IO) { store.list().filter { it.shotId == shot } }
            if (versions.isEmpty()) return@launch finish()
            val images = withContext(Dispatchers.IO) {
                versions.associate { it.isEnhanced to decode(it.uri) }
            }
            ui.compare.show(images[false], images[true])
            ui.hint.visibility = if (images.size == 2) View.VISIBLE else View.INVISIBLE
        }
    }

    /** Screen sized copy only; the stored file is never modified. */
    private fun decode(uri: Uri): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
            val long = maxOf(info.size.width, info.size.height)
            if (long > 2048) d.setTargetSize(
                info.size.width * 2048 / long, info.size.height * 2048 / long
            )
        }
    }.getOrNull()

    private fun share() {
        val photo = versions.firstOrNull { it.isEnhanced } ?: versions.firstOrNull() ?: return
        val send = Intent(Intent.ACTION_SEND)
            .setType("image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, photo.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, getString(R.string.share)))
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setMessage(R.string.delete_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        versions.map { store.delete(it.uri) }.all { it }
                    }
                    if (ok) finish() else load()
                }
            }
            .show()
    }
}
