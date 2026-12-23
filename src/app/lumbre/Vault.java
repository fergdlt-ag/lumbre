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

    static void save(Context c, Keys keys) {
        try {
            prefs(c).edit().putString("family", Base64.encodeToString(lock(keys.toBytes()), Base64.NO_WRAP)).commit();
        } catch (GeneralSecurityException | java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static Keys load(Context c) {
        try {
            byte[] all = Base64.decode(prefs(c).getString("family", ""), Base64.NO_WRAP);
            return all.length < 13 ? null : Keys.fromBytes(unlock(all));
        } catch (GeneralSecurityException | java.io.IOException | RuntimeException e) {
            return null; // the phone's lock was reset: join again by QR
        }
    }

    /** Our files. Their key is random, and locked by the one in the secure hardware. */
    static Disk disk(Context c) {
        byte[] key;
        try {
            byte[] all = Base64.decode(prefs(c).getString("disk", ""), Base64.NO_WRAP);
            if (all.length > 12) key = unlock(all);
            else {
                key = Keys.random(32);
                prefs(c).edit().putString("disk", Base64.encodeToString(lock(key), Base64.NO_WRAP)).commit();
            }
        } catch (GeneralSecurityException | java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        return new Disk(new File(c.getFilesDir(), "hearth"), key);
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

    /** Before joining or starting a family: whatever an earlier one left here, perhaps from an older version, goes. */
    static void sweep(Context c) {
        File[] all = new File(c.getFilesDir(), "hearth").listFiles();
        if (all != null) for (File f : all) f.delete();
        prefs(c).edit().remove("disk").remove("family").commit();
    }

    static void clear(Context c) {
        File[] all = new File(c.getFilesDir(), "hearth").listFiles();
        if (all != null) for (File f : all) f.delete();
        prefs(c).edit().clear().commit();
        try {
            KeyStore s = KeyStore.getInstance("AndroidKeyStore");
            s.load(null);
            s.deleteEntry(NAME);
        } catch (GeneralSecurityException | java.io.IOException e) {
            // The sealed copy above is gone already.
        }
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
}
