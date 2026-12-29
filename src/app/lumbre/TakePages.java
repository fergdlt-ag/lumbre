package app.lumbre;

import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A copy of what we have, in a folder that the person chooses: one with the conversations and voices, and one with the photos and videos.
 * Android gives us that folder and no other. The copy is no longer sealed, and the screen says so.
 */
final class TakePages {
    static final int CODE = 7, PROOF = 8;
    private static final long PROVED = 5 * 60_000; // for how long a fingerprint is worth: the time to choose a folder
    private static Job job; // chosen, while Android asks for the folder. It outlives the screen

    private final MainActivity a;

    TakePages(MainActivity a) {
        this.a = a;
    }

    private static final class Job {
        Camp camp;
        boolean words, pictures;
        final Map<Long, String> circles = new LinkedHashMap<>();
        long proved;          // when the owner of the phone said yes
        volatile boolean stop;
        int texts, voices, media, there, missing;
    }

    /** What to take from this tribe. With a person: only what is between the two. */
    void ask(Camp c, int person) {
        Hearth h = c.hearth;
        Map<Long, String> all = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (Item i : h.circles()) {
            if (person != 0 && (i.family || i.list.length != 2 || !i.isFor(person))) continue;
            StringBuilder s = new StringBuilder(i.family ? a.getString(R.string.everybody) : "");
            if (!i.family) for (int p : i.list) if (p != h.me) s.append(s.length() > 0 ? ", " : "").append(c.called(p));
            String name = Page.safe(s.toString());
            if (!names.add(name.toLowerCase(java.util.Locale.ROOT))) names.add(name += String.format(" %04x", i.circle() & 0xFFFF)); // two people with one name
            if (i.family) { // first
                Map<Long, String> rest = new LinkedHashMap<>(all);
                all.clear();
                all.put(i.circle(), name);
                all.putAll(rest);
            } else all.put(i.circle(), name);
        }
        if (all.isEmpty()) {
            a.toast(R.string.take_none);
            return;
        }
        LinearLayout v = new LinearLayout(a);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(a.dp(24), a.dp(8), a.dp(24), 0);
        CheckBox words = box(v, a.getString(R.string.take_words)), pictures = box(v, a.getString(R.string.take_pictures));
        Map<Long, CheckBox> which = new LinkedHashMap<>();
        if (all.size() > 1) {
            line(v, R.string.take_which);
            for (Map.Entry<Long, String> e : all.entrySet()) which.put(e.getKey(), box(v, e.getValue()));
        }
        line(v, R.string.take_help);
        ScrollView s = new ScrollView(a);
        s.addView(v);
        String title = person != 0 ? c.called(person) : c.name();
        new AlertDialog.Builder(a).setTitle(a.getString(R.string.take_title, title)).setView(s).setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.take_where, (d, w) -> {
            Job j = new Job();
            j.camp = c;
            j.words = words.isChecked();
            j.pictures = pictures.isChecked();
            for (Map.Entry<Long, String> e : all.entrySet()) if (which.isEmpty() || which.get(e.getKey()).isChecked()) j.circles.put(e.getKey(), e.getValue());
            if (j.circles.isEmpty() || !j.words && !j.pictures) {
                a.toast(R.string.take_nothing);
                return;
            }
            job = j;
            prove();
        }).show();
    }

    /**
     * Everything we have leaves here at once, so an open phone in other hands is not enough: each time the owner puts a finger.
     * A phone without one asks for its PIN or pattern, and one without any lock exports nothing.
     */
    @SuppressWarnings("deprecation")
    private void prove() {
        KeyguardManager lock = a.getSystemService(KeyguardManager.class);
        if (!lock.isDeviceSecure()) {
            job = null;
            a.tell(R.string.take_lock);
            return;
        }
        if (Build.VERSION.SDK_INT < 30) {
            Intent i = lock.createConfirmDeviceCredentialIntent(a.getString(R.string.take), a.getString(R.string.take_prove));
            if (i != null) a.startActivityForResult(i, PROOF);
            return;
        }
        boolean finger = a.getSystemService(BiometricManager.class).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS;
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(a).setTitle(a.getString(R.string.take)).setDescription(a.getString(R.string.take_prove)).setConfirmationRequired(true)
                .setAllowedAuthenticators(finger ? BiometricManager.Authenticators.BIOMETRIC_STRONG : BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        if (finger) b.setNegativeButton(a.getString(android.R.string.cancel), a.getMainExecutor(), (d, w) -> job = null);
        b.build().authenticate(new CancellationSignal(), a.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                proved();
            }

            @Override
            public void onAuthenticationError(int code, CharSequence says) {
                job = null;
                if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED) a.toast(R.string.take_not_proved);
            }
        });
    }

    /** It is the owner. Now, where to? */
    void proved() {
        Job j = job;
        if (j == null) return;
        j.proved = SystemClock.elapsedRealtime();
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Pictures"));
        try {
            a.startActivityForResult(i, CODE);
        } catch (android.content.ActivityNotFoundException e) {
            a.toast(R.string.up_failed);
        }
    }

    private CheckBox box(LinearLayout v, String text) {
        CheckBox b = new CheckBox(a);
        b.setText(text);
        b.setTextSize(17);
        b.setChecked(true);
        b.setMinHeight(a.dp(48));
        v.addView(b);
        return b;
    }

    private void line(LinearLayout v, int text) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(15);
        t.setPadding(0, a.dp(14), 0, a.dp(6));
        v.addView(t);
    }

    /** The folder has been chosen. */
    void into(Uri tree) {
        Job j = job;
        job = null;
        if (j == null || j.proved == 0 || SystemClock.elapsedRealtime() - j.proved > PROVED) {
            a.toast(R.string.take_not_proved);
            return;
        }
        TextView far = new TextView(a);
        far.setPadding(a.dp(24), a.dp(16), a.dp(24), 0);
        far.setTextSize(17);
        far.setText(R.string.up_wait);
        AlertDialog d = new AlertDialog.Builder(a).setView(far).setCancelable(false).setNegativeButton(android.R.string.cancel, (x, y) -> j.stop = true).show();
        new Thread(() -> {
            boolean well = false;
            try {
                write(j, tree, (n, of) -> a.runOnUiThread(() -> far.setText(a.getString(R.string.take_far, n, of))));
                well = true;
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("lumbre", "take", e);
            }
            boolean fine = well;
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                d.dismiss();
                if (j.stop) return;
                String says = a.getString(R.string.take_done, j.texts, j.voices, j.media) + (j.there > 0 ? "\n\n" + a.getString(R.string.take_there, j.there) : "")
                        + (j.missing > 0 ? "\n\n" + a.getString(R.string.take_missing, j.missing) : "");
                new AlertDialog.Builder(a).setMessage(fine ? says : a.getString(R.string.take_failed)).setPositiveButton(android.R.string.ok, null).show();
            });
        }, "take").start();
    }

    private interface Far {
        void now(int n, int of);
    }

    private void write(Job j, Uri tree, Far far) throws IOException {
        Hearth h = j.camp.hearth;
        ContentResolver r = a.getContentResolver();
        Folder top = new Folder(r, tree, DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)));
        Folder home = (top.name().equals("Lumbre") ? top : top.folder("Lumbre")).folder(Page.safe(j.camp.name()));
        String wordsName = a.getString(R.string.take_words_folder), picturesName = a.getString(R.string.take_pictures_folder);
        Map<Long, List<Item>> all = new LinkedHashMap<>();
        int of = 0, n = 0;
        for (long circle : j.circles.keySet()) {
            all.put(circle, h.circle(circle, ""));
            of += all.get(circle).size();
        }
        for (Map.Entry<Long, List<Item>> e : all.entrySet()) {
            String name = j.circles.get(e.getKey());
            Folder voices = null, pictures = null; // only if there is something to put in them
            Page page = new Page(name + " \u00b7 " + j.camp.name());
            for (Item i : e.getValue()) {
                if (j.stop) return;
                if (n++ % 10 == 0) far.now(n, of);
                if (i.kind == Item.DELETED) continue;
                String who = j.camp.called(i.author), what = null, path = null, text = i.text;
                if (i.media()) {
                    boolean film = i.kind == Item.VIDEO;
                    if (text.isEmpty()) text = a.getString(film ? R.string.video : R.string.photo);
                    if (j.pictures) {
                        if (pictures == null) pictures = home.folder(picturesName).folder(name);
                        String file = Page.file(i.time, who, i.id, film ? ".mp4" : ".jpg");
                        boolean had = pictures.has(file, i.size);
                        if (had) j.there++;
                        else if (i.whole && pictures.write(file, film ? "video/mp4" : "image/jpeg", out -> pour(h, i, out))) j.media++;
                        else {
                            j.missing++;
                            file = null;
                        }
                        if (file != null) {
                            what = film ? "video" : "img";
                            path = "../" + picturesName + "/" + name + "/" + file;
                            if (i.text.isEmpty()) text = "";
                        }
                    }
                } else if (i.kind == Item.VOICE) {
                    text = a.getString(R.string.voice_note);
                    if (j.words && (i.length == 0 || i.length >= 5)) {
                        if (voices == null) voices = home.folder(wordsName).folder(name);
                        String file = Page.file(i.time, who, i.id, ".m4a");
                        if (voices.has(file, 0)) j.there++;
                        else {
                            byte[] voice = sound(h, i);
                            if (voice != null && voices.write(file, "application/octet-stream", out -> out.write(voice))) j.voices++;
                            else {
                                j.missing++;
                                text = a.getString(R.string.voice_gone);
                                file = null;
                            }
                        }
                        if (file != null) {
                            what = "audio";
                            path = name + "/" + file;
                            text = "";
                        }
                    }
                } else if (i.kind == Item.OUTING) text = a.getString(R.string.outing) + (text.isEmpty() ? "" : ": " + text);
                else if (i.kind != Item.TEXT) continue;
                page.add(i.time, who, i.author == h.me, text, what, path);
            }
            if (!j.words) continue;
            byte[] done = page.done();
            if (!home.folder(wordsName).write(name + ".html", "text/html", out -> out.write(done))) throw new IOException("no page");
            j.texts++;
        }
    }

    private static void pour(Hearth h, Item i, OutputStream out) throws IOException {
        byte[] b = new byte[64 * Packet.BIG];
        int at = 0;
        for (int n; (n = h.read(i, at, b, 0, b.length)) > 0; at += n) out.write(b, 0, n);
        if (at != i.size) throw new IOException("incomplete");
    }

    /** The file for one voice, or null if it is no longer here: voices are kept for a month. */
    private byte[] sound(Hearth h, Item i) throws IOException {
        Ear ear = new Ear(i);
        boolean some = false;
        for (int n = 0; n < i.length; n++) {
            byte[] one = h.sound(i, n);
            if (one != null) ear.offer(n, one);
            some |= one != null;
        }
        if (!some) return null;
        ear.over(i.length);
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        java.io.File file = java.io.File.createTempFile("voice", ".m4a", a.getCacheDir()); // Android's own writer wants a real file
        try {
            Voice.decode(ear, () -> false, () -> false, (b, n) -> {
                raw.write(b, 0, n);
                return n;
            });
            if (raw.size() == 0) return null;
            Voice.aac(raw.toByteArray(), file);
            return java.nio.file.Files.readAllBytes(file.toPath());
        } catch (InterruptedException e) {
            return null;
        } finally {
            file.delete();
        }
    }

    private interface Fill {
        void into(OutputStream out) throws IOException;
    }

    /** A folder that Android lets us write in. What is in it is asked once. */
    private static final class Folder {
        private final ContentResolver r;
        private final Uri tree, doc;
        private final Map<String, Uri> in = new HashMap<>();
        private final Map<String, Long> sizes = new HashMap<>();
        private final Map<String, Folder> open = new HashMap<>();

        Folder(ContentResolver r, Uri tree, Uri doc) throws IOException {
            this.r = r;
            this.tree = tree;
            this.doc = doc;
            String[] what = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE};
            try (Cursor c = r.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(doc)), what, null, null, null)) {
                while (c != null && c.moveToNext()) {
                    in.put(c.getString(1), DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)));
                    sizes.put(c.getString(1), c.isNull(2) ? -1 : c.getLong(2));
                }
            }
        }

        String name() {
            try (Cursor c = r.query(doc, new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                return c != null && c.moveToFirst() ? String.valueOf(c.getString(0)) : "";
            }
        }

        Folder folder(String name) throws IOException {
            Folder f = open.get(name);
            if (f != null) return f;
            Uri u = in.get(name);
            if (u == null) u = DocumentsContract.createDocument(r, doc, Document.MIME_TYPE_DIR, name);
            if (u == null) throw new IOException("no folder");
            open.put(name, f = new Folder(r, tree, u));
            return f;
        }

        /** Is it already here from another time? A size of 0: any, but not an empty one. */
        boolean has(String name, long size) {
            Long n = sizes.get(name);
            return n != null && (size == 0 ? n > 0 : n == size);
        }

        /** Whole, or not at all. */
        boolean write(String name, String kind, Fill fill) throws IOException {
            Uri u = in.get(name);
            if (u == null) u = DocumentsContract.createDocument(r, doc, kind, name);
            if (u == null) throw new IOException("no file");
            try (OutputStream out = r.openOutputStream(u, "wt")) {
                if (out == null) throw new IOException("closed");
                fill.into(out);
            } catch (IOException e) {
                try {
                    DocumentsContract.deleteDocument(r, u);
                } catch (IOException | RuntimeException x) { /* then it stays, too short, and is written again the next time */ }
                if ("incomplete".equals(e.getMessage())) return false;
                throw e;
            }
            in.put(name, u);
            return true;
        }
    }
}
