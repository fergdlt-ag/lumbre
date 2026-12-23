package app.lumbre;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.media.MediaCodec;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.LruCache;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/**
 * Photos and videos before they leave and after they arrive. Everything is drawn anew or copied track by track,
 * so the place where it was taken, which phones like to write inside, never goes along.
 */
final class Pictures {
    private static final int LONG = 1600; // pixels on the long side

    /** Small versions of what is on the screen. In memory only. */
    static final LruCache<Long, Bitmap> SMALL = new LruCache<Long, Bitmap>(24 << 20) {
        @Override
        protected int sizeOf(Long id, Bitmap b) {
            return b.getByteCount();
        }
    };

    static Bitmap fromGallery(Context c, Uri u) throws IOException {
        ContentResolver r = c.getContentResolver();
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = r.openInputStream(u)) {
            BitmapFactory.decodeStream(in, null, o);
        }
        reduce(o, LONG);
        Bitmap b;
        try (InputStream in = r.openInputStream(u)) {
            b = BitmapFactory.decodeStream(in, null, o);
        }
        if (b == null) throw new IOException("not a picture");
        int turn = 0;
        try (InputStream in = r.openInputStream(u)) {
            int e = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
            turn = e == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : e == ExifInterface.ORIENTATION_ROTATE_180 ? 180 : e == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
        } catch (IOException | RuntimeException e) {
            // It does not say which way is up.
        }
        return fit(b, turn);
    }

    static Bitmap fromCamera(byte[] jpeg, int turn) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        reduce(o, LONG);
        return fit(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o), turn);
    }

    /** What the QR in a picture says, or null. Tried at two sizes: large for a small code, small for a blurred one. */
    static byte[] invitation(Bitmap b) {
        for (int most : new int[]{1600, 800}) {
            float s = Math.min(1f, most / (float) Math.max(b.getWidth(), b.getHeight()));
            Bitmap c = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * s), Math.round(b.getHeight() * s), true);
            int w = c.getWidth(), h = c.getHeight();
            int[] pixels = new int[w * h];
            c.getPixels(pixels, 0, w, 0, 0, w, h);
            byte[] r = Qr.read(grey(pixels, new byte[w * h]), w, w, h);
            if (r != null) return r;
        }
        return null;
    }

    static byte[] grey(int[] pixels, byte[] out) {
        for (int i = 0; i < pixels.length; i++) out[i] = (byte) ((pixels[i] >> 16 & 255) + 2 * (pixels[i] >> 8 & 255) + (pixels[i] & 255) >> 2);
        return out;
    }

    private static void reduce(BitmapFactory.Options o, int most) {
        o.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= most) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
    }

    private static Bitmap fit(Bitmap b, int turn) {
        float s = Math.min(1f, LONG / (float) Math.max(b.getWidth(), b.getHeight()));
        Matrix m = new Matrix();
        m.postScale(s, s);
        m.postRotate(turn);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    static byte[] jpeg(Bitmap b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 80, out);
        return out.toByteArray();
    }

    /** A photo, or the first moment of a video, no larger than needed. Null if it cannot be shown. */
    static Bitmap show(Hearth h, Item i, int most) {
        try {
            if (i.kind == Item.VIDEO) {
                Bitmap b = poster(source(h, i));
                if (b == null) return null;
                float s = Math.min(1f, most / (float) Math.max(b.getWidth(), b.getHeight()));
                return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * s)), Math.max(1, Math.round(b.getHeight() * s)), true);
            }
            byte[] all = new byte[i.size];
            if (h.read(i, 0, all, 0, all.length) != all.length) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(all, 0, all.length, o);
            reduce(o, most);
            return BitmapFactory.decodeByteArray(all, 0, all.length, o);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Lets Android's player read a video that stays sealed on the disk. */
    static MediaDataSource source(Hearth h, Item i) {
        return new MediaDataSource() {
            @Override
            public int readAt(long at, byte[] into, int offset, int size) {
                return h.read(i, at, into, offset, size);
            }

            @Override
            public long getSize() {
                return i.size;
            }

            @Override
            public void close() { }
        };
    }

    private static Bitmap poster(MediaDataSource s) {
        MediaMetadataRetriever m = new MediaMetadataRetriever();
        try {
            m.setDataSource(s);
            return m.getFrameAtTime(0);
        } finally {
            free(m);
        }
    }

    /** {width, height, turn}, and the first picture of a video file. */
    static Object[] describe(String path) {
        MediaMetadataRetriever m = new MediaMetadataRetriever();
        try {
            m.setDataSource(path);
            Bitmap b = m.getFrameAtTime(0);
            return b == null ? null : new Object[]{b.getWidth(), b.getHeight(), b};
        } catch (RuntimeException e) {
            return null;
        } finally {
            free(m);
        }
    }

    private static void free(MediaMetadataRetriever m) {
        try {
            m.release();
        } catch (IOException | RuntimeException e) {
            // Nothing else to do.
        }
    }

    /** Copies picture and sound of a video from the gallery, and leaves out everything else it says. */
    static void clean(Context c, Uri u, File to) throws IOException {
        MediaExtractor in = new MediaExtractor();
        MediaMuxer out = new MediaMuxer(to.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            in.setDataSource(c, u, null);
            int[] track = new int[in.getTrackCount()];
            int most = 1 << 20;
            for (int i = 0; i < track.length; i++) {
                MediaFormat f = in.getTrackFormat(i);
                String kind = f.getString(MediaFormat.KEY_MIME);
                track[i] = -1;
                if (kind == null || !kind.startsWith("video/") && !kind.startsWith("audio/")) continue;
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) most = Math.max(most, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
                if (f.containsKey(MediaFormat.KEY_ROTATION)) out.setOrientationHint(f.getInteger(MediaFormat.KEY_ROTATION));
                track[i] = out.addTrack(f);
                in.selectTrack(i);
            }
            out.start();
            ByteBuffer b = ByteBuffer.allocate(most);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long total = 0;
            for (int n; (n = in.readSampleData(b, 0)) >= 0; in.advance()) {
                total += n;
                if (total > Item.MOST) throw new IOException("too big");
                boolean key = (in.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
                info.set(0, n, in.getSampleTime(), key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                out.writeSampleData(track[in.getSampleTrackIndex()], b, info);
            }
            out.stop();
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new IOException(e);
        } finally {
            in.release();
            out.release();
        }
    }

    /** Puts a copy in the phone's gallery, where the person can do with it as they like. Needs Android 10. */
    static void save(Context c, Hearth h, Item i) throws IOException {
        if (Build.VERSION.SDK_INT < 29) throw new IOException("Android 10");
        boolean video = i.kind == Item.VIDEO;
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, "Lumbre " + new java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.ROOT).format(new java.util.Date(i.time)));
        v.put(MediaStore.MediaColumns.MIME_TYPE, video ? "video/mp4" : "image/jpeg");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, video ? "Movies/Lumbre" : "Pictures/Lumbre");
        ContentResolver r = c.getContentResolver();
        Uri u = r.insert(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new IOException("no gallery");
        try (OutputStream out = r.openOutputStream(u)) {
            byte[] b = new byte[64 * Packet.BIG];
            int at = 0;
            for (int n; (n = h.read(i, at, b, 0, b.length)) > 0; at += n) out.write(b, 0, n);
            if (at != i.size) throw new IOException("incomplete");
        }
    }
}
