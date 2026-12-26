package app.adc.dlnatv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.widget.FrameLayout

/**
 * The photo's ticket-edge frame from the mockup: zig-zag on all four sides, every side starting and ending on an
 * outer point, with the corners cut diagonally between them. Points are slightly rounded, the rim is white with a
 * glow and a soft shadow. The photo inside reaches out to the outer points, so only the teeth themselves trim it.
 */
class ZigzagFrame @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    private val density = resources.displayMetrics.density
    private val outline = Path()
    private val toothTarget = 34f * density   // wanted width of one tooth (adjusted so each side fits whole teeth)
    private val depth = 10f * density         // how far a tooth goes in
    private val margin = 8f * density         // room outside the outer points for the glow and the shadow (= photo_inset)
    private val lift = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(70, 60, 40, 90)
        setShadowLayer(7f * density, 0f, 3f * density, Color.argb(90, 60, 40, 90))
    }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(245, 255, 255, 255)
        setShadowLayer(9f * density, 0f, 0f, Color.argb(200, 255, 255, 255))
    }

    init {
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_SOFTWARE, null) // clip path with smooth edges and the rim's glow
    }

    /** Distance from the frame's edge to the outer points: the photo goes out to here. */
    val outerInset get() = margin

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val left = margin
        val top = margin
        val right = w - margin
        val bottom = h - margin
        val cut = toothTarget * 0.75f // the diagonal corner cut
        val sharp = Path()
        sharp.moveTo(left + cut, top)
        side(sharp, left + cut, top, right - cut, top, 0f, depth)              // top: teeth point down (in)
        sharp.lineTo(right, top + cut)                                         // corner cut
        side(sharp, right, top + cut, right, bottom - cut, -depth, 0f)         // right
        sharp.lineTo(right - cut, bottom)
        side(sharp, right - cut, bottom, left + cut, bottom, 0f, -depth)       // bottom
        sharp.lineTo(left, bottom - cut)
        side(sharp, left, bottom - cut, left, top + cut, depth, 0f)            // left
        sharp.close()
        // Round the points a little (as in the mockup); the photo is clipped by exactly the outline that is drawn.
        outline.reset()
        Paint().apply {
            style = Paint.Style.FILL
            pathEffect = CornerPathEffect(3f * density)
        }.getFillPath(sharp, outline)
    }

    /**
     * One zig-zag side from (x0,y0) to (x1,y1), starting and ending on an outer point; the points in between go in
     * by (dx,dy). The tooth width is stretched slightly so the side holds a whole number of teeth.
     */
    private fun side(path: Path, x0: Float, y0: Float, x1: Float, y1: Float, dx: Float, dy: Float) {
        val length = Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
        val teeth = maxOf(1, Math.round(length / toothTarget))
        val steps = teeth * 2
        for (i in 1..steps) {
            val t = i / steps.toFloat()
            val inward = i % 2 == 1
            path.lineTo(x0 + (x1 - x0) * t + if (inward) dx else 0f, y0 + (y1 - y0) * t + if (inward) dy else 0f)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        val save = canvas.save()
        canvas.clipPath(outline)
        super.dispatchDraw(canvas)
        canvas.restoreToCount(save)
        canvas.drawPath(outline, lift)
        canvas.drawPath(outline, rim)
    }
}
