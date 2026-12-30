@file:Suppress("DEPRECATION") // the old camera API: a third of the code, and it works on every Android we support

package app.lumbre

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.media.MediaRecorder
import android.util.Log
import android.view.TextureView
import java.io.File
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.max

/** The camera, for photos and for videos of up to a minute, in a size that travels well (about 9 MB a minute). */
class CameraView(c: Context) : TextureView(c), TextureView.SurfaceTextureListener {
    @JvmField var onFull = Runnable { } // a minute has gone by

    private var camera: Camera? = null
    private var info = Camera.CameraInfo()
    private var recorder: MediaRecorder? = null
    private var facing = Camera.CameraInfo.CAMERA_FACING_BACK
    private var busy = false

    init {
        surfaceTextureListener = this
    }

    private fun begin(s: SurfaceTexture, w: Int, h: Int) {
        try {
            var id = 0
            info = Camera.CameraInfo()
            for (i in 0 until Camera.getNumberOfCameras()) {
                Camera.getCameraInfo(i, info)
                if (info.facing == facing) id = i
            }
            Camera.getCameraInfo(id, info)
            val cam = Camera.open(id)
            camera = cam
            val p = cam.parameters
            val view = best(p.supportedPreviewSizes, 960)!!
            val photo = best(p.supportedPictureSizes, 1600)!!
            p.setPreviewSize(view.width, view.height)
            p.setPictureSize(photo.width, photo.height)
            val steady = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            if (p.supportedFocusModes?.contains(steady) == true) p.focusMode = steady
            cam.parameters = p
            val front = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT
            cam.setDisplayOrientation(if (front) (360 - info.orientation) % 360 else info.orientation)
            val wide = view.height.toFloat()
            val tall = view.width.toFloat()
            val fill = max(w / wide, h / tall)
            scaleX = wide * fill / w
            scaleY = tall * fill / h
            cam.setPreviewTexture(s)
            cam.startPreview()
        } catch (e: Exception) {
            Log.w("lumbre", "camera", e)
            close()
        }
    }

    /** The smallest 4:3 size that is at least this wide, or else the largest there is. */
    private fun best(all: List<Camera.Size>, wide: Int): Camera.Size? =
        all.filter { it.width >= wide && abs(it.width * 3 - it.height * 4) < 32 }.minByOrNull { it.width } ?: all.maxByOrNull { it.width * it.height }

    fun flip() {
        if (recorder != null || busy) return
        facing = if (facing == Camera.CameraInfo.CAMERA_FACING_BACK) Camera.CameraInfo.CAMERA_FACING_FRONT else Camera.CameraInfo.CAMERA_FACING_BACK
        close()
        if (isAvailable) begin(surfaceTexture!!, width, height)
    }

    fun photo(then: Consumer<Bitmap>) {
        val cam = camera
        if (cam == null || busy || recorder != null) return
        busy = true
        val turn = info.orientation
        try {
            cam.takePicture(null, null) { jpeg, _ ->
                busy = false
                Thread({
                    val b = Pictures.fromCamera(jpeg, turn)
                    post { then.accept(b) }
                }, "photo").start()
            }
        } catch (e: RuntimeException) {
            busy = false
        }
    }

    /** False if the camera will not record. */
    fun record(to: File): Boolean {
        val cam = camera
        if (cam == null || busy || recorder != null) return false
        val r = MediaRecorder()
        try {
            val p = cam.parameters
            val z = best(p.supportedVideoSizes ?: p.supportedPreviewSizes, 640)!!
            cam.unlock()
            r.setCamera(cam)
            r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            r.setVideoSource(MediaRecorder.VideoSource.CAMERA)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setVideoSize(z.width, z.height)
            r.setVideoFrameRate(30)
            r.setVideoEncodingBitRate(1_200_000)
            r.setAudioSamplingRate(44_100)
            r.setAudioEncodingBitRate(64_000)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setOrientationHint(info.orientation)
            r.setMaxDuration(60_000)
            r.setOnInfoListener { _, what, _ -> if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) onFull.run() }
            r.setOutputFile(to.path)
            r.prepare()
            r.start()
            recorder = r
            return true
        } catch (e: Exception) {
            Log.w("lumbre", "recorder", e)
            r.release()
            lock()
            return false
        }
    }

    /** The camera is ours again. */
    private fun lock() {
        try {
            camera!!.lock()
        } catch (e: RuntimeException) {
            close()
        }
    }

    /** False if there is nothing worth keeping, for instance after a touch that was too short. */
    fun done(): Boolean {
        val r = recorder ?: return false
        recorder = null
        val good = try {
            r.stop()
            true
        } catch (e: RuntimeException) {
            false
        }
        r.release()
        lock()
        return good
    }

    fun close() {
        done()
        busy = false
        val cam = camera ?: return
        cam.stopPreview()
        cam.release()
        camera = null
    }

    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) = begin(s, w, h)

    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
        close()
        return true
    }

    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}

    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
}
