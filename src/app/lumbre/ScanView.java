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
@SuppressWarnings("deprecation") // the old camera API does this in 40 lines instead of 300
final class ScanView extends TextureView implements TextureView.SurfaceTextureListener {
    Runnable onOld = () -> { };  // an invitation of another version of Lumbre
    Runnable onSlow = () -> { }; // ten seconds, and nothing yet
    int looks;                   // how many pictures have been examined

    private final Consumer<Keys> found;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Camera camera;
    private Bitmap picture;
    private int[] pixels;
    private byte[] grey;
    private boolean steady;

    ScanView(Context c, Consumer<Keys> found) {
        super(c);
        this.found = found;
        setSurfaceTextureListener(this);
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) {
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
            steady = focus == null || focus.contains(always) || !focus.contains(Camera.Parameters.FOCUS_MODE_AUTO);
            if (focus != null && focus.contains(always)) p.setFocusMode(always);
            else if (!steady) p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            camera.setParameters(p);
            camera.setDisplayOrientation(info.orientation);      // the screen is always upright
            boolean lying = info.orientation % 180 == 0;
            int wide = lying ? size.width : size.height, tall = lying ? size.height : size.width;
            float fill = Math.max(w / (float) wide, h / (float) tall);
            setScaleX(wide * fill / w);                          // fill the screen without stretching
            setScaleY(tall * fill / h);
            picture = Bitmap.createBitmap(wide, tall, Bitmap.Config.ARGB_8888);
            pixels = new int[wide * tall];
            grey = new byte[wide * tall];
            camera.setPreviewTexture(s);
            camera.startPreview();
            postDelayed(this::look, 300);
            postDelayed(() -> {
                if (camera != null) onSlow.run();
            }, 10_000);
        } catch (java.io.IOException | RuntimeException e) {
            android.util.Log.w("lumbre", "camera", e);
            close();
        }
    }

    private void look() {
        if (camera == null) return;
        if (!steady && looks % 12 == 0) try {
            camera.autoFocus((yes, c) -> { });
        } catch (RuntimeException e) {
            // It is still busy with the last time.
        }
        getBitmap(picture);
        worker.execute(() -> {
            byte[] raw = null;
            try {
                int w = picture.getWidth(), h = picture.getHeight();
                picture.getPixels(pixels, 0, w, 0, 0, w, h);
                for (int i = 0; i < pixels.length; i++) grey[i] = (byte) ((pixels[i] >> 16 & 255) + 2 * (pixels[i] >> 8 & 255) + (pixels[i] & 255) >> 2);
                raw = Qr.read(grey, w, w, h);
            } catch (RuntimeException e) {
                android.util.Log.w("lumbre", "scan", e); // the next picture may do
            }
            Keys k = Keys.fromBytes(raw);
            boolean old = k == null && raw != null && raw.length > 3 && raw[0] == 'L' && raw[1] == 'B' && raw[2] == 'R';
            post(() -> {
                if (camera == null) return;
                looks++;
                if (k != null) {
                    close();
                    found.accept(k);
                    return;
                }
                if (old) onOld.run();
                postDelayed(this::look, 80);
            });
        });
    }

    void close() {
        worker.shutdown();
        if (camera == null) return;
        camera.stopPreview();
        camera.release();
        camera = null;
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
