package app.lumbre

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.TreeSet
import java.util.UUID
import java.util.concurrent.Executors
import java.util.function.Consumer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Photos and videos: taking one or choosing it, looking at it before it goes, and seeing the ones that come. */
class PhotoPages(a: MainActivity) : Pages(a) {
    private var camera: CameraView? = null
    private var film: File? = null // the video that is being taken or looked at. It goes with the screen
    private var player: MediaPlayer? = null
    private val painter = Executors.newSingleThreadExecutor()

    fun playing() = player != null

    override fun leave() {
        camera?.close()
        camera = null
        film?.delete()
        film = null
        player?.let {
            it.release()
            Loud.end(a.applicationContext)
        }
        player = null
    }

    /** Lets go of the camera and the sound. */
    override fun pause() {
        if (camera != null || player != null) a.goBack()
    }

    override fun granted(what: Int) {
        if (what == Allow.CAMERA) camera()
    }

    override fun brought(what: Int, well: Boolean, file: Uri?) {
        if (what == Bring.PICTURE && file != null) chosenFrom(file)
    }

    override fun end() {
        film?.delete()
    }

    /** No video stays that nobody has sent. */
    fun clean() {
        a.cacheDir.listFiles { _, name -> name.startsWith("film") }?.forEach { it.delete() }
    }

