package com.rdxcam.ui

import android.content.Intent
import android.os.Bundle
import android.util.Size
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.rdxcam.data.Photo
import com.rdxcam.data.PhotoStore
import com.rdxcam.databinding.ActivityGalleryBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val all = withContext(Dispatchers.IO) { PhotoStore(this@GalleryActivity).list() }
            // One tile per shot, showing the enhanced version when there is one.
            adapter.show(all.groupBy { it.shotId }.values.map { versions ->
                versions.sortedByDescending { it.isEnhanced }
            })
            ui.empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private inner class Grid : RecyclerView.Adapter<Tile>() {
        private var shots: List<List<Photo>> = emptyList()

        fun show(items: List<List<Photo>>) {
            shots = items
            notifyDataSetChanged()
        }

        override fun getItemCount() = shots.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Tile {
            val side = parent.width / (parent as RecyclerView).let {
                (it.layoutManager as GridLayoutManager).spanCount
            }
            val image = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            val badge = TextView(parent.context).apply {
                text = "AI"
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
            val versions = shots[position]
            val photo = versions.first()
            holder.badge.visibility = if (photo.isEnhanced) View.VISIBLE else View.GONE
            holder.image.setImageDrawable(null)
            holder.job?.cancel()
            holder.job = lifecycleScope.launch {
                holder.image.setImageBitmap(withContext(Dispatchers.IO) {
                    runCatching { contentResolver.loadThumbnail(photo.uri, Size(360, 360), null) }
                        .getOrNull()
                })
            }
            holder.itemView.setOnClickListener {
                startActivity(
                    Intent(this@GalleryActivity, ViewerActivity::class.java)
                        .putExtra("shot", photo.shotId)
                )
            }
        }
    }

    private class Tile(root: View, val image: ImageView, val badge: TextView) :
        RecyclerView.ViewHolder(root) {
        var job: Job? = null
    }
}
