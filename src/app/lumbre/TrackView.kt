package app.lumbre

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** The shape of a walk, without any map: a map would have to be asked for, and so tell somebody where it was. Where something is missing, the line is broken. */
class TrackView(c: Context, private val points: List<IntArray>) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        if (points.isEmpty()) return
        val d = resources.displayMetrics.density
        val xs = DoubleArray(points.size) { Globe.x(points[it][2] / 1e6) }
        val ys = DoubleArray(points.size) { Globe.y(points[it][1] / 1e6) }
        val west = xs.min()
        val north = ys.min()
        val side = 14 * d
        val least = 50 * Globe.metre(points[0][1] / 1e6) // a few steps do not fill the screen
        val scale = min((width - 2 * side) / max(least, xs.max() - west), (height - 2 * side) / max(least, ys.max() - north))
        fun x(n: Int) = (width / 2 + (xs[n] - (west + xs.max()) / 2) * scale).toFloat()
        fun y(n: Int) = (height / 2 + (ys[n] - (north + ys.max()) / 2) * scale).toFloat()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4 * d
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Screen.FLAME
        for (n in 1 until points.size) if (points[n][0] - points[n - 1][0] <= Effort.HOLE) c.drawLine(x(n - 1), y(n - 1), x(n), y(n), paint)
        paint.style = Paint.Style.FILL
        paint.color = FireView.CREAM
        c.drawCircle(x(0), y(0), 6 * d, paint)
        paint.color = 0xFFD9442B.toInt()
        c.drawCircle(x(points.size - 1), y(points.size - 1), 6 * d, paint)
    }
}
