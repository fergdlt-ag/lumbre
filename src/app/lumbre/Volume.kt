package app.lumbre

import android.app.AlertDialog
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.widget.SeekBar

/** How loud Lumbre is, which is not how loud the phone is. And the volume keys, which also talk if one holds both. */
class Volume(a: MainActivity) : Pages(a) {
    private var knob: AlertDialog? = null
    private lateinit var level: SeekBar // on it
    private val gone = Runnable { knob?.dismiss() }

    private val keys = Chord()
    private val late = Runnable { does(keys.late()) }
    private var loudBefore = 0
    private var byKeys = false // we talk with them

    override fun pause() {
        keys.forget()
        byKeys = false
    }

    /** Whoever taps play wants to hear something. */
    fun audible() {
        if (Loud.get(a) == 0) show()
    }

    /** The volume of Lumbre, which is not that of the phone. */
    fun show() {
        if (knob != null) return
        level = SeekBar(a)
        level.max = Loud.MOST
        level.progress = Loud.get(a)
        level.setPadding(a.dp(28), a.dp(22), a.dp(28), a.dp(22))
        level.contentDescription = a.getString(R.string.loud)
        level.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, finger: Boolean) {
                Loud.set(a, v)
                hide(4000)
            }

            override fun onStartTrackingTouch(s: SeekBar) {}

            override fun onStopTrackingTouch(s: SeekBar) {
                Radio.on?.taste()
            }
        })
        val d = AlertDialog.Builder(a).setTitle(if (Loud.outside(a)) R.string.loud_ears else R.string.loud).setMessage(R.string.keys_help).setView(level).create()
        d.setOnKeyListener { _, code, e -> turn(code, e) }
        d.setOnDismissListener { knob = null }
        knob = d
        d.show()
        hide(6000)
    }

    private fun hide(ms: Long) {
        level.removeCallbacks(gone)
        level.postDelayed(gone, ms)
    }

    /** While Lumbre is on the screen, the volume keys move its own volume. Both held together talk, if we are listening. */
    fun turn(code: Int, e: KeyEvent): Boolean {
        val up = code == KeyEvent.KEYCODE_VOLUME_UP
        if (!up && code != KeyEvent.KEYCODE_VOLUME_DOWN || !a.sounds()) return false
        if (e.action == KeyEvent.ACTION_DOWN) {
            val again = e.repeatCount > 0
            if (!again) {
                a.window.decorView.removeCallbacks(late)
                a.window.decorView.postDelayed(late, Chord.WAIT)
            }
            val what = keys.press(up, again)
            if (what == Chord.NOTHING && !again) loudBefore = Loud.get(a)
            does(what)
        } else if (e.action == KeyEvent.ACTION_UP) does(keys.release(up))
        return true
    }

    private fun does(what: Int) {
        if (what == Chord.LOUDER || what == Chord.SOFTER) {
            Loud.set(a, Loud.get(a) + (if (what == Chord.LOUDER) 1 else -1))
            show()
            level.progress = Loud.get(a)
        } else if (what == Chord.TALK) {
            Loud.set(a, loudBefore) // the first finger may have moved it
            if (knob != null) {
                level.progress = loudBefore
                level.removeCallbacks(gone) // it stays while we talk: the keys belong to its window
            }
            val r = Radio.on
            if (r == null || r.hearth.me == 0 || a.playing()) return
            if (!r.listening) {
                a.toast(R.string.keys_listen)
                return
            }
            byKeys = true
            a.window.decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            a.hold(true)
        } else if (what == Chord.STOP && byKeys) {
            byKeys = false
            a.hold(false)
            if (knob != null) hide(1000)
        }
    }
}
