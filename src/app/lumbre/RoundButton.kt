package app.lumbre

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import java.util.function.Consumer
import kotlin.math.min

/** The controls: an ear to listen, a big microphone to talk while held, and the small ones around them. */
class RoundButton(c: Context, private val kind: Int) : View(c) {
    class Back(c: Context, tap: View.OnClickListener?) : View(c) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            contentDescription = c.getString(R.string.navigate_back)
            setOnClickListener(tap)
            isFocusable = true
        }

        override fun onDraw(c: Canvas) {
            val u = min(width, height) / 48f
            ink.color = 0xFF17384A.toInt()
            c.drawCircle(24 * u, 24 * u, 21 * u, ink)
            ink.color = FireView.CREAM
            ink.strokeCap = Paint.Cap.ROUND
            ink.strokeWidth = 3 * u
            c.drawLine(13 * u, 24 * u, 35 * u, 24 * u, ink)
            c.drawLine(13 * u, 24 * u, 23 * u, 14 * u, ink)
            c.drawLine(13 * u, 24 * u, 23 * u, 34 * u, ink)
        }
    }

    class Badge(c: Context) : View(c) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private var count = -1
        @JvmField var label = ""

        init {
            ink.textAlign = Paint.Align.CENTER
            ink.isFakeBoldText = true
            show(0)
        }

        fun show(n: Int) {
            if (n == count) return
            count = n
            label = if (n > 99) "99+" else "$n"
            visibility = if (n > 0) VISIBLE else GONE
            contentDescription = context.getString(R.string.unread_badge, n)
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val x = width / 2f
            val y = height / 2f
            val r = min(x, y)
            ink.color = 0xFFB3261E.toInt()
            c.drawCircle(x, y, r, ink)
            ink.color = 0xFFFFFFFF.toInt()
            ink.textSize = r
            ink.textSize = r * min(1f, 1.55f * r / ink.measureText(label))
            c.drawText(label, x, y - (ink.ascent() + ink.descent()) / 2, ink)
        }
    }

    @JvmField var on = false
    @JvmField var onChange: Consumer<Boolean> = Consumer { }

    private val talk = kind == TALK
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
        isFocusable = true
    }

    fun show(on: Boolean, says: String?) {
        this.on = on
        contentDescription = says
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val r = min(x, y) * .8f
        p.style = Paint.Style.FILL
        if (talk && on) {
            p.color = 0x55FF8A6B
            c.drawCircle(x, y, r * (1.06f + .19f * Voice.level), p)
            postInvalidateOnAnimation()
        }
        val warm = talk || kind == SEND
        p.color = (if (talk && on) 0xFFFF4B38 else if (warm) 0xFFF4793A else if (on) 0xFFFFD08A else if (kind == CAMERA) 0xFF35586A else 0xFF3F5F68).toInt()
        c.drawCircle(x, y, r, p)
        c.save()
        c.translate(x, y)
        c.scale(r, r)
        p.color = (if (warm || on) 0xFF2B2230 else 0xFFFFF6E6).toInt()
        p.strokeWidth = .09f
        p.strokeCap = Paint.Cap.ROUND
        val s = Path()
        when (kind) {
            TALK -> { // microphone
                c.drawCircle(0f, -.3f, .17f, p)
                c.drawCircle(0f, -.04f, .17f, p)
                c.drawRect(-.17f, -.3f, .17f, -.04f, p)
                p.style = Paint.Style.STROKE
                c.drawArc(-.32f, -.36f, .32f, .28f, 0f, 180f, false, p)
                c.drawLine(0f, .28f, 0f, .46f, p)
                c.drawLine(-.17f, .46f, .17f, .46f, p)
            }
            CAMERA -> {
                c.drawRect(-.46f, -.24f, .46f, .34f, p)
                c.drawRect(-.18f, -.38f, .18f, -.2f, p)
                p.color = 0xFF35586A.toInt()
                c.drawCircle(0f, .05f, .2f, p)
            }
            EARS -> {
                Symbol.draw(c, p, Symbol.EAR, 0f, 0f, 1f)
                p.strokeWidth = .1f
                if (!on) c.drawLine(-.42f, .42f, .42f, -.42f, p)
            }
            MORE -> for (i in -1..1) c.drawCircle(0f, i * .36f, .1f, p)
            PLUS -> {
                c.drawLine(-.38f, 0f, .38f, 0f, p)
                c.drawLine(0f, -.38f, 0f, .38f, p)
            }
            SEND -> {
                s.moveTo(-.4f, -.42f)
                s.lineTo(.52f, 0f)
                s.lineTo(-.4f, .42f)
                s.lineTo(-.24f, 0f)
                s.close()
                c.drawPath(s, p)
            }
            else -> { // what has been said
                p.style = Paint.Style.STROKE
                s.moveTo(-.42f, -.36f)
                s.lineTo(.42f, -.36f)
                s.lineTo(.42f, .24f)
                s.lineTo(-.1f, .24f)
                s.lineTo(-.36f, .46f)
                s.lineTo(-.36f, .24f)
                s.lineTo(-.42f, .24f)
                s.close()
                c.drawPath(s, p)
                c.drawLine(-.22f, -.15f, .22f, -.15f, p)
                c.drawLine(-.22f, .04f, .08f, .04f, p)
            }
        }
        c.restore()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val a = e.actionMasked
        if (a == MotionEvent.ACTION_DOWN) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (talk) onChange.accept(true)
        } else if (a == MotionEvent.ACTION_UP) {
            if (talk) onChange.accept(false)
            else performClick()
        } else if (a == MotionEvent.ACTION_CANCEL && talk) onChange.accept(false)
        return true
    }

    /** With a screen reader or keyboard, one press starts and the next one stops. */
    override fun performClick(): Boolean {
        onChange.accept(!on)
        return true
    }

    companion object {
        const val EARS = 0
        const val TALK = 1
        const val CAMERA = 2
        const val CHAT = 3
        const val PLUS = 4
        const val SEND = 5
        const val MORE = 6
    }
}
