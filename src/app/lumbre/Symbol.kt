package app.lumbre

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** The small signs above each face: what waits for you from them, and how they can be reached. */
object Symbol { // the most useful first
    const val VOICE = 0
    const val NOTE = 1
    const val EAR = 2
    const val BLUE = 3
    const val WIFI = 4
    const val NET = 5
    const val HUNGRY = 6
    const val STARVING = 7
    const val ALL = 8

    /** One sign, g wide and high, around x and y, in the colour that p has. */
    @JvmStatic
    fun draw(c: Canvas, p: Paint, kind: Int, x: Float, y: Float, g: Float) {
        c.save()
        c.translate(x, y)
        c.scale(g, g)
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = .1f
        val s = Path()
        when (kind) {
            VOICE -> { // a loudspeaker
                s.moveTo(-.42f, -.13f)
                s.lineTo(-.22f, -.13f)
                s.lineTo(.02f, -.36f)
                s.lineTo(.02f, .36f)
                s.lineTo(-.22f, .13f)
                s.lineTo(-.42f, .13f)
                s.close()
                p.style = Paint.Style.FILL
                c.drawPath(s, p)
                p.style = Paint.Style.STROKE
                c.drawArc(-.12f, -.17f, .22f, .17f, -55f, 110f, false, p)
                c.drawArc(-.24f, -.34f, .42f, .34f, -55f, 110f, false, p)
            }
            NOTE -> { // an envelope
                s.moveTo(-.4f, -.27f)
                s.lineTo(.4f, -.27f)
                s.lineTo(.4f, .27f)
                s.lineTo(-.4f, .27f)
                s.close()
                s.moveTo(-.38f, -.24f)
                s.lineTo(0f, .06f)
                s.lineTo(.38f, -.24f)
                c.drawPath(s, p)
            }
            EAR -> {
                s.moveTo(-.24f, -.1f)
                s.cubicTo(-.26f, -.54f, .32f, -.54f, .28f, -.08f)
                s.cubicTo(.26f, .12f, .06f, .14f, .06f, .3f)
                s.cubicTo(.04f, .5f, -.2f, .48f, -.2f, .28f)
                c.drawPath(s, p)
                s.rewind()
                s.moveTo(-.08f, -.08f)
                s.cubicTo(-.08f, -.3f, .13f, -.28f, .11f, -.09f)
                s.cubicTo(.1f, 0f, -.02f, .02f, -.03f, .1f)
                c.drawPath(s, p)
            }
            BLUE -> { // the rune of Bluetooth
                s.moveTo(-.2f, -.2f)
                s.lineTo(.2f, .2f)
                s.lineTo(0f, .42f)
                s.lineTo(0f, -.42f)
                s.lineTo(.2f, -.2f)
                s.lineTo(-.2f, .2f)
                c.drawPath(s, p)
            }
            WIFI -> {
                c.drawArc(-.44f, -.3f, .44f, .58f, 225f, 90f, false, p)
                c.drawArc(-.25f, -.09f, .25f, .41f, 225f, 90f, false, p)
                p.style = Paint.Style.FILL
                c.drawCircle(0f, .24f, .08f, p)
            }
            HUNGRY, STARVING -> { // a bowl, with something left in it or with nothing
                s.moveTo(-.42f, -.06f)
                s.lineTo(.42f, -.06f)
                s.cubicTo(.38f, .46f, -.38f, .46f, -.42f, -.06f)
                s.close()
                if (kind == HUNGRY) {
                    c.drawPath(s, p)
                    c.clipPath(s)
                    p.style = Paint.Style.FILL
                    c.drawRect(-.5f, .13f, .5f, .5f, p)
                } else {
                    p.color = 0xFFB3261E.toInt()
                    c.drawPath(s, p)
                    c.drawLine(0f, -.5f, 0f, -.34f, p) // !
                    c.drawPoint(0f, -.19f, p)
                }
            }
            else -> { // the world
                p.strokeWidth = .08f
                c.drawCircle(0f, 0f, .38f, p)
                c.drawOval(-.17f, -.38f, .17f, .38f, p)
                c.drawLine(-.38f, 0f, .38f, 0f, p)
            }
        }
        p.style = Paint.Style.FILL
        c.restore()
    }
}
