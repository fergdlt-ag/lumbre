package app.lumbre

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import java.util.function.Consumer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The family around a fire. Embers while the radio rests, flames while it listens, a blaze with your voice. */
class FireView(c: Context) : View(c) {
    class Seat {
        @JvmField var id = 0L
        @JvmField var name = ""
        @JvmField var animal = 0
        @JvmField val signs = IntArray(Symbol.ALL) // 0 is not shown; the first two are numbers
        @JvmField var says = ""                    // the same for whoever cannot see them
        @JvmField var size = Bond.MEDIUM           // how much their animal has grown
        @JvmField var awake = false
        @JvmField var speaking = false
        @JvmField var chosen = false
        @JvmField var unproven = false
    }

    @JvmField val seats: MutableList<Seat> = ArrayList()
    @JvmField var title = ""
    @JvmField var detail = ""
    @JvmField var talking = false
    @JvmField var listening = false
    @JvmField var head = 0                               // and by the tribes above
    @JvmField var foot = 0                               // room taken by the controls below, in pixels
    @JvmField var onPick: Consumer<Long> = Consumer { }  // somebody was tapped
    @JvmField var onHold: Consumer<Long> = Consumer { }  // or held
    @JvmField var onPinch: Runnable? = null              // two fingers together: from further away
    private var fingers: ScaleGestureDetector? = null

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var sky: Shader? = null
    private var glow = 0f
    private var heat = 0f
    private var holding: Runnable? = null

    init {
        text.textAlign = Paint.Align.CENTER
    }

    @Suppress("DEPRECATION") // there is no other way to say it aloud at once
    fun show(title: String, detail: String) {
        val news = title != this.title
        this.title = title
        this.detail = detail
        val all = StringBuilder("$title. $detail")
        for (s in seats) if (s.says.isNotEmpty()) all.append(". ").append(s.says)
        contentDescription = all
        if (news) announceForAccessibility(title)
        invalidate()
    }

    private fun density() = resources.displayMetrics.density

    private fun fireX() = width / 2f

    private fun fireY() = height - foot - unit() * .12f

    private fun unit() = max(1f, min(width.toFloat(), (height - foot - head) * .74f))

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = sky()

    /** The invite button, missing messages and navigation bar all change the available space. */
    fun controls(height: Int) {
        if (foot == height) return
        foot = height
        sky()
        invalidate()
    }

