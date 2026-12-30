@file:Suppress("DEPRECATION") // see CameraView

package app.lumbre

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.util.Log
import android.view.TextureView
import java.util.concurrent.Executors
import java.util.function.Consumer
import kotlin.math.max

/**
 * The camera, looking for an invitation. It examines the very picture that is on the screen, a few times a second: some
 * phones never deliver pictures in any other way, and what the person sees is what Lumbre sees. Nothing is kept.
 */
class ScanView(c: Context, private val found: Consumer<Keys>) : TextureView(c), TextureView.SurfaceTextureListener {
    @JvmField var onOld = Runnable { }  // an invitation of another version of Lumbre
    @JvmField var onSlow = Runnable { } // ten seconds, and nothing yet
    @Volatile @JvmField var looks = 0   // how many pictures have been examined

    private var camera: Camera? = null
    private var session: Session? = null

    init {
        surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
        close()
        looks = 0
        try {
            var back = 0
            val info = Camera.CameraInfo()
            for (i in Camera.getNumberOfCameras() - 1 downTo 0) {
                Camera.getCameraInfo(i, info)
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) back = i
            }
            Camera.getCameraInfo(back, info)
            val cam = Camera.open(back)
            camera = cam
            val p = cam.parameters
            val size = p.supportedPreviewSizes.filter { it.width <= 1280 }.maxByOrNull { it.width * it.height } ?: p.previewSize
            p.setPreviewSize(size.width, size.height)
            val focus: List<String>? = p.supportedFocusModes
            val always = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            val steady = focus == null || focus.contains(always) || !focus.contains(Camera.Parameters.FOCUS_MODE_AUTO)
            if (focus != null && focus.contains(always)) p.focusMode = always
            else if (!steady) p.focusMode = Camera.Parameters.FOCUS_MODE_AUTO
            cam.parameters = p
            cam.setDisplayOrientation(info.orientation)     // the screen is always upright
            val lying = info.orientation % 180 == 0
            val wide = if (lying) size.width else size.height
            val tall = if (lying) size.height else size.width
            val fill = max(w / wide.toFloat(), h / tall.toFloat())
            scaleX = wide * fill / w                        // fill the screen without stretching
            scaleY = tall * fill / h
            cam.setPreviewTexture(s)
            cam.startPreview()
            val now = Session(wide, tall, steady)
            session = now
            postDelayed(now, 300)
            postDelayed(now.slow, 10_000)
        } catch (e: Exception) {
            Log.w("lumbre", "camera", e)
            close()
        }
    }

    // A surface may disappear during decode and return on this same view.
    // The old worker keeps its own buffers until it finishes.
    private inner class Session(w: Int, h: Int, private val steady: Boolean) : Runnable {
        val worker = Executors.newSingleThreadExecutor()
        val slow = Runnable { if (session === this) onSlow.run() }
        private val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        private val pixels = IntArray(w * h)
        private val grey = ByteArray(w * h)

        override fun run() {
            if (session !== this) return
            if (!steady && looks % 12 == 0) try {
                camera?.autoFocus { _, _ -> }
            } catch (e: RuntimeException) {
                // It is still busy with the last time.
            }
            if (!isAvailable) return
            try {
                getBitmap(picture)
            } catch (e: IllegalStateException) {
                postDelayed(this, 80)
                return
            }
            worker.execute { decode() }
        }

        private fun decode() {
            val raw = try {
                val w = picture.width
                val h = picture.height
                picture.getPixels(pixels, 0, w, 0, 0, w, h)
                Qr.read(Pictures.grey(pixels, grey), w, w, h)
            } catch (e: RuntimeException) {
                Log.w("lumbre", "scan", e)
                null
            }
            val k = Keys.fromBytes(raw)
            val old = k == null && Keys.ours(raw)
            post { answer(k, old) }
        }

        private fun answer(k: Keys?, old: Boolean) {
            if (session !== this) return
            looks++
            if (k != null) {
                close()
                found.accept(k)
                return
            }
            if (old) onOld.run()
            postDelayed(this, 80)
        }
    }

    fun close() {
        val previous = session
        session = null
        if (previous != null) {
            removeCallbacks(previous)
            removeCallbacks(previous.slow)
            previous.worker.shutdown()
        }
        val old = camera ?: return
        camera = null
        try {
            old.stopPreview()
        } catch (e: RuntimeException) {
            Log.w("lumbre", "stop preview", e)
        } finally {
            old.release()
        }
    }

    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
        close()
        return true
    }

    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}

    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
}
