package app.lumbre

import android.Manifest
import android.app.AlertDialog
import android.media.AudioManager
import android.os.Build

/** Talking with the button of a headset, on an outing: what it means, trying it, and switching it on for this trip. */
class BudsButton(private val a: MainActivity) {
    private var probe: AlertDialog? = null // while it is being tried

    fun stop() {
        probe?.dismiss()
    }

    /** Offers it, or ends it. */
    fun tapped(r: Radio, trip: Item) {
        val h = r.headset
        if (h != null) {
            h.close()
            return
        }
        if (r.hearth.outings.outing() !== trip || r.out() !== r.here) return
        AlertDialog.Builder(a).setTitle(R.string.buds)
            .setMessage(a.getString(R.string.buds_help, r.watchers(), Radio.moment(a, r.hearth.outings.walk(trip).due)))
            .setNegativeButton(R.string.later, null)
            .setNeutralButton(R.string.buds_test) { _, _ -> test() }
            .setPositiveButton(R.string.buds_arm) { _, _ -> arm(r, trip) }.show()
    }

    private fun test() {
        val dialog = AlertDialog.Builder(a).setTitle(R.string.buds_test)
            .setMessage(R.string.buds_test_help).setPositiveButton(android.R.string.ok, null).show()
        probe = dialog
        val session = Headset.probe(a, dialog)
        dialog.setOnDismissListener {
            session.release()
            probe = null
        }
    }

    private fun arm(r: Radio, trip: Item) {
        val device = Headset.find(a.getSystemService(AudioManager::class.java))
        if (device == null) {
            a.tell(R.string.buds_missing)
            return
        }
        if (!a.allowed(Manifest.permission.RECORD_AUDIO)) {
            a.ask(Allow.TALK, R.string.buds_mic, Manifest.permission.RECORD_AUDIO)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && !a.allowed(Manifest.permission.POST_NOTIFICATIONS)) {
            a.ask(Allow.NOTICES, R.string.buds_notice, Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (!r.arm(trip, device)) a.tell(R.string.buds_failed)
    }
}