    private fun sky() {
        val line = fireY() - unit() * .5f
        sky = LinearGradient(0f, 0f, 0f, line * 1.16f, intArrayOf(0xFF17405A.toInt(), 0xFF5B6B86.toInt(), 0xFFD98C6B.toInt(), 0xFFF4BE7E.toInt()),
            floatArrayOf(0f, .5f, .85f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val u = unit()
        val x = fireX()
        val y = fireY()
        val moving = ValueAnimator.areAnimatorsEnabled()
        val t = if (moving) (System.nanoTime() / 1_000_000L % 1_000_000) / 1000f else 0f
        val live = talking || seats.any { it.speaking }
        glow += ((if (talking) .35f + Voice.level * .65f else 0f) - glow) * .25f
        heat += ((if (listening || talking) 1 else 0) - heat) * (if (moving) .12f else 1f)
        val big = .42f + .58f * heat // embers or flames

        land(c, w, h, x, y, u)
        sit(c, u, t)
        logs(c, x, y, u)
        flame(c, x, y, u * (.215f + .05f * glow) * big, u * (.40f + .20f * glow) * big, 0xFFE4552B.toInt(), t, 0f)
        flame(c, x, y, u * (.155f + .04f * glow) * big, u * (.29f + .16f * glow) * big, 0xFFF99A2E.toInt(), t * 1.3f, 2f)
        flame(c, x, y, u * (.09f + .03f * glow) * big, u * (.17f + .11f * glow) * big, 0xFFFFE08A.toInt(), t * 1.7f, 4f)
        if (talking) sparks(c, x, y, u, t)
        words(c, w, h, u)

        if (live || glow > .01f || abs(heat - (if (listening) 1 else 0)) > .01f) postInvalidateOnAnimation()
        else if (moving && isShown) postInvalidateDelayed(if (listening) 80 else 160) // a calm fire needs few frames
    }

    private fun land(c: Canvas, w: Float, h: Float, x: Float, y: Float, u: Float) {
        p.shader = sky
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        val line = y - u * .5f
        p.color = 0xFF4A5468.toInt()
        path.rewind()
        path.moveTo(0f, line - u * .02f)
        path.cubicTo(w * .22f, line - u * .24f, w * .36f, line - u * .02f, w * .55f, line - u * .09f)
        path.cubicTo(w * .75f, line - u * .2f, w * .88f, line - u * .1f, w, line - u * .06f)
        path.lineTo(w, h)
        path.lineTo(0f, h)
        path.close()
        c.drawPath(path, p)
        p.color = 0xFF2F4A45.toInt()
        c.drawOval(-w * .5f, line, w * 1.5f, line + h * 1.4f, p)
        for (i in 12 downTo 1) { // firelight on the grass
            p.color = ((2 + 3 * heat + 7 * glow).toInt() shl 24) or 0xFFB347
            val r = u * (.05f * i + .06f * glow)
            c.drawOval(x - r * 1.15f, y - r * .62f, x + r * 1.15f, y + r * .62f, p)
        }
    }

    private fun size(n: Int) = min(.092f, .40f / n + .012f)

    private fun angle(i: Int, n: Int) = PI * (if (n == 1) .5 else .02 + .96 * i / (n - 1.0))

    private fun seatX(i: Int, n: Int) = fireX() - cos(angle(i, n)).toFloat() * unit() * .385f

    private fun seatY(i: Int, n: Int) = fireY() - unit() * .10f - sin(angle(i, n)).toFloat() * unit() * .58f

    /** Everybody around the fire. */
    private fun sit(c: Canvas, u: Float, t: Float) {
        val n = seats.size
        if (n == 0) return
        val all = size(n) * u
        text.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        text.textSize = max(all * .52f, 11 * density())
        for (i in 0 until n) {
            val s = seats[i]
            val sx = seatX(i, n)
            var sy = seatY(i, n)
            val r = all * GROWN[s.size]
            if (s.speaking) {
                sy -= abs(sin(t * 7)) * r * .16f
                p.color = 0x40FFE08A
                c.drawCircle(sx, sy, r * (1.45f + .5f * Voice.level), p)
            }
            if (s.chosen) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = r * .13f
                p.color = 0xFFFFE08A.toInt()
                c.drawCircle(sx, sy, r * 1.2f, p)
                p.style = Paint.Style.FILL
            }
            Animal.draw(c, p, sx, sy, r, s.animal, s.awake, if (s.speaking) Voice.level else 0f)
            if (s.unproven) { // an admin says that this is them, and we have not said so
                p.style = Paint.Style.STROKE
                p.strokeWidth = r * .11f
                p.color = 0xFFFFD08A.toInt()
                p.pathEffect = DashPathEffect(floatArrayOf(r * .3f, r * .24f), 0f)
                c.drawCircle(sx, sy, r * 1.24f, p)
                p.pathEffect = null
                p.style = Paint.Style.FILL
            }
            text.color = if (s.awake) CREAM else 0xB3FFF1D6.toInt()
            c.drawText(cut(s.name, u * (if (n > 6) .19f else .27f)), sx, sy + max(r, all) * (if (s.unproven) 1.24f else 1.02f) + text.textSize, text)
        }
        val size = text.textSize
        for (i in 0 until n) signs(c, seats[i], seatX(i, n), seatY(i, n) - all * 1.5f * max(1f, GROWN[seats[i].size]), all, n)
        text.textSize = size
    }

    /** A row of small signs above a head. When there are many of us only the most useful ones fit. */
    private fun signs(c: Canvas, s: Seat, over: Float, y: Float, r: Float, people: Int) {
        val most = if (people <= 5) Symbol.ALL else if (people <= 7) 3 else 2
        if (people > 7 && s.signs[Symbol.VOICE] > 0 && s.signs[Symbol.NOTE] > 0) { // room for one number only
            s.signs[Symbol.NOTE] += s.signs[Symbol.VOICE]
            s.signs[Symbol.VOICE] = 0
        }
        val g = max(r * .48f, 12 * density())
        text.textSize = g * .86f
        val shown = (0 until Symbol.ALL).filter { s.signs[it] > 0 }.take(most)
        if (shown.isEmpty()) return
        var wide = 0f
        for (k in shown) wide += room(s, k, g)
        val edge = g * .3f
        val half = wide / 2 + edge
        val tall = g * .68f
        val x = max(half + 4, min(width - half - 4, over))
        p.color = CREAM
        c.drawRect(x - half + tall, y - tall, x + half - tall, y + tall, p)
        c.drawCircle(x - half + tall, y, tall, p)
        c.drawCircle(x + half - tall, y, tall, p)
        var at = x - wide / 2
        for (k in shown) {
            val news = k <= Symbol.NOTE
            p.color = (if (news) 0xFFB3261E else 0xFF3A3640).toInt()
            Symbol.draw(c, p, k, at + g * .55f, y, g)
            if (news) {
                val number = number(s.signs[k])
                text.color = 0xFFB3261E.toInt()
                c.drawText(number, at + g * 1.08f + text.measureText(number) / 2, y + g * .31f, text)
            }
            at += room(s, k, g)
        }
    }

    private fun number(n: Int) = if (n > 99) "99+" else "$n"

    private fun room(s: Seat, k: Int, g: Float) = g * 1.1f + (if (k <= Symbol.NOTE) text.measureText(number(s.signs[k])) + g * .12f else 0f)

    private fun logs(c: Canvas, x: Float, y: Float, u: Float) {
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = u * .058f
        p.color = 0xFF5A3A2A.toInt()
        c.drawLine(x - u * .17f, y + u * .055f, x + u * .15f, y - u * .01f, p)
        p.color = 0xFF74492F.toInt()
        c.drawLine(x - u * .15f, y - u * .01f, x + u * .17f, y + u * .055f, p)
        p.style = Paint.Style.FILL
        p.color = 0xFFD9A47A.toInt()
        c.drawCircle(x + u * .17f, y + u * .055f, u * .019f, p)
        c.drawCircle(x - u * .17f, y + u * .055f, u * .019f, p)
    }

    /** One tongue of fire: round below, a swaying tip above. */
    private fun flame(c: Canvas, x: Float, y: Float, half: Float, tall: Float, color: Int, t: Float, shift: Float) {
        val sway = (sin(t * 2.1 + shift) + .5 * sin(t * 3.7 + shift)).toFloat() * half * .22f
        val top = y - tall * (1 + .04f * sin(t * 5 + shift))
        path.rewind()
        path.moveTo(x + sway, top)
        path.cubicTo(x + sway * .4f + half * .25f, y - tall * .62f, x + half * 1.08f, y - tall * .52f, x + half, y - half * .55f)
        path.cubicTo(x + half * .95f, y + half * .12f, x - half * .95f, y + half * .12f, x - half, y - half * .55f)
        path.cubicTo(x - half * 1.02f, y - tall * .42f, x - half * .5f, y - tall * .5f, x - half * .42f, y - tall * .7f)
        path.cubicTo(x - half * .2f, y - tall * .58f, x + sway - half * .15f, y - tall * .8f, x + sway, top)
        path.close()
        p.color = color
        c.drawPath(path, p)
    }

    private fun sparks(c: Canvas, x: Float, y: Float, u: Float, t: Float) {
        for (i in 0 until 9) {
            val life = (t * .7f + i * .37f) % 1
            p.color = ((255 * (1 - life)).toInt() shl 24) or 0xFFD27A
            c.drawCircle(x + sin(i * 2.4 + t).toFloat() * u * .16f, y - u * (.25f + .6f * life), u * .008f, p)
        }
    }

    private fun words(c: Canvas, w: Float, h: Float, u: Float) {
        text.color = CREAM
        text.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        text.textSize = u * .082f
        val room = w - 124 * density() // the button in the corner needs its place
        while (text.measureText(title) > room && text.textSize > u * .04f) text.textSize *= .94f
        val line = if (head == 0) h * .125f else head + u * .09f
        c.drawText(cut(title, room), w / 2, line, text)
        text.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        text.textSize = u * .042f
        c.drawText(cut(detail, w * .9f), w / 2, line + u * .08f, text)
    }

    private fun cut(s: String, room: Float): String {
        if (text.measureText(s) <= room) return s
        return s.substring(0, text.breakText(s, true, room - text.measureText("\u2026"), null)) + "\u2026"
    }

    // ---------------------------------------------------------------- touch

    private inner class Pinch : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var all = 1f

        override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
            all = 1f
            return true
        }

