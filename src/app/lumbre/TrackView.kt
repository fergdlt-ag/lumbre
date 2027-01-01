package app.lumbre

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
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
    private var to: (IntArray) -> FloatArray = { FloatArray(2) } // a place on the map, as one on the screen
    var me: IntArray? = null      // latitude, longitude
    var shadow: IntArray? = null
    var names = arrayOf("", "", "") // me, my shadow, and both at once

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
        fun place(x: Double, y: Double) = floatArrayOf((w / 2 + (x - (west + east) / 2) * scale).toFloat(), (h / 2 + (y - (north + south) / 2) * scale).toFloat())
        to = { place(Globe.x(it[1] / 1e6), Globe.y(it[0] / 1e6)) }
        val all = Array(points.size) { place(xs[it], ys[it]) }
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
        arrow(c, d)
        val a = me?.let { to(it) }
        val b = shadow?.let { to(it) }
        val both = a != null && b != null && hypot(a[0] - b[0], a[1] - b[1]) < 16 * d
        if (b != null) { // a ring, and me a full dot: not only another colour
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3 * d
            paint.color = FireView.CREAM
            c.drawCircle(b[0], b[1], 11 * d, paint)
            paint.style = Paint.Style.FILL
            if (!both) name(c, b, names[1], d)
        }
        if (a != null) {
            paint.color = Screen.INK
            c.drawCircle(a[0], a[1], 9 * d, paint)
            paint.color = FireView.CREAM
            c.drawCircle(a[0], a[1], 7 * d, paint)
            name(c, a, names[if (both) 2 else 0], d)
        }
    }

    private fun name(c: Canvas, at: FloatArray, text: String, d: Float) {
        paint.textSize = 15 * d
        val wide = paint.measureText(text)
        val x = max(4 * d, min(width - wide - 4 * d, at[0] + (if (at[0] + 16 * d + wide > width) -16 * d - wide else 16 * d)))
        val y = max(16 * d, min(height - 5 * d, at[1] + 5 * d))
        paint.color = 0xCC17405A.toInt()
        c.drawRect(x - 3 * d, y - 14 * d, x + wide + 3 * d, y + 4 * d, paint)
        paint.color = FireView.CREAM
        c.drawText(text, x, y, paint)
    }

    /** Which way it goes: an arrow a little after the start. */
    private fun arrow(c: Canvas, d: Float) {
        var n = 0
        while (n + 4 <= lines.size && hypot(lines[n + 2] - begin[0], lines[n + 3] - begin[1]) < 26 * d) n += 4
        if (n + 4 > lines.size) return
        val x = lines[n + 2]
        val y = lines[n + 3]
        val long = hypot(x - begin[0], y - begin[1])
        val dx = (x - begin[0]) / long * 9 * d
        val dy = (y - begin[1]) / long * 9 * d
        val p = Path()
        p.moveTo(x + dx, y + dy)
        p.lineTo(x - dx - dy, y - dy + dx)
        p.lineTo(x - dx + dy, y - dy - dx)
        p.close()
        paint.color = FireView.CREAM
        c.drawPath(p, paint)
    }
}
