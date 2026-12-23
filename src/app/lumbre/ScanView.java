package app.lumbre;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.view.TextureView;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** The camera, looking for an invitation. Pictures are examined in memory and thrown away. */
@SuppressWarnings("deprecation") // the old camera API does this in 40 lines instead of 300
final class ScanView extends TextureView implements TextureView.SurfaceTextureListener {
    private final Consumer<Keys> found;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    int looks;
    Runnable onOld, onSlow;
    private Camera camera;
    private Camera.Size size;

    ScanView(Context c, Consumer<Keys> found) {
        super(c);
        this.found = found;
        setSurfaceTextureListener(this);
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) {
        try {
            camera = Camera.open();
            if (camera == null) return;
            Camera.Parameters p = camera.getParameters();
            for (Camera.Size z : p.getSupportedPreviewSizes())   // the largest up to 1280 wide
                if (z.width <= 1280 && (size == null || z.width * z.height > size.width * size.height)) size = z;
            if (size == null) size = p.getPreviewSize();
            p.setPreviewSize(size.width, size.height);
            List<String> focus = p.getSupportedFocusModes();
            String steady = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE;
            if (focus != null && focus.contains(steady)) p.setFocusMode(steady);
            camera.setParameters(p);
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(0, info);
            camera.setDisplayOrientation(info.orientation);      // the screen is always upright
            float wide = size.height, tall = size.width, fill = Math.max(w / wide, h / tall);
            setScaleX(wide * fill / w);                          // fill the screen without stretching
            setScaleY(tall * fill / h);
            camera.setPreviewTexture(s);
            camera.setPreviewCallbackWithBuffer(this::look);
            camera.addCallbackBuffer(new byte[size.width * size.height * 3 / 2 + 4096]);
            camera.startPreview();
        } catch (java.io.IOException | RuntimeException e) {
            android.util.Log.w("lumbre", "camera", e);
            close();
        }
    }

    private void look(byte[] picture, Camera from) {
        looks++;
        if (picture == null || worker.isShutdown()) return;
        int w = size.width, h = size.height;
        worker.execute(() -> {
            Keys k = Keys.fromBytes(Qr.read(picture, w, w, h)); // the first w*h bytes are the grey picture
            post(() -> {
                if (camera == null) return;
                if (k != null) {
                    close();
                    found.accept(k);
                } else camera.addCallbackBuffer(picture);
            });
        });
    }

    void close() {
        worker.shutdown();
        if (camera == null) return;
        camera.setPreviewCallbackWithBuffer(null);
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