        override fun onScale(d: ScaleGestureDetector): Boolean {
            val before = all
            all *= d.scaleFactor
            if (before > .75f && all <= .75f) onPinch?.let { post(it) }
            return true
        }
    }

    /** Tap a face to open its conversation, hold it to choose several. */
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (onPinch != null) {
            val f = fingers ?: ScaleGestureDetector(context, Pinch()).also { fingers = it }
            f.onTouchEvent(e)
            if (e.pointerCount > 1) {
                letGo()
                return true
            }
        }
        val n = seats.size
        val i = (0 until n).firstOrNull { hypot(e.x - seatX(it, n), e.y - seatY(it, n)) <= (size(n) + .05f) * unit() }
        if (i == null) {
            letGo()
            return true
        }
        val id = seats[i].id
        val a = e.actionMasked
        if (a == MotionEvent.ACTION_DOWN) {
            val hold = Runnable {
                holding = null
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onHold.accept(id)
            }
            holding = hold
            postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
        } else if (a == MotionEvent.ACTION_CANCEL) letGo()
        else if (a == MotionEvent.ACTION_UP && letGo()) onPick.accept(id)
        return true
    }

    /** True if the finger was not there long enough to be holding. */
    private fun letGo(): Boolean {
        val was = holding ?: return false
        removeCallbacks(was)
        holding = null
        return true
    }

    companion object {
        const val CREAM = 0xFFFFF1D6.toInt()
        private val GROWN = floatArrayOf(.78f, 1f, 1.2f)
    }
}
