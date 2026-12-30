package app.lumbre

import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.io.IOException
import kotlin.math.abs

/**
 * How the version of GitHub renews itself: an admin tries it and approves it, and the others install exactly that file.
 * This is a part that can be taken out. The version of Google Play has another Updates, which does nothing.
 */
class Updates(private val a: MainActivity) {
    /** A notification was tapped. True if it was one of ours. */
    fun obey(what: String): Boolean {
        if (what == "review") {
            if (Radio.on?.hearth?.admin() == true) review()
        } else if (what == "update") pending()?.let { update(it) }
        else return false
        return true
    }

    /** Is there one that we can have? */
    fun ready() = pending() != null

    fun menu(h: Hearth?, items: MutableMap<String, Runnable>) {
        val ready = pending()
        if (ready != null) items[a.getString(R.string.up_now, ready.version)] = Runnable { update(ready) }
        if (h != null && h.admin()) items[a.getString(R.string.guard)] = Runnable { review() }
    }

    /** What is waiting about a new version. True if it has the screen now. */
    fun ask(h: Hearth): Boolean {
        val here = Vault.version(a)
        if (a.prefs.getBoolean("resume", false) && a.packageManager.canRequestPackageInstalls()) { // back from Android's settings
            a.prefs.edit().remove("resume").apply()
            val next = pending()
            val version = a.prefs.getInt("resume.version", 0)
            if (next != null) update(next)
            else if (h.admin() && version > here) tryFirst(version) // where we were
            else if (h.admin()) review()
            return true
        }
        val trying = a.prefs.getInt("trying", 0)
        if (trying > here && !Update.asking) {
            notInstalled(h, trying)
            return true
        }
        if (trying == here) { // it has just been installed, and it works
            a.prefs.edit().remove("trying").apply()
            if (h.admin()) {
                review()
                return true
            }
        }
        val ready = pending()
        val now = System.currentTimeMillis()
        if (ready == null || abs(now - a.prefs.getLong("offered", 0)) <= Keys.DAY) return false
        a.prefs.edit().putLong("offered", now).apply()
        AlertDialog.Builder(a).setTitle(a.getString(R.string.up_now, ready.version)).setMessage(R.string.up_ready)
            .setNegativeButton(R.string.later, null).setPositiveButton(R.string.up_yes) { _, _ -> update(ready) }.show()
        return true
    }

    /** Android has not put the new version in place. It often says nothing, so we do. */
    private fun notInstalled(h: Hearth, version: Int) {
        val why = a.prefs.getString("why", null) ?: ""
        a.prefs.edit().remove("trying").remove("why").apply()
        val d = AlertDialog.Builder(a).setTitle(a.getString(R.string.up_not, version)).setMessage(a.getString(R.string.up_not_help, Vault.version(a)) +
            (if ("samsung".equals(Build.MANUFACTURER, ignoreCase = true)) "\n\n" + a.getString(R.string.up_samsung) else "") + (if (why.isEmpty()) "" else "\n\n$why"))
            .setNegativeButton(R.string.later, null).setPositiveButton(R.string.up_again) { _, _ ->
                val next = pending()
                if (next != null) update(next)
                else if (h.admin()) tryFirst(version)
            }
        if (h.admin()) d.setNeutralButton(R.string.up_browser) { _, _ -> web("releases/download/v1.$version/Lumbre.apk") } // Android compares the signature there too
        d.show()
    }

    private fun web(page: String) = a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${Update.REPO}/$page")))

    /** The approved version, from an admin of any of our tribes, if it is newer than ours. */
    private fun pending(): Approval? = Radio.on?.camps?.mapNotNull { it.hearth.approved() }?.maxByOrNull { it.version }?.takeIf { it.version > Vault.version(a) }

    private fun mayInstall(version: Int): Boolean {
        if (a.packageManager.canRequestPackageInstalls()) return true
        a.prefs.edit().putBoolean("resume", true).putInt("resume.version", version).commit() // Android closes Lumbre when this is allowed: see ask
        a.toast(R.string.up_allow)
        a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
        return false
    }

    /** From here on Android has it. If it does not come back, we say so: see ask. */
    private fun install(version: Int, apk: ByteArray) {
        a.prefs.edit().putInt("trying", version).remove("why").commit()
        Update.install(a, apk)
    }

    /** A member's update: the exact file an admin approved, or nothing. */
    private fun update(next: Approval) {
        if (mayInstall(next.version)) a.away {
            val apk = Update.download(next.version)
            if (Update.hash(apk) != next.hash) Runnable { a.tell(R.string.up_wrong) }
            else {
                install(next.version, apk)
                null
            }
        }
    }

    /** The admin's desk: what changed, try it here first, then approve it for the family. */
    private fun review() = a.away {
        val u = Update.look()
        val mine = Update.installed(a)
        Runnable { review(u, mine) }
    }

