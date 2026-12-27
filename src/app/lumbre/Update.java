package app.lumbre;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLConnection;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Updates, built to survive the day somebody breaks into the project.
 * GitHub only stores files; it decides nothing. The guardian's phone watches every change there and is the first to
 * try a version. The others install only the exact file the guardian has approved. Android checks the signature too.
 */
final class Update {
    static final String REPO = "fergdlt-ag/lumbre";
    private static final String API = "https://api.github.com/repos/" + REPO;
    private static final int MOST = 8 << 20;
    static Tiles.Web web = Update::get; // the tests have their own
    static volatile boolean asking;     // Android has the file, and has not said yet what became of it

    static final class Change {
        String id, who, what;
        boolean strange; // unsigned, or by somebody we do not know
    }

    int latest;                                      // newest published version, 0 if none
    String commit = "";                              // the change it was built from
    final List<Change> changes = new ArrayList<>();  // newest first

    /** What does GitHub have? Called by the guardian's phone only. */
    static Update look() throws IOException {
        Update u = new Update();
        try {
            JSONArray all = new JSONArray(new String(web.get(API + "/commits?per_page=100"), UTF_8));
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.getJSONObject(i), commit = o.getJSONObject("commit"), author = o.optJSONObject("author");
                Change c = new Change();
                c.id = o.getString("sha");
                c.who = author == null ? commit.getJSONObject("author").getString("name") : author.getString("login");
                c.what = commit.getString("message").split("\n")[0];
                JSONObject proof = commit.optJSONObject("verification");
                boolean known = author != null && (c.who.equals("claude") || REPO.startsWith(c.who + "/"));
                c.strange = !known || proof == null || !proof.optBoolean("verified");
                u.changes.add(c);
            }
            JSONArray releases = new JSONArray(new String(web.get(API + "/releases?per_page=30"), UTF_8));
            for (int i = 0; i < releases.length(); i++) {
                JSONObject r = releases.getJSONObject(i);
                Matcher m = Pattern.compile("v1\\.([1-9][0-9]{0,8})").matcher(r.getString("tag_name"));
                if (r.optBoolean("prerelease") || !m.matches() || Integer.parseInt(m.group(1)) <= u.latest) continue;
                u.latest = Integer.parseInt(m.group(1));
                u.commit = r.optString("target_commitish");
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
        return u;
    }

    /** Is this change among those we can see? If not, there are others in between that we cannot. */
    boolean knows(String id) {
        for (Change c : changes) if (c.id.equals(id)) return true;
        return false;
    }

    static byte[] download(int version) throws IOException {
        return web.get("https://github.com/" + REPO + "/releases/download/v1." + version + "/Lumbre.apk");
    }

    static byte[] get(String url) throws IOException {
        URLConnection c = new URL(url).openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(20_000);
        c.setRequestProperty("User-Agent", "Lumbre");
        try (InputStream in = c.getInputStream()) {
            return read(in);
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) {
            out.write(b, 0, n);
            if (out.size() > MOST) throw new IOException("too big");
        }
        return out.toByteArray();
    }

    static String hash(byte[] file) {
        try {
            StringBuilder s = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(file)) s.append(String.format("%02x", b));
            return s.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("deprecation")
    static int version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    /** The version running here, named by its exact bytes. */
    static Approval installed(Context c) throws IOException {
        try (InputStream in = new FileInputStream(new File(c.getApplicationInfo().sourceDir))) {
            return new Approval(version(c), hash(read(in)));
        }
    }

    /** Hands the file to Android, which checks the signature and asks the person. The answer goes to Boot. */
    static void install(Context c, byte[] apk) throws IOException {
        asking = true;
        PackageInstaller all = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName()); // it can only ever replace Lumbre itself
        int id = all.createSession(p);
        try (PackageInstaller.Session s = all.openSession(id)) {
            try (OutputStream out = s.openWrite("lumbre", 0, apk.length)) {
                out.write(apk);
                s.fsync(out);
            }
            Intent answer = new Intent(c, Boot.class).setAction("installer");
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(c, 9, answer, flags).getIntentSender());
        }
    }
}
