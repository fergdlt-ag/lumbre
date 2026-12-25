package app.lumbre;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static java.nio.charset.StandardCharsets.UTF_8;

/** The files of this phone, sealed with a key that Android's secure hardware keeps for us (see Vault). */
final class Disk {
    private final File dir;
    private final SecretKeySpec key;

    Disk(File dir, byte[] key) {
        this.dir = dir;
        this.key = new SecretKeySpec(key, "AES");
        dir.mkdirs();
    }

    File file(String name) {
        return new File(dir, name);
    }

    /** A name that says nothing to whoever sees the list of files. */
    String hide(String name) {
        try {
            java.security.MessageDigest m = java.security.MessageDigest.getInstance("SHA-256");
            m.update(key.getEncoded());
            StringBuilder s = new StringBuilder();
            for (byte b : Arrays.copyOf(m.digest(name.getBytes(UTF_8)), 16)) s.append(String.format("%02x", b));
            return s.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    String[] names(String start) {
        String[] all = dir.list((d, n) -> n.startsWith(start) && !n.endsWith("~"));
        return all == null ? new String[0] : all;
    }

    /** Writes a new copy first and then swaps it in, so a power cut never leaves half a file. */
    synchronized void save(String name, byte[] data) {
        File fresh = file(name + "~");
        try (FileOutputStream out = new FileOutputStream(fresh)) {
            byte[] nonce = Keys.random(12);
            out.write(nonce);
            out.write(cipher(Cipher.ENCRYPT_MODE, nonce, name).doFinal(data));
            out.getFD().sync();
        } catch (IOException | GeneralSecurityException e) {
            return; // the previous copy stays
        }
        fresh.renameTo(file(name));
    }

    synchronized byte[] load(String name) {
        try (InputStream in = new FileInputStream(file(name))) {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) all.write(b, 0, n);
            byte[] raw = all.toByteArray();
            return cipher(Cipher.DECRYPT_MODE, Arrays.copyOf(raw, 12), name).doFinal(raw, 12, raw.length - 12);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            return null; // none yet
        }
    }

    private Cipher cipher(int mode, byte[] nonce, String name) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, key, new GCMParameterSpec(128, nonce));
        c.updateAAD(name.getBytes(UTF_8));
        return c;
    }
}
