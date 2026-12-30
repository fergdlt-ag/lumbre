package app.lumbre

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Updates, built to survive the day somebody breaks into the project.
 * GitHub only stores files; it decides nothing. The guardian's phone watches every change there and is the first to
 * try a version. The others install only the exact file the guardian has approved. Android checks the signature too.
 */
class Update private constructor() {
    /** Strange: unsigned, or by somebody we do not know. */
    class Change(@JvmField val id: String, @JvmField val who: String, @JvmField val what: String, @JvmField val strange: Boolean)

    @JvmField var latest = 0                                 // newest published version, 0 if none
    @JvmField var commit = ""                                // the change it was built from
    @JvmField val changes: MutableList<Change> = ArrayList() // newest first

    /** Is this change among those we can see? If not, there are others in between that we cannot. */
    fun knows(id: String) = changes.any { it.id == id }

    companion object {
        const val REPO = "fergdlt-ag/lumbre"
        private const val API = "https://api.github.com/repos/$REPO"
        @JvmField var web = Tiles.Web { Download.get(it) } // the tests have their own
        @Volatile @JvmField var asking = false             // Android has the file, and has not said yet what became of it

        /** What does GitHub have? Called by the guardian's phone only. */
        @JvmStatic
        @Throws(IOException::class)
        fun look(): Update = try {
            val u = Update()
            for (o in list("commits?per_page=100")) u.changes.add(change(o))
            for (r in list("releases?per_page=30")) {
                val version = Regex("v1\\.([1-9][0-9]{0,8})").matchEntire(r.getString("tag_name"))?.groupValues?.get(1)?.toInt() ?: continue
                if (r.optBoolean("prerelease") || version <= u.latest) continue
                u.latest = version
                u.commit = r.optString("target_commitish")
            }
            u
        } catch (e: JSONException) {
            throw IOException(e)
        }

        private fun list(what: String): List<JSONObject> {
            val all = JSONArray(String(web.get("$API/$what")))
            return List(all.length()) { all.getJSONObject(it) }
        }

        private fun change(o: JSONObject): Change {
            val commit = o.getJSONObject("commit")
            val author = o.optJSONObject("author")
            val who = if (author == null) commit.getJSONObject("author").getString("name") else author.getString("login")
            val known = author != null && (who == "claude" || REPO.startsWith("$who/"))
            val proven = commit.optJSONObject("verification")?.optBoolean("verified") == true
            return Change(o.getString("sha"), who, commit.getString("message").split("\n")[0], !known || !proven)
        }

        @JvmStatic
        @Throws(IOException::class)
        fun download(version: Int): ByteArray = web.get("https://github.com/$REPO/releases/download/v1.$version/Lumbre.apk")

        @JvmStatic
        fun hash(file: ByteArray): String = Keys.sure { MessageDigest.getInstance("SHA-256").digest(file).joinToString("") { String.format("%02x", it) } }

        /** The version running here, named by its exact bytes. */
        @JvmStatic
        @Throws(IOException::class)
        fun installed(c: Context) = Approval(Vault.version(c), hash(File(c.applicationInfo.sourceDir).readBytes()))

        /** Hands the file to Android, which checks the signature and asks the person. The answer goes to Boot, and from there to Updates. */
        @JvmStatic
        @Throws(IOException::class)
        fun install(c: Context, apk: ByteArray) {
            asking = true
            val all = c.packageManager.packageInstaller
            val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            p.setAppPackageName(c.packageName) // it can only ever replace Lumbre itself
            all.openSession(all.createSession(p)).use { s ->
                s.openWrite("lumbre", 0, apk.size.toLong()).use {
                    it.write(apk)
                    s.fsync(it)
                }
                val answer = Intent(c, Boot::class.java).setAction("installer")
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                s.commit(PendingIntent.getBroadcast(c, 9, answer, flags).intentSender)
            }
        }
    }
}
