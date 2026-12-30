package app.lumbre

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The mountain seen from the side: how much is behind, and how much is still to climb. */
class ProfileView(c: Context) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var plan: Plan? = null
    private var at = -1

    fun show(p: Plan?, where: Int) {
        plan = p
        at = where
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val plan = plan ?: return
        val d = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()
        val side = 9 * d
        val peak = plan.top()
        val top = plan.high[peak].toInt()
        val low = plan.high.minOf { it.toInt() }
        val span = max(100, top - low).toDouble() // a walk by the sea is not a wall
        val all = plan.far[Plan.COUNT - 1]
        val x = FloatArray(Plan.COUNT) { (side + (w - 2 * side) * plan.far[it] / all).toFloat() }
        val y = FloatArray(Plan.COUNT) { (h - 5 * d - (h - 17 * d) * (plan.high[it] - low) / span).toFloat() }
        paint.style = Paint.Style.FILL
        hill(c, x, y, h, Plan.COUNT - 1, 0xFF47707C.toInt())
        if (at >= 1) hill(c, x, y, h, at, 0xFFF99A2E.toInt()) // over all of it, what is done
        if (at >= 0) {
            paint.color = FireView.CREAM
            c.drawCircle(x[at], y[at], 8 * d, paint)
            paint.color = 0xFFD9442B.toInt()
            c.drawCircle(x[at], y[at], 5.5f * d, paint)
        }
        paint.color = FireView.CREAM
        paint.textSize = 10 * d
        val says = "$top m"
        val wide = paint.measureText(says)
        if (at < 0 || abs(x[at] - x[peak]) > 30 * d) c.drawText(says, max(2 * d, min(w - wide - 2 * d, x[peak] - wide / 2)), 10 * d, paint)
    }

    private fun hill(c: Canvas, x: FloatArray, y: FloatArray, h: Float, last: Int, color: Int) {
        val hill = Path()
        hill.moveTo(x[0], h)
        for (n in 0..last) hill.lineTo(x[n], y[n])
        hill.lineTo(x[last], h)
        hill.close()
        paint.color = color
        c.drawPath(hill, paint)
    }
}
