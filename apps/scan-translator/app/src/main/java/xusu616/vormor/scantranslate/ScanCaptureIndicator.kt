package xusu616.vormor.scantranslate

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View

/** A brief pulse for an actually retained observation, never for a dropped callback. */
class ScanCaptureIndicator(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pulseUntil = 0L

    init { contentDescription = "红点闪烁表示已保留一帧画面" }

    fun pulse() {
        pulseUntil = SystemClock.uptimeMillis() + PULSE_MILLIS
        invalidate()
    }

    fun reset() {
        pulseUntil = 0
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = minOf(width, height) / 2f
        paint.color = 0x99000000.toInt()
        canvas.drawCircle(width / 2f, height / 2f, radius, paint)
        val remaining = pulseUntil - SystemClock.uptimeMillis()
        paint.color = if (remaining > 0) Color.rgb(244, 68, 68) else Color.rgb(130, 130, 130)
        canvas.drawCircle(width / 2f, height / 2f, radius * .55f, paint)
        if (remaining > 0) postInvalidateOnAnimation()
    }

    companion object { private const val PULSE_MILLIS = 100L }
}
