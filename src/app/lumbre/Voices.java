package app.lumbre;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;

/**
 * Recordings, photos and videos, in pieces. They stay sealed as they came through the air: the key is in the message,
 * so a phone can keep a recording for others without being able to play it.
 */
final class Voices {
    static final int SEAL = 4 + 32;
    static final long KEEP = 30 * Keys.DAY; // voices and videos stay for a month; photos until somebody deletes them

    private final String prefix;
    private final int piece, most;

    static final class Clip {
        final BitSet have = new BitSet();
        int end = -1;  // how many pieces there are, once we know
        long heard;
        byte[] seal;   // how many pieces there are and the fingerprint of them all, in the author's own word. Null if we have not heard it

        boolean whole() {
            return end >= 0 && have.nextClearBit(0) >= end;
        }
    }

    private final Disk disk;
    private final Map<String, Clip> clips = new HashMap<>();

    Voices(Disk disk, String prefix, int piece, int most) {
        this.disk = disk;
        this.prefix = prefix;
        this.piece = piece + Packet.TAG;
        this.most = most;
    }

    private File file(byte[] voice) {
        return disk.file(prefix + name(voice));
    }

    static String name(byte[] voice) {
        StringBuilder s = new StringBuilder();
        for (byte b : voice) s.append(String.format("%02x", b));
        return s.toString();
    }

    Clip clip(byte[] voice) {
        String name = name(voice);
        Clip c = clips.get(name);
        if (c != null) return c;
        clips.put(name, c = new Clip());
        c.seal = disk.load("seal-" + prefix + name);
        if (file(voice).exists()) try (RandomAccessFile f = new RandomAccessFile(file(voice), "r")) {
            c.end = f.readInt() - 1;
            byte[] one = new byte[piece], none = new byte[piece];
            for (int i = 0; f.getFilePointer() + piece <= f.length(); i++) {
                f.readFully(one);
                if (!Arrays.equals(one, none)) c.have.set(i);
            }
        } catch (IOException e) {
            c.end = -1;
        }
        return c;
    }

    boolean put(byte[] voice, int n, byte[] sealed, long now) {
        if (n < 0 || n >= most) return false;
        Clip c = clip(voice);
        c.heard = now;
        if (c.have.get(n)) return false;
        if (!write(voice, 4 + (long) n * piece, sealed)) return false;
        c.have.set(n);
        return true;
    }

    void end(byte[] voice, int n) {
        Clip c = clip(voice);
        if (n < 0 || n > most || c.end == n || c.seal != null && n != java.nio.ByteBuffer.wrap(c.seal).getInt()) return;
        c.end = n;
        write(voice, 0, new byte[]{0, 0, (byte) (n + 1 >> 8), (byte) (n + 1)});
    }

    private boolean write(byte[] voice, long at, byte[] data) {
        try (RandomAccessFile f = new RandomAccessFile(file(voice), "rw")) {
            f.seek(at);
            f.write(data);
            return true;
        } catch (IOException e) {
            return false; // no room left
        }
    }

    byte[] get(byte[] voice, int n) {
        if (!clip(voice).have.get(n)) return null;
        try (RandomAccessFile f = new RandomAccessFile(file(voice), "r")) {
            f.seek(4 + (long) n * piece);
            byte[] b = new byte[piece];
            f.readFully(b);
            return b;
        } catch (IOException e) {
            return null;
        }
    }

    /** The number of pieces and the fingerprint of them all, just as they travel. Null if one is missing. */
    byte[] print(byte[] voice, int count) {
        Clip c = clip(voice);
        if (count < 1 || count > most || c.have.nextClearBit(0) < count) return null;
        try (RandomAccessFile f = new RandomAccessFile(file(voice), "r")) {
            java.security.MessageDigest d = java.security.MessageDigest.getInstance("SHA-256");
            byte[] one = new byte[piece];
            f.seek(4);
            for (int n = 0; n < count; n++) {
                f.readFully(one);
                d.update(one);
            }
            return java.nio.ByteBuffer.allocate(SEAL).putInt(count).put(d.digest()).array();
        } catch (IOException | java.security.GeneralSecurityException e) {
            return null;
        }
    }

    void seal(byte[] voice, byte[] seal) {
        clip(voice).seal = seal;
        disk.save("seal-" + prefix + name(voice), seal);
        end(voice, java.nio.ByteBuffer.wrap(seal).getInt());
    }

    /** Are all the pieces here, and yet not the author's? */
    boolean spoilt(byte[] voice) {
        Clip c = clip(voice);
        return c.seal != null && c.whole() && !Arrays.equals(c.seal, print(voice, c.end));
    }

    /** Throws the pieces away, so that they come again. What the author said about them stays. */
    void again(byte[] voice) {
        byte[] seal = clip(voice).seal;
        delete(voice);
        seal(voice, seal);
    }

    /** Forgets one piece, so that it can come again. */
    void drop(byte[] voice, int n) {
        if (write(voice, 4 + (long) n * piece, new byte[piece])) clip(voice).have.clear(n);
    }

    void delete(byte[] voice) {
        delete(name(voice));
    }

    void delete(String name) {
        clips.remove(name);
        disk.file(prefix + name).delete();
        disk.file("seal-" + prefix + name).delete();
    }

    /** The names of all recordings, the oldest first. */
    String[] oldest() {
        String[] all = disk.names(prefix);
        Map<String, Long> when = new HashMap<>();
        for (String n : all) when.put(n, disk.file(n).lastModified());
        Arrays.sort(all, (a, b) -> Long.compare(when.get(a), when.get(b)));
        for (int i = 0; i < all.length; i++) all[i] = all[i].substring(prefix.length());
        return all;
    }

    void forgetOld(long now) {
        for (String n : disk.names(prefix)) {
            File f = disk.file(n);
            if (f.lastModified() < now - KEEP) delete(n.substring(prefix.length()));
        }
    }
}