    private fun review(u: Update, mine: Approval) {
        val r = Radio.on
        val trusted = a.prefs.getString("trusted", null) ?: ""
        val newest = u.changes.firstOrNull()?.id ?: ""
        val published = if (u.knows(u.commit)) u.commit else newest
        val fresh = u.changes.takeWhile { it.id != trusted }
        val gap = trusted.isNotEmpty() && !u.knows(trusted)
        val strange = gap || fresh.any { it.strange }
        // GitHub tells first what is written and not published yet
        val soon = if (u.knows(u.commit)) fresh.takeWhile { it.id != u.commit } else emptyList()
        val out = fresh.drop(soon.size)
        val s = StringBuilder(a.getString(R.string.guard_here, mine.version, Approval.code(mine.hash)))
        if (u.latest > mine.version) s.append('\n').append(a.getString(R.string.guard_latest, u.latest))
        if (r != null) for (p in r.hearth.others()) {
            val has = r.hearth.version(p.id)
            s.append('\n').append(if (has >= mine.version) "\u2713 " else "\u25cb ").append(p.name).append(": ").append(if (has == 0) a.getString(R.string.guard_unknown) else "1.$has")
        }
        s.append("\n\n")
        if (gap) s.append(a.getString(R.string.guard_gap)).append("\n\n")
        for (c in out) s.append(line(c, "\u2022 "))
        if (out.isNotEmpty()) s.append(a.getString(R.string.guard_ask))
        else if (soon.isEmpty()) s.append(a.getString(R.string.guard_none))
        if (soon.isNotEmpty()) {
            s.append(if (out.isNotEmpty()) "\n\n" else "").append(a.getString(R.string.guard_soon)).append("\n\n")
            for (c in soon) s.append(line(c, "\u2022 "))
        }
        val approved = r != null && mine.same(r.hearth.approved())
        val d = AlertDialog.Builder(a).setTitle(if (strange) R.string.guard_strange else R.string.guard)
            .setMessage(s).setNegativeButton(R.string.guard_close, null)
        if (strange) d.setNeutralButton(R.string.guard_ours) { _, _ -> // only after an unknown change: no installing until it is explained
            a.prefs.edit().putString("trusted", newest).apply()
            review(u, mine)
        }
        else if (u.latest > mine.version) d.setPositiveButton(R.string.guard_try) { _, _ -> tryFirst(u.latest) }
        else if (!approved && u.latest == mine.version) d.setPositiveButton(R.string.guard_approve) { _, _ -> approve(mine, published) }
        else if (soon.isNotEmpty()) d.setPositiveButton(R.string.guard_github) { _, _ -> web("actions/workflows/build.yml") }
        d.show()
    }

    /** For everybody else, once the file on GitHub is the one that runs here. */
    private fun approve(mine: Approval, published: String) = a.away {
        val same = Update.hash(Update.download(mine.version)) == mine.hash
        Runnable {
            val r = Radio.on
            if (!same) a.tell(R.string.up_wrong)
            else if (r != null) {
                a.prefs.edit().putString("trusted", published).apply() // what comes later is to be looked at later
                for (c in r.camps) if (c.hearth.admin()) c.hearth.approve(mine)
                a.toast(R.string.guard_done)
            }
        }
    }

    /** The admin compares the code with the one given outside GitHub, before anything is installed. */
    private fun tryFirst(version: Int) {
        if (mayInstall(version)) a.away {
            val apk = Update.download(version)
            val code = Approval.code(Update.hash(apk))
            Runnable {
                AlertDialog.Builder(a).setTitle(code).setMessage(R.string.guard_code)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.guard_try) { _, _ ->
                        a.away {
                            install(version, apk) // then it asks about the others by itself
                            null
                        }
                    }.show()
            }
        }
    }

    companion object {
        const val NEWS = R.string.up_news // what a notification says when an admin has approved a version

        fun channels(c: Context, nm: NotificationManager) =
            nm.createNotificationChannel(NotificationChannel("guard", c.getString(R.string.ch_guard), NotificationManager.IMPORTANCE_HIGH))

        /** The answer of Android to Update.install. */
        @Suppress("DEPRECATION")
        fun heard(c: Context, i: Intent): Boolean {
            if (i.action != "installer") return false
            val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            val ask: Intent? = i.getParcelableExtra(Intent.EXTRA_INTENT)
            if (s == PackageInstaller.STATUS_PENDING_USER_ACTION && ask != null) c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            else if (s != PackageInstaller.STATUS_SUCCESS) { // the screen says it, and what can be done
                val why = if (s == PackageInstaller.STATUS_FAILURE_ABORTED) null else i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Vault.prefs(c).edit().putString("why", why ?: "").commit()
                Update.asking = false
                Radio.on?.changed()
            }
            return true
        }

        private fun line(c: Update.Change, usual: String) = "${if (c.strange) "\u26a0 " else usual}${c.who}: ${c.what}\n"

        /** Once a day, the phone of an admin looks for changes in the code and reports every one of them. */
        fun watch(r: Radio) {
            val p = Vault.prefs(r)
            val now = System.currentTimeMillis()
            if (!r.linked || abs(now - p.getLong("looked", 0)) < Keys.DAY || r.camps.none { it.hearth.admin() }) return
            p.edit().putLong("looked", now).apply()
            fun again() = p.edit().putLong("looked", now - Keys.DAY * 23 / 24).apply() // in an hour
            Thread({
                try {
                    report(r, Update.look())
                } catch (e: IOException) {
                    again()
                } catch (e: RuntimeException) {
                    again()
                }
            }, "watch").start()
        }

        private fun report(r: Radio, u: Update) {
            val p = Vault.prefs(r)
            val seen = p.getString("seen", null) ?: ""
            val newest = u.changes.firstOrNull()?.id ?: return
            if (seen == newest) return
            p.edit().putString("seen", newest).apply()
            if (seen.isEmpty()) return // first look: nothing to compare with
            val fresh = u.changes.takeWhile { it.id != seen }
            val strange = !u.knows(seen) || fresh.any { it.strange } // too many to show, or somebody has rewritten the past
            r.getSystemService(NotificationManager::class.java).notify(4, Notification.Builder(r, "guard").setSmallIcon(R.drawable.fire)
                .setContentTitle(r.getString(if (strange) R.string.guard_strange else R.string.guard_change)).setContentText(r.getString(R.string.guard_ask))
                .setStyle(Notification.BigTextStyle().bigText(r.getString(R.string.guard_ask) + "\n" + fresh.joinToString("") { line(it, "") })).setAutoCancel(true)
                .setContentIntent(r.screen(7, "review")).build())
        }
    }
}
