package xusu616.vormor.scantranslate.camera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** Marks the same central paper area that enters the stitcher. */
internal class ScanGuideView(context: Context) : View(context) {
    var previewBounds = RectF()
        set(value) { field = value; invalidate() }
    private val line = Paint().apply { color = Color.rgb(125, 240, 190); style = Paint.Style.STROKE; strokeWidth = 2f }
    private val shade = Paint().apply { color = 0x66000000 }
    override fun onDraw(canvas: Canvas) {
        val rect = previewBounds
        if (rect.isEmpty) return
        val left = rect.left + rect.width() / 8
        val right = rect.right - rect.width() / 8
        val top = rect.top + rect.height() / 5
        val bottom = rect.bottom - rect.height() / 5
        canvas.drawRect(0f, 0f, width.toFloat(), top, shade)
        canvas.drawRect(0f, bottom, width.toFloat(), height.toFloat(), shade)
        canvas.drawRect(0f, top, left, bottom, shade)
        canvas.drawRect(right, top, width.toFloat(), bottom, shade)
        canvas.drawRect(left, top, right, bottom, line)
    }
}
