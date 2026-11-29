package xusu616.vormor.scantranslate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** Borrows its bitmap. All crop coordinates stay in the original bitmap's pixel space. */
class ImageCropView(context: Context) : View(context) {
    private var image: Bitmap? = null
    private var cropping = false
    private val imageMatrix = Matrix()
    private val inverseMatrix = Matrix()
    private val imageBounds = RectF()
    private val selection = RectF()
    private val displayedSelection = RectF()
    private val startSelection = RectF()
    private val touchPoint = FloatArray(2)
    private var startX = 0f
    private var startY = 0f
    private var dragEdges = 0
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shadePaint = Paint().apply { color = Color.argb(140, 0, 0, 0) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.green; style = Paint.Style.STROKE; strokeWidth = Ui.dp(context, 2).toFloat()
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    init {
        setBackgroundColor(Ui.cropBackground)
        contentDescription = "图片预览；裁剪时可拖动四角、边框或选区"
    }

    fun setImage(bitmap: Bitmap?) {
        image = bitmap
        if (bitmap != null) selection.set(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        else selection.setEmpty()
        updateMatrix()
        invalidate()
    }

    fun setCropping(enabled: Boolean, existing: Rect? = null) {
        cropping = enabled
        val bitmap = image
        if (enabled && bitmap != null) {
            if (existing == null) selection.set(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
            else {
                require(existing.left >= 0 && existing.top >= 0 && existing.right <= bitmap.width &&
                    existing.bottom <= bitmap.height && existing.width() > 0 && existing.height() > 0)
                selection.set(existing)
            }
        }
        dragEdges = 0
        invalidate()
    }

    fun cropRectangle(): Rect {
        check(cropping && image != null) { "A crop rectangle requires an active image crop" }
        return Rect(floor(selection.left.toDouble()).toInt(), floor(selection.top.toDouble()).toInt(),
            ceil(selection.right.toDouble()).toInt(), ceil(selection.bottom.toDouble()).toInt())
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        updateMatrix()
    }

    private fun updateMatrix() {
        val bitmap = image ?: return
        if (width == 0 || height == 0) return
        val source = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        val target = RectF(paddingLeft.toFloat(), paddingTop.toFloat(),
            (width - paddingRight).toFloat(), (height - paddingBottom).toFloat())
        imageMatrix.setRectToRect(source, target, Matrix.ScaleToFit.CENTER)
        imageBounds.set(source)
        imageMatrix.mapRect(imageBounds)
        check(imageMatrix.invert(inverseMatrix)) { "The image preview matrix must be invertible" }
    }

    override fun onDraw(canvas: Canvas) {
        borderPaint.color = Ui.green
        val bitmap = image ?: return
        canvas.drawBitmap(bitmap, imageMatrix, bitmapPaint)
        if (!cropping) return
        displayedSelection.set(selection)
        imageMatrix.mapRect(displayedSelection)
        val selected = displayedSelection
        canvas.drawRect(imageBounds.left, imageBounds.top, imageBounds.right, selected.top, shadePaint)
        canvas.drawRect(imageBounds.left, selected.bottom, imageBounds.right, imageBounds.bottom, shadePaint)
        canvas.drawRect(imageBounds.left, selected.top, selected.left, selected.bottom, shadePaint)
        canvas.drawRect(selected.right, selected.top, imageBounds.right, selected.bottom, shadePaint)
        canvas.drawRect(selected, borderPaint)
        val radius = Ui.dp(context, 5).toFloat()
        drawHandle(canvas, selected.left, selected.top, radius)
        drawHandle(canvas, selected.right, selected.top, radius)
        drawHandle(canvas, selected.left, selected.bottom, radius)
        drawHandle(canvas, selected.right, selected.bottom, radius)
    }

    private fun drawHandle(canvas: Canvas, x: Float, y: Float, radius: Float) {
        canvas.drawCircle(x, y, radius, handlePaint)
        canvas.drawCircle(x, y, radius, borderPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bitmap = image ?: return false
        if (!cropping) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val tolerance = Ui.dp(context, 20).toFloat()
                if (event.x < imageBounds.left - tolerance || event.x > imageBounds.right + tolerance ||
                    event.y < imageBounds.top - tolerance || event.y > imageBounds.bottom + tolerance) return false
                displayedSelection.set(selection)
                imageMatrix.mapRect(displayedSelection)
                dragEdges = 0
                if (abs(event.x - displayedSelection.left) <= tolerance) dragEdges = dragEdges or LEFT
                else if (abs(event.x - displayedSelection.right) <= tolerance) dragEdges = dragEdges or RIGHT
                if (abs(event.y - displayedSelection.top) <= tolerance) dragEdges = dragEdges or TOP
                else if (abs(event.y - displayedSelection.bottom) <= tolerance) dragEdges = dragEdges or BOTTOM
                if (dragEdges == 0 && !displayedSelection.contains(event.x, event.y)) return false
                mapTouch(event)
                startX = touchPoint[0]; startY = touchPoint[1]
                startSelection.set(selection)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                mapTouch(event)
                val dx = touchPoint[0] - startX
                val dy = touchPoint[1] - startY
                selection.set(startSelection)
                if (dragEdges == 0) {
                    // User touch coordinates are constrained to the valid image domain.
                    selection.offset(dx.coerceIn(-selection.left, bitmap.width - selection.right),
                        dy.coerceIn(-selection.top, bitmap.height - selection.bottom))
                } else {
                    if (dragEdges and LEFT != 0) selection.left = (startSelection.left + dx).coerceIn(0f, selection.right - 1f)
                    if (dragEdges and RIGHT != 0) selection.right = (startSelection.right + dx).coerceIn(selection.left + 1f, bitmap.width.toFloat())
                    if (dragEdges and TOP != 0) selection.top = (startSelection.top + dy).coerceIn(0f, selection.bottom - 1f)
                    if (dragEdges and BOTTOM != 0) selection.bottom = (startSelection.bottom + dy).coerceIn(selection.top + 1f, bitmap.height.toFloat())
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return true
    }

    private fun mapTouch(event: MotionEvent) {
        touchPoint[0] = event.x; touchPoint[1] = event.y
        inverseMatrix.mapPoints(touchPoint)
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    companion object {
        private const val LEFT = 1
        private const val RIGHT = 2
        private const val TOP = 4
        private const val BOTTOM = 8
    }
}
