package app.lumbre;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.File;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Keeps the family secret and messages on this phone, locked with a key that never leaves the phone's secure hardware. */
final class Vault {
    private static final String NAME = "lumbre";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    // Each tribe has a number on this phone. The first one is 0, and keeps the names it had when there was only one.

    private static String of(String what, int id) {
        return id == 0 ? what : what + "." + id;
    }

    /** The tribes on this phone, in the order in which they came. */
    static List<Integer> camps(Context c) {
        List<Integer> all = new ArrayList<>();
        String s = prefs(c).getString("camps", prefs(c).contains("family") ? "0" : "");
        for (String n : s.split(",")) if (!n.isEmpty()) all.add(Integer.parseInt(n));
        return all;
    }

    private static void camps(Context c, List<Integer> all) {
        StringBuilder s = new StringBuilder();
        for (int id : all) s.append(s.length() > 0 ? "," : "").append(id);
        prefs(c).edit().putString("camps", s.toString()).commit();
    }

    /** A number for one more. Whatever an earlier one left there, perhaps from an older version, goes. */
    static int fresh(Context c) {
        int id = 0;
        for (int one : camps(c)) id = Math.max(id, one + 1);
        wipe(c, id);
        return id;
    }

    static void save(Context c, int id, Keys keys) {
        try {
            prefs(c).edit().putString(of("family", id), Base64.encodeToString(lock(keys.toBytes()), Base64.NO_WRAP)).commit();
        } catch (GeneralSecurityException | java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        List<Integer> all = camps(c);
        if (all.contains(id)) return;
        all.add(id);
        camps(c, all);
    }

    static Keys load(Context c, int id) {
        try {
            byte[] all = Base64.decode(prefs(c).getString(of("family", id), ""), Base64.NO_WRAP);
            return all.length < 13 ? null : Keys.fromBytes(unlock(all));
        } catch (GeneralSecurityException | java.io.IOException | RuntimeException e) {
            return null; // the phone's lock was reset: join again by QR
        }
    }

    /** Is there any tribe on this phone? */
    static boolean any(Context c) {
        for (int id : camps(c)) if (load(c, id) != null) return true;
        return false;
    }

    static final int MAPS = -1; // not a tribe: the maps we have seen

    private static File place(Context c, int id) {
        return new File(c.getFilesDir(), id == MAPS ? "maps" : of("hearth", id));
    }

    /** The files of one tribe. Their key is random, and locked by the one in the secure hardware. */
    static Disk disk(Context c, int id) {
        String name = id == MAPS ? "disk.maps" : of("disk", id);
        byte[] key;
        try {
            byte[] all = Base64.decode(prefs(c).getString(name, ""), Base64.NO_WRAP);
            if (all.length > 12) key = unlock(all);
            else if (id == MAPS && prefs(c).contains("disk")) { // up to 1.35 the maps lay among the messages: they move as they are
                prefs(c).edit().putString(name, prefs(c).getString("disk", "")).commit();
                File[] old = place(c, 0).listFiles((d, n) -> n.startsWith("map-"));
                place(c, MAPS).mkdirs();
                if (old != null) for (File f : old) f.renameTo(new File(place(c, MAPS), f.getName()));
                return disk(c, id);
            } else {
                key = Keys.random(32);
                prefs(c).edit().putString(name, Base64.encodeToString(lock(key), Base64.NO_WRAP)).commit();
            }
        } catch (GeneralSecurityException | java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        return new Disk(place(c, id), key);
    }

    private static void empty(File dir) {
        File[] all = dir.listFiles();
        if (all != null) for (File f : all) f.delete();
    }

    private static void wipe(Context c, int id) {
        empty(place(c, id));
        SharedPreferences.Editor e = prefs(c).edit();
        for (String k : prefs(c).getAll().keySet()) if (k.startsWith("plugin." + id + ".")) e.remove(k);
        e.remove(of("disk", id)).remove(of("family", id)).remove("camp." + id).remove("camp.ears." + id).remove("camp.pin." + id).remove("talk." + id).commit();
    }

    /** Before the first tribe: whatever an old or damaged one left behind goes. */
    static void sweep(Context c) {
        SharedPreferences.Editor e = prefs(c).edit().remove("camps");
        for (String k : prefs(c).getAll().keySet()) if (k.startsWith("camp.") || k.startsWith("talk.") || k.startsWith("plugin.") || k.startsWith("family") || k.startsWith("disk")) e.remove(k);
        e.commit();
        File[] all = c.getFilesDir().listFiles();
        if (all != null) for (File f : all) if (f.isDirectory() && (f.getName().startsWith("hearth") || f.getName().equals("maps"))) empty(f);
    }

    /** One tribe goes, and the others stay. */
    static void forget(Context c, int id) {
        wipe(c, id);
        List<Integer> all = camps(c);
        all.remove((Integer) id);
        camps(c, all);
    }

    static void clear(Context c) {
        sweep(c);
        prefs(c).edit().clear().commit();
        try {
            KeyStore s = KeyStore.getInstance("AndroidKeyStore");
            s.load(null);
            s.deleteEntry(NAME);
        } catch (GeneralSecurityException | java.io.IOException e) {
            // The sealed copy above is gone already.
        }
    }

    private static byte[] lock(byte[] plain) throws GeneralSecurityException, java.io.IOException {
        Cipher k = Cipher.getInstance("AES/GCM/NoPadding");
        k.init(Cipher.ENCRYPT_MODE, hardwareKey());
        byte[] iv = k.getIV(), body = k.doFinal(plain);
        return ByteBuffer.allocate(iv.length + body.length).put(iv).put(body).array();
    }

    private static byte[] unlock(byte[] all) throws GeneralSecurityException, java.io.IOException {
        Cipher k = Cipher.getInstance("AES/GCM/NoPadding");
        k.init(Cipher.DECRYPT_MODE, hardwareKey(), new GCMParameterSpec(128, all, 0, 12));
        return k.doFinal(all, 12, all.length - 12);
    }

    private static SecretKey hardwareKey() throws GeneralSecurityException, java.io.IOException {
        KeyStore s = KeyStore.getInstance("AndroidKeyStore");
        s.load(null);
        SecretKey k = (SecretKey) s.getKey(NAME, null);
        if (k != null) return k;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }

    /** Of this Lumbre. */
    @SuppressWarnings("deprecation")
    static int version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return 0;
        }
    }
}
