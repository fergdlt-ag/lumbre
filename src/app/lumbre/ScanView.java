package app.lumbre;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.view.TextureView;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * The camera, looking for an invitation. It examines the very picture that is on the screen, a few times a second: some
 * phones never deliver pictures in any other way, and what the person sees is what Lumbre sees. Nothing is kept.
 */
@SuppressWarnings("deprecation")
final class ScanView extends TextureView implements TextureView.SurfaceTextureListener {
    Runnable onOld = () -> { };  // an invitation of another version of Lumbre
    Runnable onSlow = () -> { }; // ten seconds, and nothing yet
    volatile int looks;                   // how many pictures have been examined

    private final Consumer<Keys> found;
    private Camera camera;
    private Session session;

    ScanView(Context c, Consumer<Keys> found) {
        super(c);
        this.found = found;
        setSurfaceTextureListener(this);
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) {
        close();
        looks = 0;
        try {
            int back = 0;
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = Camera.getNumberOfCameras() - 1; i >= 0; i--) {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) back = i;
            }
            Camera.getCameraInfo(back, info);
            camera = Camera.open(back);
            Camera.Parameters p = camera.getParameters();
            Camera.Size size = null;
            for (Camera.Size z : p.getSupportedPreviewSizes())   // the largest up to 1280 wide
                if (z.width <= 1280 && (size == null || z.width * z.height > size.width * size.height)) size = z;
            if (size == null) size = p.getPreviewSize();
            p.setPreviewSize(size.width, size.height);
            List<String> focus = p.getSupportedFocusModes();
            String always = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE;
            boolean steady = focus == null || focus.contains(always) || !focus.contains(Camera.Parameters.FOCUS_MODE_AUTO);
            if (focus != null && focus.contains(always)) p.setFocusMode(always);
            else if (!steady) p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            camera.setParameters(p);
            camera.setDisplayOrientation(info.orientation);      // the screen is always upright
            boolean lying = info.orientation % 180 == 0;
            int wide = lying ? size.width : size.height, tall = lying ? size.height : size.width;
            float fill = Math.max(w / (float) wide, h / (float) tall);
            setScaleX(wide * fill / w);                          // fill the screen without stretching
            setScaleY(tall * fill / h);
            camera.setPreviewTexture(s);
            camera.startPreview();
            session = new Session(wide, tall, steady);
            postDelayed(session, 300);
            postDelayed(session.slow, 10_000);
        } catch (java.io.IOException | RuntimeException e) {
            android.util.Log.w("lumbre", "camera", e);
            close();
        }
    }

    // A surface may disappear during decode and return on this same view.
    // The old worker keeps its own buffers until it finishes.
    private final class Session implements Runnable {
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        final Bitmap picture;
        final int[] pixels;
        final byte[] grey;
        final boolean steady;
        final Runnable slow = () -> {
            if (session == this) onSlow.run();
        };

        Session(int w, int h, boolean steady) {
            picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            pixels = new int[w * h];
            grey = new byte[w * h];
            this.steady = steady;
        }

        @Override
        public void run() {
            if (session != this) return;
            if (!steady && looks % 12 == 0) try {
                camera.autoFocus((yes, c) -> { });
            } catch (RuntimeException e) {
                // It is still busy with the last time.
            }
            if (!isAvailable()) return;
            try {
                getBitmap(picture);
            } catch (IllegalStateException e) {
                postDelayed(this, 80);
                return;
            }
            worker.execute(this::decode);
        }

        private void decode() {
            byte[] raw = null;
            try {
                int w = picture.getWidth(), h = picture.getHeight();
                picture.getPixels(pixels, 0, w, 0, 0, w, h);
                raw = Qr.read(Pictures.grey(pixels, grey), w, w, h);
            } catch (RuntimeException e) {
                android.util.Log.w("lumbre", "scan", e);
            }
            Keys k = Keys.fromBytes(raw);
            boolean old = k == null && Keys.ours(raw);
            post(() -> {
                if (session != this) return;
                looks++;
                if (k != null) {
                    close();
                    found.accept(k);
                    return;
                }
                if (old) onOld.run();
                postDelayed(this, 80);
            });
        }
    }

    void close() {
        Session previous = session;
        session = null;
        if (previous != null) {
            removeCallbacks(previous);
            removeCallbacks(previous.slow);
            previous.worker.shutdown();
        }
        Camera old = camera;
        camera = null;
        if (old == null) return;
        try {
            old.stopPreview();
        } catch (RuntimeException e) {
            android.util.Log.w("lumbre", "stop preview", e);
        } finally {
            old.release();
        }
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
