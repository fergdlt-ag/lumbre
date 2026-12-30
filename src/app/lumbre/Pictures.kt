package app.lumbre

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Photos and videos before they leave and after they arrive. Everything is drawn anew or copied track by track,
 * so the place where it was taken, which phones like to write inside, never goes along.
 */
object Pictures {
    private const val LONG = 1600 // pixels on the long side

    /** Small versions of what is on the screen. In memory only. */
    @JvmField
    val SMALL: LruCache<Long, Bitmap> = object : LruCache<Long, Bitmap>(24 shl 20) {
        override fun sizeOf(id: Long, b: Bitmap) = b.byteCount
    }

    @JvmStatic
    @Throws(IOException::class)
    fun fromGallery(c: Context, u: Uri): Bitmap {
        val r = c.contentResolver
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        r.openInputStream(u).use { BitmapFactory.decodeStream(it, null, o) }
        reduce(o, LONG)
        val b = r.openInputStream(u).use { BitmapFactory.decodeStream(it, null, o) } ?: throw IOException("not a picture")
        val turn = try {
            when (r.openInputStream(u).use { ExifInterface(it!!).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (e: Exception) {
            0 // it does not say which way is up
        }
        return fit(b, turn)
    }

    @JvmStatic
    fun fromCamera(jpeg: ByteArray, turn: Int): Bitmap = fit(decode(jpeg, LONG)!!, turn)

    private fun decode(raw: ByteArray, most: Int): Bitmap? {
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
        reduce(o, most)
        return BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
    }

    /** What the QR in a picture says, or null. Tried at two sizes: large for a small code, small for a blurred one. */
    @JvmStatic
    fun invitation(b: Bitmap): ByteArray? {
        for (most in intArrayOf(1600, 800)) {
            val s = min(1f, most / max(b.width, b.height).toFloat())
            val c = Bitmap.createScaledBitmap(b, (b.width * s).roundToInt(), (b.height * s).roundToInt(), true)
            val w = c.width
            val h = c.height
            val pixels = IntArray(w * h)
            c.getPixels(pixels, 0, w, 0, 0, w, h)
            Qr.read(grey(pixels, ByteArray(w * h)), w, w, h)?.let { return it }
        }
        return null
    }

    @JvmStatic
    fun grey(pixels: IntArray, out: ByteArray): ByteArray {
        for (i in pixels.indices) {
            val p = pixels[i]
            out[i] = (((p shr 16 and 255) + 2 * (p shr 8 and 255) + (p and 255)) shr 2).toByte()
        }
        return out
    }

    private fun reduce(o: BitmapFactory.Options, most: Int) {
        o.inSampleSize = 1
        while (max(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= most) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
    }

    private fun fit(b: Bitmap, turn: Int): Bitmap {
        val s = min(1f, LONG / max(b.width, b.height).toFloat())
        val m = Matrix()
        m.postScale(s, s)
        m.postRotate(turn.toFloat())
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    @JvmStatic
    fun jpeg(b: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return out.toByteArray()
    }

    /** A photo, or the first moment of a video, no larger than needed. Null if it cannot be shown. */
    @JvmStatic
    fun show(h: Hearth, i: Item, most: Int): Bitmap? = try {
        if (i.kind == Item.VIDEO) poster(source(h, i))?.let { b ->
            val s = min(1f, most / max(b.width, b.height).toFloat())
            Bitmap.createScaledBitmap(b, max(1, (b.width * s).roundToInt()), max(1, (b.height * s).roundToInt()), true)
        }
        else {
            val all = ByteArray(i.size)
            if (h.read(i, 0, all, 0, all.size) != all.size) null else decode(all, most)
        }
    } catch (e: RuntimeException) {
        null
    }

    /** Lets Android's player read a video that stays sealed on the disk. */
    @JvmStatic
    fun source(h: Hearth, i: Item): MediaDataSource = object : MediaDataSource() {
        override fun readAt(at: Long, into: ByteArray, offset: Int, size: Int): Int = h.read(i, at, into, offset, size)

        override fun getSize(): Long = i.size.toLong()

        override fun close() {}
    }

    private fun poster(s: MediaDataSource): Bitmap? {
        val m = MediaMetadataRetriever()
        try {
            m.setDataSource(s)
            return m.getFrameAtTime(0)
        } finally {
            free(m)
        }
    }

    /** {width, height, turn}, and the first picture of a video file. */
    @JvmStatic
    fun describe(path: String): Array<Any>? {
        val m = MediaMetadataRetriever()
        try {
            m.setDataSource(path)
            val b = m.getFrameAtTime(0) ?: return null
            return arrayOf(b.width, b.height, b)
        } catch (e: RuntimeException) {
            return null
        } finally {
            free(m)
        }
    }

    private fun free(m: MediaMetadataRetriever) {
        try {
            m.release()
        } catch (e: Exception) {
            // Nothing else to do.
        }
    }

    /** Copies picture and sound of a video from the gallery, and leaves out everything else it says. */
    @JvmStatic
    @Throws(IOException::class)
    fun clean(c: Context, u: Uri, to: File) {
        val from = MediaExtractor()
        val out = MediaMuxer(to.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            from.setDataSource(c, u, null)
            val track = IntArray(from.trackCount) { -1 }
            var most = 1 shl 20
            for (i in track.indices) {
                val f = from.getTrackFormat(i)
                val kind = f.getString(MediaFormat.KEY_MIME)
                if (kind == null || !kind.startsWith("video/") && !kind.startsWith("audio/")) continue
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) most = max(most, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                if (f.containsKey(MediaFormat.KEY_ROTATION)) out.setOrientationHint(f.getInteger(MediaFormat.KEY_ROTATION))
                track[i] = out.addTrack(f)
                from.selectTrack(i)
            }
            out.start()
            val b = ByteBuffer.allocate(most)
            val info = MediaCodec.BufferInfo()
            var total = 0L
            while (true) {
                val n = from.readSampleData(b, 0)
                if (n < 0) break
                total += n
                if (total > Item.MOST) throw IOException("too big")
                val key = from.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                info.set(0, n, from.sampleTime, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                out.writeSampleData(track[from.sampleTrackIndex], b, info)
                from.advance()
            }
            out.stop()
        } catch (e: IllegalArgumentException) {
            throw IOException(e)
        } catch (e: IllegalStateException) {
            throw IOException(e)
        } finally {
            from.release()
            out.release()
        }
    }

    /** Puts a copy in the phone's gallery, where the person can do with it as they like. Needs Android 10. */
    @JvmStatic
    @Throws(IOException::class)
    fun save(c: Context, h: Hearth, i: Item) {
        if (Build.VERSION.SDK_INT < 29) throw IOException("Android 10")
        val video = i.kind == Item.VIDEO
        val v = ContentValues()
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, "Lumbre " + SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(Date(i.time)))
        v.put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/jpeg")
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/Lumbre" else "Pictures/Lumbre")
        v.put(MediaStore.MediaColumns.IS_PENDING, 1) // nobody sees it until it is whole
        val r = c.contentResolver
        val u = r.insert(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: throw IOException("no gallery")
        var whole = false
        try {
            (r.openOutputStream(u) ?: throw IOException("no gallery")).use { copy(h, i, it) }
            v.clear()
            v.put(MediaStore.MediaColumns.IS_PENDING, 0)
            if (r.update(u, v, null, null) != 1) throw IOException("no gallery")
            whole = true
        } finally {
            if (!whole) r.delete(u, null, null)
        }
    }

    private fun copy(h: Hearth, i: Item, out: OutputStream) {
        val b = ByteArray(64 * Packet.BIG)
        var at = 0
        while (true) {
            val n = h.read(i, at.toLong(), b, 0, b.size)
            if (n <= 0) break
            out.write(b, 0, n)
            at += n
        }
        if (at != i.size) throw IOException("incomplete")
    }
}
