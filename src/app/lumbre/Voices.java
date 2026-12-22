package app.lumbre;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;

/**
 * Recordings, kept for a month in pieces of a tenth of a second. They stay sealed as they came through the air:
 * the key is in the message, so a phone can keep a recording for others without being able to play it.
 */
final class Voices {
    static final long KEEP = 30 * Keys.DAY;
    static final int PIECE = Packet.CHUNK + Packet.TAG;

    static final class Clip {
        final BitSet have = new BitSet();
        int end = -1;  // how many pieces there are, once we know
        long heard;

        boolean whole() {
            return end >= 0 && have.nextClearBit(0) >= end;
        }
    }

    private final Disk disk;
    private final Map<String, Clip> clips = new HashMap<>();

    Voices(Disk disk) {
        this.disk = disk;
    }

    static String name(byte[] voice) {
        StringBuilder s = new StringBuilder("voice-");
        for (byte b : voice) s.append(String.format("%02x", b));
        return s.toString();
    }

    Clip clip(byte[] voice) {
        String name = name(voice);
        Clip c = clips.get(name);
        if (c != null) return c;
        clips.put(name, c = new Clip());
        if (disk.file(name).exists()) try (RandomAccessFile f = new RandomAccessFile(disk.file(name), "r")) {
            c.end = f.readInt() - 1;
            byte[] one = new byte[PIECE], none = new byte[PIECE];
            for (int i = 0; f.getFilePointer() + PIECE <= f.length(); i++) {
                f.readFully(one);
                if (!Arrays.equals(one, none)) c.have.set(i);
            }
        } catch (IOException e) {
            c.end = -1;
        }
        return c;
    }

    boolean put(byte[] voice, int n, byte[] sealed, long now) {
        if (n < 0 || n >= Ear.MAX) return false;
        Clip c = clip(voice);
        c.heard = now;
        if (c.have.get(n)) return false;
        if (!write(voice, 4 + (long) n * PIECE, sealed)) return false;
        c.have.set(n);
        return true;
    }

    void end(byte[] voice, int n) {
        Clip c = clip(voice);
        if (n < 0 || n > Ear.MAX || c.end == n) return;
        c.end = n;
        write(voice, 0, new byte[]{0, 0, (byte) (n + 1 >> 8), (byte) (n + 1)});
    }

    private boolean write(byte[] voice, long at, byte[] data) {
        try (RandomAccessFile f = new RandomAccessFile(disk.file(name(voice)), "rw")) {
            f.seek(at);
            f.write(data);
            return true;
        } catch (IOException e) {
            return false; // no room left
        }
    }

    byte[] get(byte[] voice, int n) {
        if (!clip(voice).have.get(n)) return null;
        try (RandomAccessFile f = new RandomAccessFile(disk.file(name(voice)), "r")) {
            f.seek(4 + (long) n * PIECE);
            byte[] b = new byte[PIECE];
            f.readFully(b);
            return b;
        } catch (IOException e) {
            return null;
        }
    }

    void delete(byte[] voice) {
        clips.remove(name(voice));
        disk.file(name(voice)).delete();
    }

    void forgetOld(long now) {
        for (String n : disk.names("voice-")) {
            File f = disk.file(n);
            if (f.lastModified() < now - KEEP) {
                clips.remove(n);
                f.delete();
            }
        }
    }
}
