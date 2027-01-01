package app.lumbre

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** The shape of a walk, without any map: a map would have to be asked for, and so tell somebody where it was. Where something is missing, the line is broken. */
class TrackView(c: Context, private val points: List<IntArray>) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lines = FloatArray(0) // from where to where, two by two
    private var begin = FloatArray(0)
    private var end = FloatArray(0)

    /** Once for each size: twelve hours are twenty thousand points. */
    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        if (points.isEmpty()) return
        val xs = DoubleArray(points.size) { Globe.x(points[it][2] / 1e6) }
        val ys = DoubleArray(points.size) { Globe.y(points[it][1] / 1e6) }
        val (west, east) = Pair(xs.min(), xs.max())
        val (north, south) = Pair(ys.min(), ys.max())
        val side = 14 * resources.displayMetrics.density
        val least = 50 * Globe.metre(points[0][1] / 1e6) // a few steps do not fill the screen
        val scale = min((w - 2 * side) / max(least, east - west), (h - 2 * side) / max(least, south - north))
        val all = Array(points.size) { floatArrayOf((w / 2 + (xs[it] - (west + east) / 2) * scale).toFloat(), (h / 2 + (ys[it] - (north + south) / 2) * scale).toFloat()) }
        val some = ArrayList<FloatArray>()
        var last = 0 // steps smaller than a dot are not drawn one by one
        for (n in 1 until all.size) {
            val hole = points[n][0] - points[n - 1][0] > Effort.HOLE
            val stops = n == all.size - 1 || points[n + 1][0] - points[n][0] > Effort.HOLE
            if (hole) last = n
            else if (stops || hypot(all[n][0] - all[last][0], all[n][1] - all[last][1]) >= 1) {
                some.add(floatArrayOf(all[last][0], all[last][1], all[n][0], all[n][1]))
                last = n
            }
        }
        lines = FloatArray(some.size * 4) { some[it / 4][it % 4] }
        begin = all[0]
        end = all[all.size - 1]
    }

    override fun onDraw(c: Canvas) {
        if (begin.isEmpty()) return
        val d = resources.displayMetrics.density
        paint.strokeWidth = 4 * d
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Screen.FLAME
        c.drawLines(lines, paint)
        paint.color = FireView.CREAM
        c.drawCircle(begin[0], begin[1], 6 * d, paint)
        paint.color = 0xFFD9442B.toInt()
        c.drawCircle(end[0], end[1], 6 * d, paint)
    }
}
