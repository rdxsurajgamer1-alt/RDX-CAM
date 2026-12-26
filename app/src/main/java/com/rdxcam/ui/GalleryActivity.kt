package com.rdxcam.ui

import android.content.Intent
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Bundle
import android.util.Size
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.rdxcam.RdxApp
import com.rdxcam.data.Photo
import com.rdxcam.data.PhotoStore
import com.rdxcam.databinding.ActivityGalleryBinding
import com.rdxcam.processing.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class GalleryActivity : AppCompatActivity() {
    private lateinit var ui: ActivityGalleryBinding
    private val adapter = Grid()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = ActivityGalleryBinding.inflate(layoutInflater)
        setContentView(ui.root)
        keepClearOfSystemBars(ui.root)
        ui.grid.layoutManager = GridLayoutManager(this, resources.configuration.screenWidthDp / 120)
        ui.grid.adapter = adapter
        ui.grid.itemAnimator = null
        follow()
    }

    private var jobs: List<Job> = emptyList()
    private var shots: List<List<Photo>> = emptyList()

    /** Follows the processor, so tiles update by themselves while photos are enhanced. */
    private fun follow() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var known: Pair<Set<String>, Uri?>? = null
                (application as RdxApp).processor.state.collect { s ->
                    jobs = s.jobs
                    val now = s.jobs.map { it.id }.toSet() to s.lastPhoto
                    if (now != known) {
                        known = now
                        val all = withContext(Dispatchers.IO) {
                            PhotoStore(this@GalleryActivity).list()
                        }
                        shots = all.groupBy { it.shotId }.values.map { versions ->
                            versions.sortedByDescending { it.isEnhanced }
                        }
                    }
                    render()
                }
            }
        }
    }

    private fun render() {
        val saved = shots.map { it.first().shotId }.toSet()
        val waiting = jobs.filter { it.id !in saved }.reversed()
            .map { Item(it.id, null, it.file, it.progress) }
        val done = shots.map { versions ->
            val id = versions.first().shotId
            Item(id, versions.first(), null, jobs.firstOrNull { it.id == id }?.progress)
        }
        adapter.submitList(waiting + done)
        ui.empty.visibility = if (waiting.isEmpty() && done.isEmpty())
            View.VISIBLE else View.GONE
    }

    private data class Item(val id: String, val photo: Photo?, val file: File?, val progress: Int?)

    private object Diff : DiffUtil.ItemCallback<Item>() {
        override fun areItemsTheSame(a: Item, b: Item) = a.id == b.id
        override fun areContentsTheSame(a: Item, b: Item) = a == b
    }

    private inner class Grid : ListAdapter<Item, Tile>(Diff) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Tile {
            val side = parent.width / (parent as RecyclerView).let {
                (it.layoutManager as GridLayoutManager).spanCount
            }
            val image = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            val badge = TextView(parent.context).apply {
                setTextColor(0xFFFFCC00.toInt())
                setShadowLayer(6f, 0f, 0f, 0xFF000000.toInt())
                setPadding(12, 8, 12, 8)
            }
            val root = FrameLayout(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(side, side)
                setPadding(2, 2, 2, 2)
                addView(image, -1, -1)
                addView(badge, -2, -2)
            }
            return Tile(root, image, badge)
        }

        override fun onBindViewHolder(holder: Tile, position: Int) {
            val item = getItem(position)
            holder.badge.text = when {
                item.progress != null -> "✨ ${item.progress}%"
                item.photo?.isEnhanced == true -> "AI"
                else -> ""
            }
            val source = item.photo?.uri ?: item.file
            if (holder.source != source) {
                holder.source = source
                holder.image.setImageDrawable(null)
                holder.job?.cancel()
                holder.job = lifecycleScope.launch {
                    holder.image.setImageBitmap(withContext(Dispatchers.IO) {
                        runCatching {
                            item.photo?.let {
                                contentResolver.loadThumbnail(it.uri, Size(360, 360), null)
                            } ?: ThumbnailUtils.createImageThumbnail(item.file!!, Size(360, 360), null)
                        }.getOrNull()
                    })
                }
            }
            holder.itemView.setOnClickListener {
                if (item.photo != null) startActivity(
                    Intent(this@GalleryActivity, ViewerActivity::class.java)
                        .putExtra("shot", item.id)
                )
            }
        }
    }

    private class Tile(root: View, val image: ImageView, val badge: TextView) :
        RecyclerView.ViewHolder(root) {
        var job: kotlinx.coroutines.Job? = null
        var source: Any? = null
    }
}
