package com.rdxcam.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/** Shows one photo, or two with a draggable divider: original left, enhanced right. */
class CompareView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private var left: Bitmap? = null
    private var right: Bitmap? = null
    private var split = 0.5f
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 4f
        textSize = 14 * resources.displayMetrics.scaledDensity
        setShadowLayer(6f, 0f, 0f, Color.BLACK)
    }

    fun show(original: Bitmap?, enhanced: Bitmap?) {
        left = original
        right = enhanced
        split = 0.5f
        invalidate()
    }

    private fun fit(b: Bitmap): RectF {
        val s = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
        val w = b.width * s
        val h = b.height * s
        return RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
    }

    override fun onDraw(canvas: Canvas) {
        val base = right ?: left ?: return
        val box = fit(base)
        canvas.drawBitmap(base, null, box, paint)
        val original = left ?: return
        if (right == null) return
        val x = box.left + box.width() * split
        canvas.save()
        canvas.clipRect(box.left, box.top, x, box.bottom)
        canvas.drawBitmap(original, null, box, paint)
        canvas.restore()
        canvas.drawLine(x, box.top, x, box.bottom, line)
        canvas.drawCircle(x, box.centerY(), 18f, line)
        canvas.drawText("Original", box.left + 24, box.top + 56, line)
        val label = "Enhanced"
        canvas.drawText(label, box.right - line.measureText(label) - 24, box.top + 56, line)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val b = right ?: return true
        val box = fit(b)
        split = ((event.x - box.left) / box.width()).coerceIn(0f, 1f)
        invalidate()
        return true
    }
}
