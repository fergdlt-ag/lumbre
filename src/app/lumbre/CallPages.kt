package app.lumbre

import android.Manifest
import android.media.AudioManager
import android.text.format.DateUtils
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The screen of a call: who it is, how it goes, and the few things one can do. It comes by itself when there is a call, and goes by itself when it is over. */
class CallPages(a: MainActivity) : Pages(a) {
    private class Views(val number: Long, val kind: Int, val says: TextView, val mute: Button?, val loud: Button?, val resume: Button?)

    private var open: Views? = null
    private var hidden = 0L                // the call that somebody has put aside, to look at something else
    private var wish: (() -> Unit)? = null // what was wanted when Android asked for permission
    private val clock = Runnable { a.refresh() }

    private fun phone() = Radio.on?.phone

    /** In a private conversation. */
    fun button(person: Int): View {
        val b = a.button(R.string.call_sign, false) {
            val r = Radio.on
            if (r != null) if (r.phone.busy) open() else allowed { r.phone.call(r.here, person) }
        }
        b.textSize = 22f
        b.setPadding(0, 0, 0, 0)
        b.contentDescription = a.getString(R.string.call)
        return b
    }

    /** Only when somebody wants to talk. */
    private fun allowed(what: () -> Unit) {
        if (a.allowed(Manifest.permission.RECORD_AUDIO)) return what()
        wish = what
        a.ask(Allow.CALL, R.string.why_call, Manifest.permission.RECORD_AUDIO)
    }

    override fun granted(what: Int) {
        if (what == Allow.CALL) wish?.invoke()
        wish = null
    }

    /** From the notification, or from the button. */
    fun open() {
        hidden = 0
        a.refresh()
    }

    /** Is the screen for a call now? Then it shows how it is. */
    fun comes(): Boolean {
        val p = phone()
        val c = p?.calls?.now
        if (p == null || c == null || c.state == Call.State.ENDED && open == null) {
            if (c != null) p.calls.dismiss()
            if (open != null) away(null)
            return false
        }
        if (c.number == hidden && !(c.state == Call.State.RINGING && !c.mine)) return false
        draw(p, c)
        return true
    }

    override fun back(): Boolean {
        if (open == null) return false
        val p = phone()
        val c = p?.calls?.now
        if (c == null || c.state == Call.State.ENDED) p?.calls?.dismiss()
        else if (c.mine || c.state != Call.State.RINGING) hidden = c.number
        else return true // somebody waits for an answer
        away(c)
        return true
    }

    /** To the conversation with them. */
    private fun away(c: Call?) {
        val who = c?.let { phone()?.person(it) }
        val camp = c?.let { Radio.on?.camp(it.peer.tribe) }
        leave()
        if (who != null && camp != null) a.messages(camp, who.id)
        else a.begin()
    }

    override fun leave() {
        if (open == null) return
        open = null
        a.window.decorView.removeCallbacks(clock)
        a.volumeControlStream = AudioManager.STREAM_MUSIC
    }

    // ---------------------------------------------------------------- what stands there

    private fun draw(p: Phone, c: Call) {
        val kind = if (c.state == Call.State.ENDED) OVER else if (c.state == Call.State.RINGING && !c.mine) COMES else GOES
        if (open?.number != c.number || open?.kind != kind) build(p, c, kind)
        val v = open!!
        v.says.text = says(p, c)
        v.mute?.setText(if (c.muted) R.string.call_unmute else R.string.call_mute)
        v.mute?.background = a.round(if (c.muted) FIRE else SOFT, 28)
        v.loud?.setText(if (p.loud) R.string.call_ear else R.string.call_loud)
        v.loud?.background = a.round(if (p.loud) FIRE else SOFT, 28)
        v.loud?.visibility = if (!p.loud || p.discreet()) View.VISIBLE else View.GONE // where there is no ear, nobody is offered one
        v.resume?.visibility = if (c.held) View.VISIBLE else View.GONE
        a.window.decorView.removeCallbacks(clock)
        if (c.state == Call.State.TALKING) a.window.decorView.postDelayed(clock, 1000)
    }

    private fun says(p: Phone, c: Call): String {
        val name = p.name(c)
        return when (c.state) {
            Call.State.CHECKING, Call.State.CALLING -> a.getString(R.string.call_calling)
            Call.State.RINGING -> a.getString(if (c.mine) R.string.call_rings else R.string.call_comes)
            Call.State.CONNECTING -> a.getString(R.string.call_connects)
            Call.State.RECONNECTING -> a.getString(R.string.call_again)
            Call.State.TALKING -> if (c.held) a.getString(R.string.call_waits)
                else DateUtils.formatElapsedTime((p.now() - c.since) / 1000) + "\n" + a.getString(if (p.straight()) R.string.call_straight else R.string.call_relay)
            Call.State.ENDED -> when (c.why) {
                Call.Why.NO_ANSWER -> a.getString(R.string.call_nobody)
                Call.Why.BUSY -> a.getString(R.string.call_busy, name)
                Call.Why.DECLINED -> a.getString(R.string.call_declined)
                Call.Why.LOST -> a.getString(if (Phone.mode(a) == Phone.STRAIGHT) R.string.call_no_way else R.string.call_lost)
                else -> a.getString(R.string.call_over)
            }
        }
    }

    private fun build(p: Phone, c: Call, kind: Int) {
        a.leaveAll()
        a.volumeControlStream = AudioManager.STREAM_VOICE_CALL
        val page = a.page()
        val face = ImageView(a)
        face.setImageBitmap(Animal.portrait(a.dp(140), p.person(c)?.animal ?: 0))
        face.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        page.addView(face, a.wide(40))
        val name = a.words(R.string.call, 30, true)
        name.text = p.name(c)
        page.addView(name, a.wide(16))
        val says = a.words(R.string.call_calling, 18, false)
        page.addView(says, a.wide(8))
        page.addView(View(a), LinearLayout.LayoutParams(Screen.FILL, 0, 1f))
        fun add(text: Int, color: Int, does: () -> Unit): Button {
            val b = a.button(text, false) { does() }
            b.minHeight = a.dp(68)
            b.background = a.round(color, 28)
            page.addView(b, a.wide(12))
            return b
        }
        var mute: Button? = null
        var loud: Button? = null
        var resume: Button? = null
        when (kind) {
            COMES -> {
                add(R.string.call_answer, GREEN) { allowed { p.answer(c.number) } }
                add(R.string.call_decline, RED) { p.calls.end(c.number) }
            }
            GOES -> {
                resume = add(R.string.call_resume, GREEN) { p.resume(c.number) }
                mute = add(R.string.call_mute, SOFT) { p.calls.mute(c.number, !c.muted) }
                loud = add(R.string.call_loud, SOFT) { p.loud(!p.loud) }
                add(R.string.call_end, RED) { p.calls.end(c.number) }
            }
            else -> {
                add(R.string.call_close, SOFT) { back() }
                page.postDelayed({ if (open?.number == c.number && open?.kind == OVER) back() }, 6000)
            }
        }
        open = Views(c.number, kind, says, mute, loud, resume)
    }

    private companion object {
        const val COMES = 0
        const val GOES = 1
        const val OVER = 2
        const val SOFT = 0x26FFF1D6
        const val GREEN = 0xFF2E7D4F.toInt()
        const val RED = 0xFFA8323A.toInt()
        const val FIRE = 0xFF9A5A1E.toInt()
    }
}
