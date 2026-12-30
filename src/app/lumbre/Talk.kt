package app.lumbre

import android.widget.TextView
import java.util.function.Consumer

/** The large button to talk, and the words under it: who will hear us, or who is speaking. */
class Talk(private val a: MainActivity, private val says: TextView) {
    val button = RoundButton(a, RoundButton.TALK)

    init {
        button.onChange = Consumer { a.hold(it) }
    }

    fun draw(r: Radio?) {
        val talking = r != null && r.recording
        val to = if (a.chosen.isNotEmpty()) a.getString(R.string.hold_to, a.names(a.chosen))
            else if (r != null && TribePages.many()) a.getString(R.string.hold_tribe, r.here.name()) else a.getString(R.string.hold)
        button.show(talking, if (talking) a.getString(R.string.talking) else to)
        says.text = if (talking) a.getString(R.string.release) else (if (a.inChat()) speaker(r) else null) ?: to
    }

    /** At the fire one sees it on their face. */
    private fun speaker(r: Radio?): String? {
        val voice = r?.speaking ?: return null
        val now = voice.item
        if (now == null || r.ours(voice)) return null
        return a.getString(if (now.family) R.string.speaks else R.string.speaks_private, r.called(voice))
    }
}
