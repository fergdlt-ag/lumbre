package app.lumbre;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.media.MediaRecorder;
import android.view.TextureView;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/** The camera, for photos and for videos of up to a minute, in a size that travels well (about 9 MB a minute). */
@SuppressWarnings("deprecation") // the old camera API: a third of the code, and it works on every Android we support
final class CameraView extends TextureView implements TextureView.SurfaceTextureListener {
    Runnable onFull = () -> { }; // a minute has gone by

    private Camera camera;
    private Camera.CameraInfo info;
    private MediaRecorder recorder;
    private int facing = Camera.CameraInfo.CAMERA_FACING_BACK;
    private boolean busy;

    CameraView(Context c) {
        super(c);
        setSurfaceTextureListener(this);
    }

    private void open(SurfaceTexture s, int w, int h) {
        try {
            int id = 0;
            info = new Camera.CameraInfo();
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == facing) id = i;
            }
            Camera.getCameraInfo(id, info);
            camera = Camera.open(id);
            Camera.Parameters p = camera.getParameters();
            Camera.Size view = best(p.getSupportedPreviewSizes(), 960), photo = best(p.getSupportedPictureSizes(), 1600);
            p.setPreviewSize(view.width, view.height);
            p.setPictureSize(photo.width, photo.height);
            List<String> focus = p.getSupportedFocusModes();
            String steady = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE;
            if (focus != null && focus.contains(steady)) p.setFocusMode(steady);
            camera.setParameters(p);
            boolean front = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT;
            camera.setDisplayOrientation(front ? (360 - info.orientation) % 360 : info.orientation);
            float wide = view.height, tall = view.width, fill = Math.max(w / wide, h / tall);
            setScaleX(wide * fill / w);
            setScaleY(tall * fill / h);
            camera.setPreviewTexture(s);
            camera.startPreview();
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("lumbre", "camera", e);
            close();
        }
    }

    /** The smallest 4:3 size that is at least this wide, or else the largest there is. */
    private static Camera.Size best(List<Camera.Size> all, int wide) {
        Camera.Size good = null, large = null;
        for (Camera.Size z : all) {
            if (large == null || z.width * z.height > large.width * large.height) large = z;
            if (z.width >= wide && Math.abs(z.width * 3 - z.height * 4) < 32 && (good == null || z.width < good.width)) good = z;
        }
        return good != null ? good : large;
    }

    void flip() {
        if (recorder != null || busy) return;
        facing = facing == Camera.CameraInfo.CAMERA_FACING_BACK ? Camera.CameraInfo.CAMERA_FACING_FRONT : Camera.CameraInfo.CAMERA_FACING_BACK;
        close();
        if (isAvailable()) open(getSurfaceTexture(), getWidth(), getHeight());
    }

    void photo(Consumer<Bitmap> then) {
        if (camera == null || busy || recorder != null) return;
        busy = true;
        int turn = info.orientation;
        try {
            camera.takePicture(null, null, (jpeg, c) -> {
                busy = false;
                new Thread(() -> {
                    Bitmap b = Pictures.fromCamera(jpeg, turn);
                    post(() -> then.accept(b));
                }, "photo").start();
            });
        } catch (RuntimeException e) {
            busy = false;
        }
    }

    /** False if the camera will not record. */
    boolean record(File to) {
        if (camera == null || busy || recorder != null) return false;
        MediaRecorder r = new MediaRecorder();
        try {
            Camera.Parameters p = camera.getParameters();
            List<Camera.Size> sizes = p.getSupportedVideoSizes();
            Camera.Size z = best(sizes != null ? sizes : p.getSupportedPreviewSizes(), 640);
            camera.unlock();
            r.setCamera(camera);
            r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
            r.setVideoSource(MediaRecorder.VideoSource.CAMERA);
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            r.setVideoSize(z.width, z.height);
            r.setVideoFrameRate(30);
            r.setVideoEncodingBitRate(1_200_000);
            r.setAudioSamplingRate(44_100);
            r.setAudioEncodingBitRate(64_000);
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setOrientationHint(info.orientation);
            r.setMaxDuration(60_000);
            r.setOnInfoListener((x, what, extra) -> {
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) onFull.run();
            });
            r.setOutputFile(to.getPath());
            r.prepare();
            r.start();
            recorder = r;
            return true;
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("lumbre", "recorder", e);
            r.release();
            try {
                camera.lock();
            } catch (RuntimeException f) {
                close();
            }
            return false;
        }
    }

    /** False if there is nothing worth keeping, for instance after a touch that was too short. */
    boolean done() {
        MediaRecorder r = recorder;
        if (r == null) return false;
        recorder = null;
        boolean good = true;
        try {
            r.stop();
        } catch (RuntimeException e) {
            good = false;
        }
        r.release();
        try {
            camera.lock();
        } catch (RuntimeException e) {
            close();
        }
        return good;
    }

    void close() {
        done();
        busy = false;
        if (camera == null) return;
        camera.stopPreview();
        camera.release();
        camera = null;
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) {
        open(s, w, h);
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture s) {
        close();
        return true;
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture s) { }
}
