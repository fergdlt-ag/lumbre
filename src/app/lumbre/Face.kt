package app.lumbre

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One conversation in the row above the messages: a face, a name, and how much waits there. The fire is everybody.
 *
 * @param animals nobody: the fire
 */
class Face(c: Context, private val name: String, private val animals: IntArray, here: Boolean, tap: View.OnClickListener?) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private var count = -1
    private var heard = false
    private var live = false
    private val dp = resources.displayMetrics.density

    init {
        text.textAlign = Paint.Align.CENTER
        isSelected = here
        isFocusable = true
        setOnClickListener(tap)
        show(0)
    }

    fun show(n: Int) {
        if (n == count) return
        count = n
        say()
    }

    /** A tribe: do we hear it, and is somebody speaking there? */
    fun mark(heard: Boolean, live: Boolean) {
        if (heard == this.heard && live == this.live) return
        this.heard = heard
        this.live = live
        say()
    }

    private fun say() {
        contentDescription = name + (if (count > 0) ". " + context.getString(R.string.unread_badge, count) else "") +
            (if (heard) ". " + context.getString(R.string.listening) else "") + (if (live) ". " + context.getString(R.string.talking) else "")
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((66 * dp).roundToInt(), (88 * dp).roundToInt())

    override fun onDraw(c: Canvas) {
        val x = width / 2f
        val y = 33 * dp
        val r = 27 * dp
        p.style = Paint.Style.FILL
        p.color = if (isSelected) 0xFFFFD08A.toInt() else 0x29FFF1D6
        c.drawCircle(x, y, r, p)
        if (animals.isEmpty()) fire(c, x, y, r)
        else if (animals.size == 1) Animal.draw(c, p, x, y + r * .1f, r * .6f, animals[0], true, 0f)
        else for (i in 0 until 2) Animal.draw(c, p, x + (i * 2 - 1) * r * .4f, y + r * .1f, r * .36f, animals[i], true, 0f)
        if (live) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = 3 * dp
            p.color = 0xFFFF7A3D.toInt()
            c.drawCircle(x, y, r + 2 * dp, p)
            p.style = Paint.Style.FILL
        }
        if (heard) {
            p.color = FireView.CREAM
            c.drawCircle(x - r * .75f, y + r * .75f, 9 * dp, p)
            p.color = 0xFF3A3640.toInt()
            Symbol.draw(c, p, Symbol.EAR, x - r * .75f, y + r * .75f, 13 * dp)
            p.style = Paint.Style.FILL
        }
        if (count > 0) {
            val n = if (count > 99) "99+" else "$count"
            text.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
            text.textSize = 13 * dp
            val half = max(11 * dp, text.measureText(n) / 2 + 5 * dp)
            val at = min(x + r * .75f, width - half)
            val up = 12 * dp
            p.color = 0xFFB3261E.toInt()
            c.drawCircle(at - half + 11 * dp, up, 11 * dp, p)
            c.drawCircle(at + half - 11 * dp, up, 11 * dp, p)
            c.drawRect(at - half + 11 * dp, up - 11 * dp, at + half - 11 * dp, up + 11 * dp, p)
            text.color = 0xFFFFFFFF.toInt()
            c.drawText(n, at, up + 4.6f * dp, text)
        }
        text.typeface = Typeface.create(if (isSelected) "sans-serif-black" else "sans-serif-medium", Typeface.NORMAL)
        text.textSize = min(14 * resources.configuration.fontScale, 18f) * dp
        text.color = if (isSelected) 0xFFFFD08A.toInt() else FireView.CREAM
        var s = name
        val room = width - 2 * dp
        while (text.measureText(s) > room && text.textSize > 11 * dp) text.textSize -= dp / 2
        if (text.measureText(s) > room) s = s.substring(0, text.breakText(s, true, room - text.measureText("\u2026"), null)) + "\u2026"
        c.drawText(s, x, 79 * dp, text)
    }

    private fun fire(c: Canvas, x: Float, y: Float, r: Float) {
        c.save()
        c.translate(x, y + r * .08f)
        c.scale(r * .62f, r * .62f)
        val s = Path()
        s.moveTo(.06f, -1f)
        s.cubicTo(.14f, -.5f, .72f, -.3f, .72f, .24f)
        s.cubicTo(.72f, 1.05f, -.72f, 1.05f, -.72f, .24f)
        s.cubicTo(-.72f, -.05f, -.55f, -.25f, -.4f, -.45f)
        s.cubicTo(-.3f, -.28f, -.2f, -.2f, -.1f, -.2f)
        s.cubicTo(.04f, -.42f, -.06f, -.7f, .06f, -1f)
        s.close()
        p.color = 0xFFE4552B.toInt()
        c.drawPath(s, p)
        s.rewind()
        s.moveTo(0f, -.12f)
        s.cubicTo(.08f, .12f, .36f, .2f, .36f, .46f)
        s.cubicTo(.36f, .92f, -.36f, .92f, -.36f, .46f)
        s.cubicTo(-.36f, .22f, -.06f, .16f, 0f, -.12f)
        s.close()
        p.color = 0xFFFFE08A.toInt()
        c.drawPath(s, p)
        c.restore()
    }
}
