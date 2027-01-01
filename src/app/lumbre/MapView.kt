package app.lumbre

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.util.Locale
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/** The map, with the way somebody has walked, where they go and where they end. In a bubble it stays still; as large as the screen it moves. */
class MapView(c: Context, private val still: Boolean) : View(c) {
    fun interface Tap {
        fun at(lat: Int, lon: Int)
    }

    /** Somebody else who is out there. */
    class Mate {
        @JvmField var name = ""
        @JvmField var animal = 0
        @JvmField var awake = false               // heard of lately
        @JvmField var at = IntArray(2)
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tiles = Tiles.of(c)
    private val d = resources.displayMetrics.density
    private var route = Route(0, 0)
    @JvmField var goal: IntArray? = null          // latitude and longitude, in millionths of a degree
    @JvmField var end: IntArray? = null
    @JvmField var near = 0                        // so many metres around the goal count as there
    @JvmField var tap: Tap? = null                // null: only to look at
    @JvmField var spots: List<Spot> = ArrayList()
    @JvmField var mates: List<Mate> = ArrayList()
    @JvmField var follow = false                  // we stay in the middle, until a finger moves the map
    @JvmField var let = Runnable { }              // and then somebody is told
    private var here: IntArray? = null            // us, now
    private var look = Float.NaN
    private var midX = Globe.x(-3.7)              // what is in the middle: all of Spain
    private var midY = Globe.y(40.2)
    private var zoom = Globe.LOW.toDouble()
    private var placed = false

