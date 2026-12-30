package app.lumbre

import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale

/**
 * A copy of what we have, in a folder that the person chooses: one with the conversations and voices, and one with the photos and videos.
 * Android gives us that folder and no other. The copy is no longer sealed, and the screen says so.
 */
class TakePages(a: MainActivity) : Pages(a) {
    override fun brought(what: Int, well: Boolean, file: Uri?) {
        if (what == Bring.PROOF && well) proved()
        if (what == Bring.FOLDER && file != null) into(file)
    }

    /** What was chosen, and how far we are. */
    private class Job(val camp: Camp, val words: Boolean, val pictures: Boolean, val circles: Map<Long, String>) {
        var proved = 0L // when the owner of the phone said yes
        @Volatile var stop = false
        var texts = 0
        var voices = 0
        var media = 0
        var there = 0
        var missing = 0
    }

    /** What to take from this tribe. With a person: only what is between the two. */
    fun ask(c: Camp, person: Int) {
        val h = c.hearth
        val some = h.circles().filter { person == 0 || !it.family && it.list.size == 2 && it.isFor(person) }
        val all = LinkedHashMap<Long, String>()
        val names = HashSet<String>()
        for (i in some) {
            val who = if (i.family) a.getString(R.string.everybody) else i.list.filter { it != h.me }.joinToString(", ") { c.called(it) }
            var name = Page.safe(who)
            if (!names.add(name.lowercase(Locale.ROOT))) { // two people with one name
                name += String.format(" %04x", i.circle() and 0xFFFF)
                names.add(name)
            }
            all[i.circle()] = name
        }
        if (all.isEmpty()) {
            a.toast(R.string.take_none)
            return
        }
        val v = LinearLayout(a)
        v.orientation = LinearLayout.VERTICAL
        v.setPadding(a.dp(24), a.dp(8), a.dp(24), 0)
        val words = box(v, a.getString(R.string.take_words))
        val pictures = box(v, a.getString(R.string.take_pictures))
        val order = all.keys.sortedBy { it != 0L } // the one with everybody comes first
        val which = HashMap<Long, CheckBox>()
        if (all.size > 1) {
            line(v, R.string.take_which)
            for (circle in order) which[circle] = box(v, all.getValue(circle))
        }
        line(v, R.string.take_help)
        val s = ScrollView(a)
        s.addView(v)
        val title = if (person != 0) c.called(person) else c.name()
        AlertDialog.Builder(a).setTitle(a.getString(R.string.take_title, title)).setView(s).setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.take_where) { _, _ ->
            val chosen = LinkedHashMap<Long, String>()
            for (circle in order) if (which[circle]?.isChecked != false) chosen[circle] = all.getValue(circle)
            if (chosen.isEmpty() || !words.isChecked && !pictures.isChecked) a.toast(R.string.take_nothing)
            else {
                job = Job(c, words.isChecked, pictures.isChecked, chosen)
                prove()
            }
        }.show()
    }

    /**
     * Everything we have leaves here at once, so an open phone in other hands is not enough: each time the owner puts a finger.
     * A phone without one asks for its PIN or pattern, and one without any lock exports nothing.
     */
    @Suppress("DEPRECATION")
    private fun prove() {
        val lock = a.getSystemService(KeyguardManager::class.java)
        if (!lock.isDeviceSecure) {
            job = null
            a.tell(R.string.take_lock)
            return
        }
        if (Build.VERSION.SDK_INT < 30) {
            val i: Intent? = lock.createConfirmDeviceCredentialIntent(a.getString(R.string.take), a.getString(R.string.take_prove))
            if (i != null) a.startActivityForResult(i, Bring.PROOF)
            return
        }
        val finger = a.getSystemService(BiometricManager::class.java).canAuthenticate(Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        val b = BiometricPrompt.Builder(a).setTitle(a.getString(R.string.take)).setDescription(a.getString(R.string.take_prove)).setConfirmationRequired(true)
            .setAllowedAuthenticators(if (finger) Authenticators.BIOMETRIC_STRONG else Authenticators.DEVICE_CREDENTIAL)
        if (finger) b.setNegativeButton(a.getString(android.R.string.cancel), a.mainExecutor) { _, _ -> job = null }
        b.build().authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) = proved()

            override fun onAuthenticationError(code: Int, says: CharSequence?) {
                job = null
                if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED) a.toast(R.string.take_not_proved)
            }
        })
    }

    /** It is the owner. Now, where to? */
    private fun proved() {
        val j = job ?: return
        j.proved = SystemClock.elapsedRealtime()
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Pictures"))
        try {
            a.startActivityForResult(i, Bring.FOLDER)
        } catch (e: ActivityNotFoundException) {
            a.toast(R.string.up_failed)
        }
    }

    private fun box(v: LinearLayout, text: String): CheckBox {
        val b = CheckBox(a)
        b.text = text
        b.textSize = 17f
        b.isChecked = true
        b.minHeight = a.dp(48)
        v.addView(b)
        return b
    }

    private fun line(v: LinearLayout, text: Int) {
        val t = TextView(a)
        t.setText(text)
        t.textSize = 15f
        t.setPadding(0, a.dp(14), 0, a.dp(6))
        v.addView(t)
    }

    /** The folder has been chosen. */
    private fun into(tree: Uri) {
        val j = job
        job = null
        if (j == null || j.proved == 0L || SystemClock.elapsedRealtime() - j.proved > PROVED) {
            a.toast(R.string.take_not_proved)
            return
        }
        val far = TextView(a)
        far.setPadding(a.dp(24), a.dp(16), a.dp(24), 0)
        far.textSize = 17f
        far.setText(R.string.up_wait)
        val d = AlertDialog.Builder(a).setView(far).setCancelable(false).setNegativeButton(android.R.string.cancel) { _, _ -> j.stop = true }.show()
        Thread({
            val well = tried { write(j, tree) { n, of -> a.runOnUiThread { far.text = a.getString(R.string.take_far, n, of) } } }
            a.runOnUiThread {
                if (!a.isFinishing && !a.isDestroyed) {
                    d.dismiss()
                    if (!j.stop) AlertDialog.Builder(a).setMessage(if (well) told(j) else a.getString(R.string.take_failed)).setPositiveButton(android.R.string.ok, null).show()
                }
            }
        }, "take").start()
    }

    private fun tried(what: () -> Unit): Boolean {
        val e = try {
            what()
            return true
        } catch (e: IOException) {
            e
        } catch (e: RuntimeException) {
            e
        }
        Log.w("lumbre", "take", e)
        return false
    }

    private fun told(j: Job) = a.getString(R.string.take_done, j.texts, j.voices, j.media) +
        (if (j.there > 0) "\n\n" + a.getString(R.string.take_there, j.there) else "") +
        (if (j.missing > 0) "\n\n" + a.getString(R.string.take_missing, j.missing) else "")

    private fun write(j: Job, tree: Uri, far: (Int, Int) -> Unit) {
        val h = j.camp.hearth
        val r = a.contentResolver
        val top = Folder(r, tree, DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)))
        val home = (if (top.name() == "Lumbre") top else top.folder("Lumbre")).folder(Page.safe(j.camp.name()))
        val wordsName = a.getString(R.string.take_words_folder)
        val picturesName = a.getString(R.string.take_pictures_folder)
        val all = j.circles.mapValues { h.circle(it.key, "") }
        val of = all.values.sumOf { it.size }
        var n = 0
        for ((circle, items) in all) {
            val name = j.circles.getValue(circle)
            // only if there is something to put in them
            val voices by lazy(LazyThreadSafetyMode.NONE) { home.folder(wordsName).folder(name) }
            val pictures by lazy(LazyThreadSafetyMode.NONE) { home.folder(picturesName).folder(name) }
            val page = Page(name + " \u00b7 " + j.camp.name())
            for (i in items) {
                if (j.stop) return
                if (n++ % 10 == 0) far(n, of)
                if (i.kind == Item.DELETED) continue
                val who = j.camp.called(i.author)
                var what: String? = null
                var path: String? = null
                var text = i.text
                if (i.media()) {
                    val film = i.kind == Item.VIDEO
                    if (text.isEmpty()) text = a.getString(if (film) R.string.video else R.string.photo)
                    if (j.pictures) {
                        val file = Page.file(i.time, who, i.id, if (film) ".mp4" else ".jpg")
                        val had = pictures.has(file, i.size.toLong())
                        if (had) j.there++
                        val now = !had && i.whole && pictures.write(file, if (film) "video/mp4" else "image/jpeg") { pour(h, i, it) }
                        if (now) j.media++
                        if (had || now) {
                            what = if (film) "video" else "img"
                            path = "../$picturesName/$name/$file"
                            text = i.text
                        } else j.missing++
                    }
                } else if (i.kind == Item.VOICE) {
                    text = a.getString(R.string.voice_note)
                    if (j.words && (i.length == 0 || i.length >= 5)) {
                        val file = Page.file(i.time, who, i.id, ".m4a")
                        val had = voices.has(file, 0)
                        if (had) j.there++
                        val voice = if (had) null else sound(h, i)
                        val now = voice != null && voices.write(file, "application/octet-stream") { it.write(voice) }
                        if (now) j.voices++
                        if (had || now) {
                            what = "audio"
                            path = "$name/$file"
                            text = ""
                        } else {
                            j.missing++
                            text = a.getString(R.string.voice_gone)
                        }
                    }
                } else if (i.kind == Item.OUTING) text = a.getString(R.string.outing) + (if (text.isEmpty()) "" else ": $text")
                else if (i.kind != Item.TEXT) continue
                page.add(i.time, who, i.author == h.me, text, what, path)
            }
            if (!j.words) continue
            val done = page.done()
            if (!home.folder(wordsName).write("$name.html", "text/html") { it.write(done) }) throw IOException("no page")
            j.texts++
        }
    }

    private fun pour(h: Hearth, i: Item, out: OutputStream) {
        val b = ByteArray(64 * Packet.BIG)
        var at = 0
        while (true) {
            val n = h.read(i, at.toLong(), b, 0, b.size)
            if (n <= 0) break
            out.write(b, 0, n)
            at += n
        }
        if (at != i.size) throw IOException(INCOMPLETE)
    }

    /** The file for one voice, or null if it is no longer here: voices are kept for a month. */
    private fun sound(h: Hearth, i: Item): ByteArray? {
        val ear = Ear(i)
        var some = false
        for (n in 0 until i.length) {
            val one = h.sound(i, n) ?: continue
            ear.offer(n, one)
            some = true
        }
        if (!some) return null
        ear.over(i.length)
        val raw = ByteArrayOutputStream()
        val file = File.createTempFile("voice", ".m4a", a.cacheDir) // Android's own writer wants a real file
        try {
            Voice.decode(ear, { false }, { false }) { b, n ->
                raw.write(b, 0, n)
                n
            }
            if (raw.size() == 0) return null
            Voice.aac(raw.toByteArray(), file)
            return file.readBytes()
        } catch (e: InterruptedException) {
            return null
        } finally {
            file.delete()
        }
    }

    /** A folder that Android lets us write in. What is in it is asked once. */
    private class Folder(private val r: ContentResolver, private val tree: Uri, private val doc: Uri) {
        private val inside = HashMap<String, Uri>()
        private val sizes = HashMap<String, Long>()
        private val open = HashMap<String, Folder>()

        init {
            val what = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE)
            r.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(doc)), what, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    inside[name] = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                    sizes[name] = if (c.isNull(2)) -1 else c.getLong(2)
                }
            }
        }

        fun name(): String = r.query(doc, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: ""

        fun folder(name: String): Folder = open.getOrPut(name) {
            Folder(r, tree, inside[name] ?: DocumentsContract.createDocument(r, doc, Document.MIME_TYPE_DIR, name) ?: throw IOException("no folder"))
        }

        /** Is it already here from another time? A size of 0: any, but not an empty one. */
        fun has(name: String, size: Long): Boolean {
            val n = sizes[name] ?: return false
            return if (size == 0L) n > 0 else n == size
        }

        /** Whole, or not at all. */
        fun write(name: String, kind: String, fill: (OutputStream) -> Unit): Boolean {
            val u = inside[name] ?: DocumentsContract.createDocument(r, doc, kind, name) ?: throw IOException("no file")
            try {
                (r.openOutputStream(u, "wt") ?: throw IOException("closed")).use(fill)
            } catch (e: IOException) {
                try {
                    DocumentsContract.deleteDocument(r, u)
                } catch (x: IOException) { // then it stays, too short, and is written again the next time
                } catch (x: RuntimeException) {
                }
                if (e.message == INCOMPLETE) return false
                throw e
            }
            inside[name] = u
            return true
        }
    }

    companion object {
        private const val PROVED = 5 * 60_000 // for how long a fingerprint is worth: the time to choose a folder
        private const val INCOMPLETE = "incomplete"
        private var job: Job? = null          // chosen, while Android asks for the folder. It outlives the screen
    }
}
