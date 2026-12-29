package app.adc.dlnatv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * The moving teal bars under Now Playing: they dance while the station plays and rest low when it doesn't.
 * Drawn only (the app doesn't listen to the sound), tallest in the middle like the mockup.
 */
class LevelBars(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1FA394.toInt()
    }
    private val bar = RectF()
    private val start = System.nanoTime()

    var playing = false
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val count = BARS
        val gap = width / (count * 2f)
        val barWidth = gap
        val seconds = (System.nanoTime() - start) / 1e9
        val tallest = minOf(height.toFloat(), MAX_HEIGHT_DP * resources.displayMetrics.density)
        val middle = height / 2f
        for (i in 0 until count) {
            // Middle bars taller: a soft hump across the row
            val fromMiddle = abs(i - (count - 1) / 2f) / (count / 2f)
            val shape = 1f - 0.55f * fromMiddle
            val level = if (playing) {
                val wave = 0.5 + 0.5 * sin(seconds * (5.0 + i % 4) + i * 1.7) * sin(seconds * 1.3 + i * 0.6)
                (0.25 + 0.75 * wave).toFloat()
            } else {
                0.22f
            }
            val h = tallest * shape * level
            val x = gap / 2 + i * (barWidth + gap)
            bar.set(x, middle - h / 2, x + barWidth, middle + h / 2)
            canvas.drawRoundRect(bar, barWidth / 2, barWidth / 2, paint)
        }
        if (playing && isShown) {
            postInvalidateDelayed(40) // 25 frames a second is smooth enough and spares the TV box
        }
    }

    companion object {
        private const val BARS = 24
        private const val MAX_HEIGHT_DP = 30f
    }
}