    private val pinch = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean {
            zoom(g.scaleFactor.toDouble(), g.focusX, g.focusY)
            return true
        }
    })

    private val finger = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            follow = false
            let.run()
            midX += dx / world()
            midY += dy / world()
            moved()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            zoom(2.0, e.x, e.y)
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            tap?.at(Spot.millionths(Globe.lat(midY + (e.y - height / 2f) / world())), Spot.millionths(Globe.lon(midX + (e.x - width / 2f) / world())))
            return true
        }
    })

    init {
        if (Locale.getDefault().country == "CH") {
            midX = Globe.x(8.2)
            midY = Globe.y(46.8)
            zoom = 7.0
        }
    }

    /** The width of the whole world, in pixels. */
    private fun world() = 256 * d * 2.0.pow(zoom)

    private fun zoom(by: Double, atX: Float, atY: Float) {
        val before = world()
        zoom = max(3.0, min(Globe.HIGH.toDouble(), zoom + ln(by) / ln(2.0)))
        val move = 1 / before - 1 / world() // what is under the fingers stays there
        midX += (atX - width / 2f) * move
        midY += (atY - height / 2f) * move
        moved()
    }

    private fun moved() {
        placed = true
        midX = max(0.0, min(1.0, midX))
        midY = max(0.0, min(1.0, midY))
        invalidate()
    }

    /** We are here, and look that way. */
    fun stand(at: IntArray?, way: Float) {
        here = at
        look = way
        if (follow && at != null) {
            if (!placed || zoom < 13) zoom = 15.5
            midX = Globe.x(at[1] / 1e6)
            midY = Globe.y(at[0] / 1e6)
            placed = true
        }
        invalidate()
    }

    fun show(r: Route) {
        route = r
        goal = r.goal
        end = r.end
        invalidate()
    }

    /** Everything again, as large as it fits. */
    fun whole(plan: Plan?) {
        route.plan = plan
        placed = false
        invalidate()
    }

    /** The default country view says nothing about where the person is. */
    fun searchCenter(): IntArray? = if (!placed && route.plan == null && goal == null && end == null) null
        else intArrayOf(Spot.millionths(Globe.lat(midY)), Spot.millionths(Globe.lon(midX)))

    fun go(lat: Double, lon: Double, zoom: Double) {
        midX = Globe.x(lon)
        midY = Globe.y(lat)
        this.zoom = zoom
        moved()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (still) return super.onTouchEvent(e)
        parent.requestDisallowInterceptTouchEvent(true)
        pinch.onTouchEvent(e)
        finger.onTouchEvent(e)
        return true
    }

    /** Everything there is, as large as it fits. */
    private fun fit() {
        val all = ArrayList(route.points.values)
        route.plan?.let { all.addAll(it.points) }
        goal?.let { all.add(it) }
        end?.let { all.add(it) }
        if (all.isEmpty()) return
        var west = 1.0
        var east = 0.0
        var north = 1.0
        var south = 0.0
        for (p in all) {
            west = min(west, Globe.x(p[1] / 1e6))
            east = max(east, Globe.x(p[1] / 1e6))
            north = min(north, Globe.y(p[0] / 1e6))
            south = max(south, Globe.y(p[0] / 1e6))
        }
        midX = (west + east) / 2
        midY = (north + south) / 2
        val wide = max(1e-7, east - west)
        val high = max(1e-7, south - north)
        val world = min(max(40 * d, width - 48 * d) / wide, max(40 * d, height - 64 * d) / high)
        zoom = max(3.0, min(15.0, ln(world / (256 * d)) / ln(2.0)))
    }

    private fun leftOf(p: IntArray) = (width / 2f + (Globe.x(p[1] / 1e6) - midX) * world()).toFloat()

    private fun topOf(p: IntArray) = (height / 2f + (Globe.y(p[0] / 1e6) - midY) * world()).toFloat()

    override fun onDraw(c: Canvas) {
        if (width == 0 || height == 0) return
        if (!placed) fit()
        val w = width.toFloat()
        val h = height.toFloat()
        val edge = Path()
        edge.addRoundRect(RectF(0f, 0f, w, h), 14 * d, 14 * d, Path.Direction.CW)
        c.save()
        c.clipPath(edge)
        c.drawColor(0xFFDDE3D3.toInt())
        ground(c, w, h)

        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        route.plan?.let { line(c, it.points.asList(), 0xFFFFFFFF.toInt(), 6f, 0xFF2B5FC4.toInt(), 3f) }
        val walked = route.points.values
        line(c, walked, FireView.CREAM, 7f, 0xFFE0561F.toInt(), 4f)
        paint.style = Paint.Style.FILL
        spots(c, w, h)
        val now = here
        walked.firstOrNull()?.let { dot(c, it, 0xFF17384A.toInt(), 5) }
        end?.let { pin(c, it, 0xFF17384A.toInt(), false) }
        goal?.let {
            if (near > 0) {
                paint.color = 0x55D9442B
                c.drawCircle(leftOf(it), topOf(it), (near * Globe.metre(it[0] / 1e6) * world()).toFloat(), paint)
            }
            pin(c, it, 0xFFD9442B.toInt(), true)
        }
        if (now == null) walked.lastOrNull()?.let { dot(c, it, 0xFFF99A2E.toInt(), 8) }
        for (m in mates) {
            val x = leftOf(m.at)
            val y = topOf(m.at)
            paint.color = FireView.CREAM
            c.drawCircle(x, y, 19 * d, paint)
            Animal.draw(c, paint, x, y + d, 12 * d, m.animal, m.awake, 0f)
            name(c, m.name, x, y + 32 * d)
        }
        if (now != null) us(c, now)

        val metre = Globe.metre(Globe.lat(midY)) * world()
        var bar = 1.0
        var ten = 1.0
        while (ten < 1e7) {
            for (r in intArrayOf(1, 2, 5)) if (r * ten * metre <= w / 4) bar = r * ten
            ten *= 10
        }
        paint.textSize = 11 * d
        label(c, if (bar >= 1000) "${(bar / 1000).roundToLong()} km" else "${bar.roundToLong()} m", 10 * d, h - 14 * d)
        paint.strokeWidth = 2 * d
        c.drawLine(10 * d, h - 9 * d, (10 * d + bar * metre).toFloat(), h - 9 * d, paint)
        val by = if (Globe.swiss(Globe.lat(midY), Globe.lon(midX))) "\u00a9 swisstopo" else "\u00a9 IGN, CC BY 4.0"
        paint.textSize = 9 * d
        label(c, by, w - paint.measureText(by) - 8 * d, h - 8 * d)
        c.restore()
    }

    /** A line of two colours, the wider one below. */
    private fun line(c: Canvas, points: Collection<IntArray>, below: Int, wide: Float, above: Int, narrow: Float) {
        val way = Path()
        for ((n, p) in points.withIndex()) {
            if (n == 0) way.moveTo(leftOf(p), topOf(p))
            way.lineTo(leftOf(p), topOf(p))
        }
        paint.style = Paint.Style.STROKE
        paint.color = below
        paint.strokeWidth = wide * d
        c.drawPath(way, paint)
        paint.color = above
        paint.strokeWidth = narrow * d
        c.drawPath(way, paint)
    }

    private fun ground(c: Canvas, w: Float, h: Float) {
        val z = max(Globe.LOW.toDouble(), min(Globe.HIGH.toDouble(), floor(zoom + .8))).toInt()
        val n = 1 shl z
        val side = world() / n
        val left = w / 2 - midX * world()
        val top = h / 2 - midY * world()
        val x0 = max(0.0, floor(-left / side)).toInt()
        val x1 = min(n - 1.0, floor((w - left) / side)).toInt()
        val y0 = max(0.0, floor(-top / side)).toInt()
        val y1 = min(n - 1.0, floor((h - top) / side)).toInt()
        if ((x1 - x0 + 1).toLong() * (y1 - y0 + 1) > 200) return // from too far away
        for (i in x0..x1) for (j in y0..y1) {
            val to = RectF((left + i * side).toFloat(), (top + j * side).toFloat(), (left + (i + 1) * side).toFloat() + .5f, (top + (j + 1) * side).toFloat() + .5f)
            var b = tiles.get(Globe.tile(z, i, j), this)
            var part: Rect? = null
            var up = 1
            while (b == null && up <= 5 && z - up >= Globe.LOW) { // meanwhile, a piece of a wider one
                b = tiles.get(Globe.tile(z - up, i shr up, j shr up), null)
                if (b != null) {
                    val s = max(1, b.width shr up)
                    val x = (i and (1 shl up) - 1) * s
                    val y = (j and (1 shl up) - 1) * s
                    part = Rect(x, y, x + s, y + s)
                }
                up++
            }
            if (b != null) c.drawBitmap(b, part, to, paint)
        }
    }

    /** What there is on the mountain. From far away only the peaks, and the names when we come closer. */
    private fun spots(c: Canvas, w: Float, h: Float) {
        if (still || zoom < 11.5) return
        val taken = ArrayList<RectF>()
        val r = 10 * d
        var drawn = 0
        for (kind in intArrayOf(Spot.HUT, Spot.WATER, Spot.PEAK, Spot.PASS)) for (s in spots) { // the most useful first
            if (s.kind != kind || kind != Spot.PEAK && kind != Spot.HUT && zoom < 12.5) continue
            val x = leftOf(s.at())
            val y = topOf(s.at())
            if (x < -r || y < -r || x > w + r || y > h + r) continue
            val place = RectF(x - r, y - r, x + r, y + r)
            if (taken.any { RectF.intersects(it, place) } || drawn++ > 120) continue
            taken.add(place)
            sign(c, kind, x, y, r)
            if (zoom < 13.5) continue
            paint.textSize = 11 * d
            val half = paint.measureText(s.name) / 2
            val words = RectF(x - half, y + r, x + half, y + r + 14 * d)
            if (taken.any { it !== place && RectF.intersects(it, words) }) continue
            taken.add(words)
            name(c, s.name, x, y + r + 11 * d)
        }
        paint.style = Paint.Style.FILL
    }

    private fun sign(c: Canvas, kind: Int, x: Float, y: Float, r: Float) {
        paint.style = Paint.Style.FILL
        paint.color = FireView.CREAM
        c.drawCircle(x, y, r, paint)
        paint.color = longArrayOf(0xFF7A4B2A, 0xFF5A6470, 0xFFB3261E, 0xFF1F6FD0)[kind].toInt()
        val s = Path()
        when (kind) {
            Spot.PEAK -> {
                s.moveTo(x - r * .68f, y + r * .45f)
                s.lineTo(x, y - r * .62f)
                s.lineTo(x + r * .68f, y + r * .45f)
            }
            Spot.HUT -> {
                s.moveTo(x - r * .68f, y - r * .02f)
                s.lineTo(x, y - r * .66f)
                s.lineTo(x + r * .68f, y - r * .02f)
                c.drawRect(x - r * .44f, y - r * .04f, x + r * .44f, y + r * .5f, paint)
            }
            Spot.WATER -> {
                s.moveTo(x, y - r * .72f)
                s.cubicTo(x + r * .3f, y - r * .2f, x + r * .5f, y, x + r * .5f, y + r * .2f)
                s.cubicTo(x + r * .5f, y + r * .8f, x - r * .5f, y + r * .8f, x - r * .5f, y + r * .2f)
                s.cubicTo(x - r * .5f, y, x - r * .3f, y - r * .2f, x, y - r * .72f)
            }
            else -> { // a pass: the low place between two high ones
                s.moveTo(x - r * .7f, y - r * .4f)
                s.quadTo(x, y + r * .5f, x + r * .7f, y - r * .4f)
                s.lineTo(x + r * .7f, y + r * .3f)
                s.lineTo(x - r * .7f, y + r * .3f)
            }
        }
        s.close()
        c.drawPath(s, paint)
    }

    private fun name(c: Canvas, s: String, x: Float, low: Float) {
        paint.textSize = 11 * d
        paint.textAlign = Paint.Align.CENTER
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3 * d
        paint.color = FireView.CREAM
        c.drawText(s, x, low, paint)
        paint.style = Paint.Style.FILL
        paint.color = INK
        c.drawText(s, x, low, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    /** An arrow, and what we have in front of us. */
    private fun us(c: Canvas, at: IntArray) {
        val x = leftOf(at)
        val y = topOf(at)
        val far = 110 * d
        paint.style = Paint.Style.FILL
        if (look.isNaN()) {
            dot(c, at, 0xFF1F6FD0.toInt(), 9)
            return
        }
        paint.color = 0xFF000000.toInt()
        paint.shader = RadialGradient(x, y, far, 0x881F6FD0.toInt(), 0x001F6FD0, Shader.TileMode.CLAMP)
        c.drawArc(x - far, y - far, x + far, y + far, look - 90 - 30, 60f, true, paint)
        paint.shader = null
        c.save()
        c.rotate(look, x, y)
        arrow(c, x, y, 17 * d, FireView.CREAM)
        arrow(c, x, y, 13 * d, 0xFF1F6FD0.toInt())
        c.restore()
    }

    private fun arrow(c: Canvas, x: Float, y: Float, r: Float, colour: Int) {
        paint.color = colour
        val s = Path()
        s.moveTo(x, y - r)
        s.lineTo(x + r * .75f, y + r * .8f)
        s.lineTo(x, y + r * .4f)
        s.lineTo(x - r * .75f, y + r * .8f)
        s.close()
        c.drawPath(s, paint)
    }

    private fun dot(c: Canvas, p: IntArray, colour: Int, size: Int) {
        paint.color = FireView.CREAM
        c.drawCircle(leftOf(p), topOf(p), (size + 3) * d, paint)
        paint.color = colour
        c.drawCircle(leftOf(p), topOf(p), size * d, paint)
    }

    /** A flag for where they go, a house for where they end. */
    private fun pin(c: Canvas, p: IntArray, colour: Int, flag: Boolean) {
        val x = leftOf(p)
        val y = topOf(p)
        paint.color = colour
        val drop = Path()
        drop.moveTo(x, y)
        drop.lineTo(x - 9 * d, y - 16 * d)
        drop.lineTo(x + 9 * d, y - 16 * d)
        drop.close()
        c.drawPath(drop, paint)
        c.drawCircle(x, y - 22 * d, 13 * d, paint)
        paint.color = FireView.CREAM
        val s = Path()
        if (flag) {
            c.drawRect(x - 5 * d, y - 29 * d, x - 3.4f * d, y - 14 * d, paint)
            s.moveTo(x - 3.4f * d, y - 29 * d)
            s.lineTo(x + 7 * d, y - 25 * d)
            s.lineTo(x - 3.4f * d, y - 21 * d)
        } else {
            s.moveTo(x - 8 * d, y - 22 * d)
            s.lineTo(x, y - 30 * d)
            s.lineTo(x + 8 * d, y - 22 * d)
            c.drawRect(x - 5 * d, y - 22 * d, x + 5 * d, y - 15 * d, paint)
        }
        s.close()
        c.drawPath(s, paint)
    }

    private fun label(c: Canvas, text: String, at: Float, low: Float) {
        paint.color = 0xCCFFF1D6.toInt()
        c.drawRect(at - 3 * d, low - paint.textSize, at + paint.measureText(text) + 3 * d, low + 3 * d, paint)
        paint.color = INK
        c.drawText(text, at, low, paint)
    }

    private companion object {
        const val INK = 0xFF2B2230.toInt()
    }
}
