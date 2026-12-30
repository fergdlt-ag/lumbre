package app.lumbre

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** Eight little faces, drawn with circles and curves. Asleep when away, mouth moving with the voice. */
object Animal {
    private const val FOX = 0
    private const val BEAR = 1
    private const val RABBIT = 2
    private const val OWL = 3
    private const val CAT = 4
    private const val FROG = 5
    private const val PANDA = 6
    private const val PIG = 7
    const val COUNT = 8
    private const val DARK = 0xFF2B2230.toInt()
    private const val WHITE = 0xFFFFF6E6.toInt()

    //                                  fox         bear        rabbit      owl         cat         frog        panda       pig
    private val FUR = colors(0xFFE8743B, 0xFF9A6240, 0xFFD9CFC6, 0xFF8C7A9E, 0xFFF0B24A, 0xFF7DB65C, 0xFFFFF6E6, 0xFFF2A3A0)
    private val INNER = colors(0xFF2B2230, 0xFFD9A47A, 0xFFF2A3A0, 0xFF6B5B7D, 0xFFF7D9A0, 0xFF7DB65C, 0xFF2B2230, 0xFFDB7F80)
    private val FACE = colors(0xFFFFF6E6, 0xFFD9A47A, 0xFFFFF6E6, 0xFFFFE9C2, 0xFFFFE9C2, 0xFFBFDE9A, 0xFFFFF6E6, 0xFFE8888A)

    private fun colors(vararg all: Long) = IntArray(all.size) { all[it].toInt() }

    /** One of them, alone in a square. The rabbit is smaller there: its ears need the room. */
    fun portrait(side: Int, kind: Int): Bitmap {
        val b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val rabbit = kind == RABBIT
        draw(Canvas(b), Paint(Paint.ANTI_ALIAS_FLAG), side / 2f, side * (if (rabbit) .66f else .56f), side * (if (rabbit) .25f else .31f), kind, true, 0f)
        return b
    }

    /** @param mouth 0 closed to 1 wide open */
    @JvmStatic
    fun draw(c: Canvas, p: Paint, x: Float, y: Float, r: Float, who: Int, awake: Boolean, mouth: Float) {
        val kind = who.mod(COUNT)
        c.save()
        c.translate(x, y)
        c.scale(r, r) // from here on, the head is a circle of radius 1
        p.shader = null
        p.style = Paint.Style.FILL
        ear(c, p, kind, -1)
        ear(c, p, kind, 1)
        p.color = FUR[kind]
        c.drawOval(-1f, -.88f, 1f, .92f, p)
        p.color = FACE[kind]
        when (kind) {
            FOX -> for (s in -1..1 step 2) c.drawOval(s * .5f - .44f, .02f, s * .5f + .44f, .82f, p)
            BEAR, RABBIT, CAT, PANDA -> c.drawOval(-.42f, .1f, .42f, .74f, p)
            FROG -> c.drawOval(-.8f, .1f, .8f, .86f, p)
            PIG -> c.drawOval(-.38f, .06f, .38f, .56f, p)
        }
        eye(c, p, kind, -1, awake)
        eye(c, p, kind, 1, awake)
        nose(c, p, kind)
        if (kind != OWL) {
            val open = .05f + .24f * mouth
            val top = if (kind == PIG) .66f else .48f
            val wide = if (kind == FROG) .42f else .15f
            p.color = if (kind == PIG || kind == FROG || kind == FOX) DARK else 0xFF7A3540.toInt()
            c.drawOval(-wide - .06f * mouth, top, wide + .06f * mouth, top + open, p)
        }
        c.restore()
    }

    private fun ear(c: Canvas, p: Paint, kind: Int, s: Int) {
        c.save()
        c.scale(s.toFloat(), 1f)
        p.color = if (kind == PANDA) DARK else FUR[kind]
        if (kind == RABBIT) {
            c.rotate(10f)
            c.drawOval(.12f, -2.05f, .66f, -.4f, p)
            p.color = INNER[kind]
            c.drawOval(.26f, -1.85f, .52f, -.7f, p)
        } else if (kind == BEAR || kind == PANDA) {
            c.drawCircle(.72f, -.7f, .36f, p)
            p.color = INNER[kind]
            c.drawCircle(.72f, -.7f, .19f, p)
        } else if (kind == FROG) {
            c.drawCircle(.5f, -.74f, .4f, p)
        } else { // pointed: fox, owl, cat, pig
            val tip = if (kind == FOX) -1.4f else if (kind == CAT) -1.28f else -1.12f
            peak(c, p, .1f, -.8f, .8f, tip, .98f, -.25f)
            p.color = INNER[kind]
            peak(c, p, .36f, -.76f, .76f, tip + .22f, .86f, -.45f)
        }
        c.restore()
    }

    private fun peak(c: Canvas, p: Paint, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        val t = Path()
        t.moveTo(x1, y1)
        t.quadTo(x1 + (x2 - x1) * .45f, y2 + .12f, x2, y2)
        t.quadTo(x3 + .04f, y2 + .35f, x3, y3)
        t.close()
        c.drawPath(t, p)
    }

    private fun eye(c: Canvas, p: Paint, kind: Int, s: Int, awake: Boolean) {
        val x = s * (if (kind == FROG) .5f else if (kind == OWL) .4f else .42f)
        val y = if (kind == FROG) -.74f else if (kind == OWL) -.12f else -.08f
        if (kind == PANDA) {
            p.color = DARK
            c.drawOval(x - .27f, y - .22f, x + .27f, y + .32f, p)
        }
        if (kind == OWL || kind == FROG) {
            p.color = if (awake) WHITE else FACE[kind]
            c.drawCircle(x, y, if (kind == OWL) .36f else .27f, p)
        }
        val pale = kind == PANDA
        p.color = if (pale) WHITE else DARK
        if (awake) {
            val big = if (kind == OWL) .18f else .125f
            c.drawCircle(x, y, big, p)
            p.color = if (pale) DARK else WHITE
            c.drawCircle(x + .04f, y - .04f, big * .35f, p)
        } else { // a closed lid
            p.style = Paint.Style.STROKE
            p.strokeWidth = .07f
            c.drawArc(x - .16f, y - .14f, x + .16f, y + .12f, 20f, 140f, false, p)
            p.style = Paint.Style.FILL
        }
    }

    private fun nose(c: Canvas, p: Paint, kind: Int) {
        if (kind == OWL) {
            p.color = 0xFFF2A53B.toInt()
            peak(c, p, -.13f, .06f, 0f, .5f, .13f, .06f)
        } else if (kind == PIG) {
            p.color = 0xFFA84E55.toInt()
            c.drawOval(-.2f, .2f, -.06f, .42f, p)
            c.drawOval(.06f, .2f, .2f, .42f, p)
        } else if (kind == FROG) {
            p.color = 0xFF4F7D38.toInt()
            c.drawCircle(-.1f, .1f, .035f, p)
            c.drawCircle(.1f, .1f, .035f, p)
        } else {
            p.color = if (kind == RABBIT || kind == CAT) 0xFFD9707A.toInt() else DARK
            c.drawOval(-.13f, .2f, .13f, .39f, p)
        }
    }
}
