package app.lumbre

import android.app.NotificationManager
import android.content.Context
import android.content.Intent

/** The version of Google Play is renewed by Google Play, and Lumbre has no part in it: what an admin approves is for the version of GitHub. */
@Suppress("UNUSED_PARAMETER")
class Updates(a: MainActivity) {
    fun obey(what: String) = what == "review" || what == "update"

    fun ready() = false

    fun menu(h: Hearth?, items: MutableMap<String, Runnable>) {}

    fun ask(h: Hearth) = false

    companion object {
        const val NEWS = 0

        fun channels(c: Context, nm: NotificationManager) {}

        fun heard(c: Context, i: Intent) = false

        fun watch(r: Radio) {}
    }
}
