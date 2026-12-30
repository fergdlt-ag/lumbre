package app.lumbre

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import java.util.function.Consumer
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** The valley where all our tribes have their fire. A little bigger, those where we talk more, if we want it counted. */
class TribeMap(c: Context, enter: Consumer<Int>) : FrameLayout(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hills = Path()
    private var weights = FloatArray(0)
    private var entered = false
    private val fingers = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var all = 1f

        override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
            all = 1f
            return true
        }

        override fun onScale(d: ScaleGestureDetector): Boolean {
            all *= d.scaleFactor
            if (all < 1.3f || entered) return true
            val best = (0 until childCount).minByOrNull { hypot(atX(it) - d.focusX, atY(it) - d.focusY) } ?: return true
            entered = true
            enter.accept(best)
            return true
        }
    })

    init {
        setWillNotDraw(false)
    }

    /** One face for each, and how much we talk there: from 0 to 1. */
    fun show(faces: List<Face>, weights: FloatArray) {
        this.weights = weights
        removeAllViews()
        for (f in faces) addView(f)
    }

    /** Spread the fingers over a tribe, and we are there. */
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        fingers.onTouchEvent(e)
        return e.pointerCount > 1
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        fingers.onTouchEvent(e)
        return true
    }

    /** From near to far, to one side and to the other: always the same place for the same one. */
    private fun atX(i: Int): Float {
        val rows = (childCount + 1) / 2
        val alone = childCount % 2 == 1 && i == childCount - 1
        return width * (if (alone) .5f else (if (i % 2 == 0) .3f else .7f) + (if (i / 2 % 2 == 0) -.04f else .04f) * min(1, rows - 1))
    }

    private fun atY(i: Int): Float {
        val rows = (childCount + 1) / 2
        val top = height * .3f
        val bottom = height * .86f
        return bottom - (bottom - top) * (i / 2 + .5f) / rows
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val size = 1 + MORE * (if (i < weights.size) weights[i] else 0f)
            v.scaleX = size
            v.scaleY = size
            val w = v.measuredWidth / 2f
            val h = v.measuredHeight / 2f
            v.layout((atX(i) - w).roundToInt(), (atY(i) - h).roundToInt(), (atX(i) + w).roundToInt(), (atY(i) + h).roundToInt())
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        p.shader = LinearGradient(0f, 0f, 0f, h * .3f, 0xFF17405A.toInt(), 0xFFD98C6B.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        val colors = longArrayOf(0xFF4A5468, 0xFF3A5454, 0xFF2F4A45)
        for (n in 0 until 3) {
            val line = h * (.2f + .06f * n)
            hills.rewind()
            hills.moveTo(0f, line)
            hills.cubicTo(w * (.2f + .1f * n), line - h * .09f, w * .4f, line + h * .03f, w * .6f, line - h * .04f)
            hills.cubicTo(w * .8f, line - h * .1f, w * .9f, line, w, line - h * .02f)
            hills.lineTo(w, h)
            hills.lineTo(0f, h)
            hills.close()
            p.color = colors[n].toInt()
            c.drawPath(hills, p)
        }
        p.color = 0x0AFFB347
        for (i in 0 until childCount) for (k in 5 downTo 1) { // the light of each fire on the grass
            val r = getChildAt(i).measuredWidth * (.45f + .16f * k) * getChildAt(i).scaleX
            c.drawOval(atX(i) - r, atY(i) - r * .7f, atX(i) + r, atY(i) + r * .7f, p)
        }
    }

    companion object {
        const val MORE = .4f // the biggest is this much bigger than the smallest
    }
}
