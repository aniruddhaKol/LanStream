package app.adc.dlnatv

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * The photo's ticket-edge frame from the mockup: zig-zag on all four sides, every side starting and ending on an
 * outer point, with the corners cut diagonally between them. Points are slightly rounded, the rim is white with a
 * glow and a soft shadow. The frame always fills the space.
 *
 * A photo that doesn't fill the frame is cut with the same zig-zag on its free sides, so the fill beside it looks
 * like it is biting into the photo (the frame's white rim stays where it is). When the next photo has another
 * shape, those cut edges slide smoothly to it.
 *
 * Clipping: the fill ([R.id.photoFill]) is clipped to the frame; the other pictures (ImageViews) to the frame and
 * the photo's cut edges. Other children (messages, the details table) are drawn on top, unclipped.
 */
class ZigzagFrame @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    private val density = resources.displayMetrics.density
    private val outline = Path()              // the frame
    private val cutout = Path()               // the photo's cut edges
    private val toothTarget = 34f * density   // wanted width of one tooth (adjusted so each side fits whole teeth)
    private val depth = 10f * density         // how far a tooth goes in
    private val margin = 8f * density         // room outside the outer points for the glow and the shadow (= photo_inset)
    private val cut = toothTarget * 0.75f     // the frame's diagonal corner cut
    private val rounding = Paint().apply {
        style = Paint.Style.FILL
        pathEffect = CornerPathEffect(3f * density)
    }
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

    // The frame's teeth: width and phase along the top/bottom (X) and the left/right (Y). The photo's cut edges use
    // the same pattern (the photo is centred), so they look like the frame's edge moved in.
    private var toothX = toothTarget
    private var phaseX = 0f
    private var toothY = toothTarget
    private var phaseY = 0f

    /**
     * The photo's cut-out: its rectangle, and per side (left, top, right, bottom) how far the edge is pushed out and
     * how deep its teeth go. A side on the frame is pushed out and kept straight, so only the frame trims it.
     */
    private class Cut(val rect: RectF, val out: FloatArray, val teeth: FloatArray)

    private var photoWidth = 0
    private var photoHeight = 0
    private var shown: Cut? = null
    private var slide: ValueAnimator? = null
    private var rimDrawn = false

    init {
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_SOFTWARE, null) // clip path with smooth edges and the rim's glow
    }

    /** Distance from the frame's edge to the outer points: the photo goes out to here. */
    val outerInset get() = margin

    /** The size of the photo now shown; its cut edges slide to it (or jump there with [animate] false). */
    fun setPhotoSize(width: Int, height: Int, animate: Boolean = true) {
        photoWidth = width
        photoHeight = height
        val target = target() ?: return
        val from = shown
        slide?.cancel()
        if (!animate || from == null || !isShown) {
            applyCut(target)
            return
        }
        slide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900 // the same as the photos' cross-fade
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { applyCut(between(from, target, it.animatedValue as Float)) }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val r = RectF(margin, margin, w - margin, h - margin)
        teeth(r.width() - 2 * cut).let { (t, p) -> toothX = t; phaseX = p }
        teeth(r.height() - 2 * cut).let { (t, p) -> toothY = t; phaseY = p }
        val sharp = Path()
        side(sharp, r.left + cut, r.right - cut, r.centerX(), toothX, phaseX, depth, false) { a, z -> a to r.top + z }    // top
        sharp.lineTo(r.right, r.top + cut)                                                                                // corner cut
        side(sharp, r.top + cut, r.bottom - cut, r.centerY(), toothY, phaseY, depth, false) { a, z -> r.right - z to a } // right
        sharp.lineTo(r.right - cut, r.bottom)
        side(sharp, r.left + cut, r.right - cut, r.centerX(), toothX, phaseX, depth, true) { a, z -> a to r.bottom - z } // bottom
        sharp.lineTo(r.left, r.bottom - cut)
        side(sharp, r.top + cut, r.bottom - cut, r.centerY(), toothY, phaseY, depth, true) { a, z -> r.left + z to a }   // left
        sharp.close()
        // Round the points a little (as in the mockup); the photo is clipped by exactly the outline that is drawn.
        outline.reset()
        rounding.getFillPath(sharp, outline)
        slide?.cancel()
        target()?.let { applyCut(it) }
    }

    /** A whole number of teeth over this run, laid out from its middle so it starts and ends on an outer point. */
    private fun teeth(run: Float): Pair<Float, Float> {
        val length = maxOf(run, 1f)
        val count = maxOf(1, Math.round(length / toothTarget))
        val phase = if (count % 2 == 1) 0.5f else 0f
        return (length / count) to phase
    }

    /** The resting cut-out for the current photo, fitted whole as fitCenter does (no photo: nothing is cut). */
    private fun target(): Cut? {
        if (width == 0 || height == 0) {
            return null
        }
        val area = RectF(margin, margin, width - margin, height - margin)
        val rect = if (photoWidth > 0 && photoHeight > 0) {
            val scale = minOf(area.width() / photoWidth, area.height() / photoHeight)
            val w = photoWidth * scale
            val h = photoHeight * scale
            RectF(area.centerX() - w / 2, area.centerY() - h / 2, area.centerX() + w / 2, area.centerY() + h / 2)
        } else {
            RectF(area)
        }
        val onFrame = booleanArrayOf(
            rect.left - area.left < 1f,
            rect.top - area.top < 1f,
            area.right - rect.right < 1f,
            area.bottom - rect.bottom < 1f
        )
        val out = FloatArray(4) { if (onFrame[it]) margin + depth else 0f }
        val teeth = FloatArray(4) { if (onFrame[it]) 0f else depth }
        return Cut(rect, out, teeth)
    }

    /** Part way from one cut-out to the next: edges, push-out and tooth depth all move together. */
    private fun between(a: Cut, b: Cut, t: Float): Cut {
        fun mix(x: Float, y: Float) = x + (y - x) * t
        val rect = RectF(
            mix(a.rect.left, b.rect.left),
            mix(a.rect.top, b.rect.top),
            mix(a.rect.right, b.rect.right),
            mix(a.rect.bottom, b.rect.bottom)
        )
        return Cut(rect, FloatArray(4) { mix(a.out[it], b.out[it]) }, FloatArray(4) { mix(a.teeth[it], b.teeth[it]) })
    }

    private fun applyCut(c: Cut) {
        shown = c
        val l = c.rect.left - c.out[0]
        val t = c.rect.top - c.out[1]
        val r = c.rect.right + c.out[2]
        val b = c.rect.bottom + c.out[3]
        val cx = c.rect.centerX()
        val cy = c.rect.centerY()
        val sharp = Path()
        side(sharp, l, r, cx, toothX, phaseX, c.teeth[1], false) { a, z -> a to t + z }   // top
        side(sharp, t, b, cy, toothY, phaseY, c.teeth[2], false) { a, z -> r - z to a }   // right
        side(sharp, l, r, cx, toothX, phaseX, c.teeth[3], true) { a, z -> a to b - z }    // bottom
        side(sharp, t, b, cy, toothY, phaseY, c.teeth[0], true) { a, z -> l + z to a }    // left
        sharp.close()
        cutout.reset()
        rounding.getFillPath(sharp, cutout)
        invalidate()
    }

    /**
     * One zig-zag side between [start] and [end] along its edge. The teeth are a repeating pattern laid from [middle]
     * ([tooth] wide, shifted by [phase] teeth, [deep] deep), cut off exactly at both ends, so a side that is growing
     * or shrinking shows more or less of the same pattern instead of re-spacing it. [point] turns a position along
     * the edge and an inward distance into x and y; [backwards] runs the side from [end] to [start].
     */
    private fun side(
        path: Path,
        start: Float,
        end: Float,
        middle: Float,
        tooth: Float,
        phase: Float,
        deep: Float,
        backwards: Boolean,
        point: (Float, Float) -> Pair<Float, Float>
    ) {
        // Inward distance at a position: 0 on the outer points, full depth half way between them.
        fun inward(a: Float): Float {
            val u = (a - middle) / tooth - phase
            val f = u - Math.floor(u.toDouble()).toFloat()
            return deep * (1f - Math.abs(2f * f - 1f))
        }
        val stops = ArrayList<Float>()
        stops += start
        // Every outer and inner point strictly inside the side
        var k = Math.floor(((start - middle) / tooth - phase) * 2.0).toInt() + 1
        while (true) {
            val a = middle + (k / 2f + phase) * tooth
            if (a >= end - 0.01f) {
                break
            }
            if (a > start + 0.01f) {
                stops += a
            }
            k++
        }
        stops += end
        if (backwards) {
            stops.reverse()
        }
        for (a in stops) {
            val (x, y) = point(a, inward(a))
            if (path.isEmpty) {
                path.moveTo(x, y)
            } else {
                path.lineTo(x, y)
            }
        }
    }

    // ------------------------------------------------------------ drawing

    override fun dispatchDraw(canvas: Canvas) {
        rimDrawn = false
        super.dispatchDraw(canvas)
        if (!rimDrawn) {
            drawRim(canvas)
        }
    }

    /** Pictures are clipped (see the class notes); the rim goes over them and under everything else. */
    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child is ImageView) {
            val save = canvas.save()
            canvas.clipPath(outline)
            if (child.id != R.id.photoFill) {
                canvas.clipPath(cutout)
            }
            val more = super.drawChild(canvas, child, drawingTime)
            canvas.restoreToCount(save)
            return more
        }
        if (!rimDrawn) {
            drawRim(canvas)
        }
        return super.drawChild(canvas, child, drawingTime)
    }

    private fun drawRim(canvas: Canvas) {
        rimDrawn = true
        canvas.drawPath(outline, lift)
        canvas.drawPath(outline, rim)
    }

    override fun onDetachedFromWindow() {
        slide?.cancel()
        super.onDetachedFromWindow()
    }
}