    /** Tap for a photo, hold for a video. Nothing is sent before the person has seen it. */
    fun camera() {
        a.returnChat = a.inChat()
        val r = Radio.on
        if (r == null || r.hearth.me == 0) return
        if (!a.allowed(Manifest.permission.CAMERA) || !a.allowed(Manifest.permission.RECORD_AUDIO)) {
            a.ask(Allow.CAMERA, R.string.why_camera, Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            return
        }
        val to = Readers(tribe(), a.chosen)
        a.leaveAll()
        viewing = true
        val cam = CameraView(a)
        camera = cam
        val hint = a.words(R.string.camera_help, 16, false)
        hint.text = a.recipients() + "\n" + a.getString(R.string.camera_help)
        val shutter = RoundButton(a, RoundButton.CAMERA)
        shutter.show(false, a.getString(R.string.camera))
        shutter.onChange = Consumer { cam.photo { reviewPhoto(it, to) } } // for screen readers
        val finish = {
            shutter.show(false, a.getString(R.string.camera))
            val f = film
            film = null
            if (f != null) {
                if (cam.done()) reviewFilm(f, to)
                else f.delete()
            }
        }
        cam.onFull = Runnable { finish() }
        val wait = Handler(Looper.getMainLooper())
        var filming = false
        val start = Runnable {
            val f = copy()
            filming = cam.record(f)
            if (filming) film = f
            else f.delete()
            shutter.show(filming, a.getString(R.string.camera))
        }
        shutter.setOnTouchListener { _, e ->
            val does = e.actionMasked
            if (does == MotionEvent.ACTION_DOWN) wait.postDelayed(start, 350)
            else if (does == MotionEvent.ACTION_UP || does == MotionEvent.ACTION_CANCEL) {
                wait.removeCallbacks(start)
                if (filming) finish()
                else if (does == MotionEvent.ACTION_UP) cam.photo { reviewPhoto(it, to) }
                filming = false
            }
            true
        }
        val bar = LinearLayout(a)
        bar.gravity = Gravity.CENTER
        bar.addView(a.quiet(R.string.gallery) { gallery() }, LinearLayout.LayoutParams(0, a.dp(52), 1f))
        bar.addView(shutter, LinearLayout.LayoutParams(a.dp(110), a.dp(110)))
        bar.addView(a.quiet(R.string.flip) { cam.flip() }, LinearLayout.LayoutParams(0, a.dp(52), 1f))
        val foot = foot()
        foot.setBackgroundColor(0xB317405A.toInt())
        foot.addView(hint)
        foot.addView(bar)
        val root = FrameLayout(a)
        root.setBackgroundColor(Color.BLACK)
        root.addView(cam, FrameLayout.LayoutParams(Screen.FILL, Screen.FILL))
        root.addView(foot, FrameLayout.LayoutParams(Screen.FILL, Screen.WRAP, Gravity.BOTTOM))
        a.overlayArrow(root)
        a.show(root, foot)
    }

    /** What stands under a picture. */
    private fun foot(): LinearLayout {
        val foot = LinearLayout(a)
        foot.orientation = LinearLayout.VERTICAL
        foot.setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12))
        return foot
    }

    /** A video on its way in. The only files that are ever open, each with a name of its own, and only for a moment. */
    private fun copy() = File(a.cacheDir, "film-" + UUID.randomUUID() + ".mp4")

    private fun gallery() = a.startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*")), Bring.PICTURE)

    /** A photo or a video from the gallery. */
    private fun chosenFrom(u: Uri) {
        val to = Readers(tribe(), a.chosen)
        if (a.contentResolver.getType(u)?.startsWith("video/") != true) {
            a.away {
                val b = Pictures.fromGallery(a, u)
                Runnable { reviewPhoto(b, to) }
            }
            return
        }
        val film = copy()
        a.away({ film.delete() }) {
            var whole = false
            try {
                Pictures.clean(a, u, film)
                whole = true
                Runnable { reviewFilm(film, to) }
            } catch (e: IOException) {
                Runnable { a.tell(if (e.message == "too big") R.string.too_big else R.string.bad_film) }
            } finally {
                if (!whole) film.delete()
            }
        }
    }

    /** The tribe where a photo was taken or chosen, and the people in it. Both stay with it until it has gone, whatever is on the screen meanwhile. */
    private class Readers(val tribe: Int, people: Set<Int>) {
        val people: Set<Int> = TreeSet(people)
    }

    /** The one on the screen, also while the radio begins. */
    private fun tribe() = Radio.on?.here?.id ?: a.prefs.getInt("here", 0)

    private fun reviewPhoto(b: Bitmap, to: Readers) = check(b, to, null) { c ->
        a.away {
            val jpeg = Pictures.jpeg(b)
            share(c, to, Item.PHOTO, ByteArrayInputStream(jpeg), jpeg.size, b.width, b.height)
        }
    }

    private fun reviewFilm(film: File, to: Readers) = a.away({ film.delete() }) {
        val d = Pictures.describe(film.path)
        if (d == null || film.length() > Item.MOST) {
            film.delete()
            Runnable { a.tell(if (d == null) R.string.bad_film else R.string.too_big) }
        } else Runnable { check(d[2] as Bitmap, to, film) { c -> shareFilm(c, to, film, d[0] as Int, d[1] as Int) } }
    }

    /** The open copy loses its name at once: only we still read it, and with the last byte it is gone. */
    private fun shareFilm(c: Camp?, to: Readers, film: File, wide: Int, high: Int) {
        val size = film.length().toInt()
        val from = try {
            FileInputStream(film)
        } catch (e: IOException) {
            a.tell(R.string.bad_film)
            return
        } finally {
            film.delete()
        }
        a.away { BufferedInputStream(from, 1 shl 16).use { share(c, to, Item.VIDEO, it, size, wide, high) } }
    }

    private fun share(c: Camp?, to: Readers, kind: Int, from: InputStream, size: Int, wide: Int, high: Int): Runnable? {
        val there = c != null && Radio.on?.camps?.contains(c) == true // we may have left it
        val i = if (c != null && there) c.hearth.share(kind, from, size, wide, high, to.people) else null
        return if (i == null) Runnable { a.tell(R.string.no_room) } else null
    }

    /** What it looks like and whom it is for, before it goes. If another tribe has come to the screen, it goes nowhere. */
    private fun check(b: Bitmap, to: Readers, of: File?, send: (Camp?) -> Unit) {
        if (to.tribe != tribe()) {
            of?.delete()
            return
        }
        a.leaveAll()
        film = of
        a.chosen.clear()
        a.chosen.addAll(to.people)
        viewing = true
        val foot = foot()
        val who = a.words(R.string.everybody, 20, true)
        who.text = a.recipients()
        foot.addView(who)
        foot.addView(a.button(R.string.send, true) {
            val c = Radio.on?.camp(to.tribe)
            film = null // it goes with the message now, not with the screen
            a.goBack()
            send(c)
            a.sent()
        }, a.wide(8))
        foot.addView(a.button(R.string.discard, false) { a.goBack() }, a.wide(8))
        full(b, foot)
    }

    private fun full(b: Bitmap, foot: LinearLayout) {
        val v = ImageView(a)
        v.setImageBitmap(b)
        v.adjustViewBounds = true
        framed(v, foot)
    }

    /** Something large, with the way back above it and what can be done below. */
    private fun framed(v: View, foot: LinearLayout) {
        val root = LinearLayout(a)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Screen.DEEP)
        root.addView(a.backArrow())
        root.addView(v, LinearLayout.LayoutParams(Screen.FILL, 0, 1f))
        root.addView(foot)
        a.show(root, root)
    }

    /** One photo or video, as large as the screen. */
    private fun view(i: Item) {
        val h = Radio.on?.hearth ?: return
        val to = TreeSet(a.chosen)
        a.away {
            val b = Pictures.show(h, i, 1600)
            Runnable { if (b == null) a.tell(R.string.bad_film) else view(h, i, b, to) }
        }
    }

    private fun view(h: Hearth, i: Item, b: Bitmap, to: Set<Int>) {
        a.leaveAll()
        viewing = true
        a.returnChat = true
        val foot = foot()
        foot.orientation = LinearLayout.HORIZONTAL
        val half = LinearLayout.LayoutParams(0, Screen.WRAP, 1f)
        half.setMargins(a.dp(4), 0, a.dp(4), 0)
        foot.addView(a.button(R.string.save, false) {
            if (Build.VERSION.SDK_INT < 29) a.tell(R.string.save_old)
            else a.away {
                Pictures.save(a, h, i)
                Runnable { a.toast(R.string.saved) }
            }
        }, half)
        foot.addView(a.button(R.string.done, true) { a.messages(to) }, LinearLayout.LayoutParams(half))
        if (i.kind == Item.PHOTO) full(b, foot)
        else play(h, i, b, foot)
    }

    private fun play(h: Hearth, i: Item, b: Bitmap, foot: LinearLayout) {
        val v = SurfaceView(a)
        val stage = FrameLayout(a)
        val glass = a.resources.displayMetrics
        val high = min(glass.widthPixels * b.height / b.width, glass.heightPixels * 7 / 10)
        stage.addView(v, FrameLayout.LayoutParams(high * b.width / b.height, high, Gravity.CENTER))
        framed(stage, foot)
        if (player == null) Loud.begin(a.applicationContext)
        val p = MediaPlayer()
        player = p
        stage.setOnClickListener {
            if (player === p) {
                if (p.isPlaying) p.pause()
                else p.start()
            }
        }
        v.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (player !== p) return
                try {
                    p.setDisplay(holder)
                    p.setDataSource(Pictures.source(h, i))
                    p.setOnPreparedListener { it.start() }
                    p.prepareAsync()
                } catch (e: RuntimeException) {
                    a.toast(R.string.bad_film)
                }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, wide: Int, high: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {}
        })
    }

    private fun weight(bytes: Int) = "${max(1, (bytes / 1048576f).roundToInt())} MB"

    /** The picture inside a bubble, or a line that says how it is doing. */
    fun picture(bubble: LinearLayout, text: TextView, h: Hearth, i: Item) {
        val photo = i.kind == Item.PHOTO
        val name = a.getString(if (photo) R.string.photo else R.string.video)
        if (!photo && i.time < System.currentTimeMillis() - Voices.KEEP) {
            text.setText(R.string.film_gone)
            return
        }
        if (!i.whole) {
            val here = h.progress(i)
            text.text = (if (h.missing(i)) "\u26a0  " else "") +
                (if (here > 0) "$name  $here %" else if (photo) a.getString(R.string.photo_coming) else a.getString(R.string.film_tap, weight(i.size)))
            bubble.setOnClickListener {
                if (h.missing(i)) a.chats.missing()
                else if (!photo) h.wish(i)
            }
            return
        }
        val v = ImageView(a)
        val wide = a.dp(220)
        v.scaleType = ImageView.ScaleType.CENTER_CROP
        v.contentDescription = name
        bubble.addView(v, 0, LinearLayout.LayoutParams(wide, if (i.wide > 0) min(a.dp(300), wide * i.high / i.wide) else wide))
        text.text = if (photo) "" else "\u25b6  $name"
        if (photo) text.visibility = View.GONE
        bubble.setOnClickListener { view(i) }
        val ready = Pictures.SMALL.get(i.id)
        if (ready != null) v.setImageBitmap(ready)
        else painter.execute {
            Pictures.show(h, i, 480)?.let { b ->
                Pictures.SMALL.put(i.id, b)
                a.runOnUiThread { v.setImageBitmap(b) }
            }
        }
    }
}
