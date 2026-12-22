package app.lumbre;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static java.nio.charset.StandardCharsets.UTF_8;

/** What one phone says to the others. Every packet has the same size, so its length reveals nothing. */
final class Packet {
    static final int HELLO = 0, TALK = 1, OVER = 2, BYE = 3, NOTE = 4, KEY = 5, WANT = 6, DIRECT = 7, GOT = 8;
    private static final int OFFLINE = 64;
    static final int NAME = 24, CHUNK = 305, TAG = 16, SIZE = 1 + 8 + 8 + 1 + NAME + 16 + 4 + TAG + CHUNK;

    int type, animal;
    boolean offline; // the sender has no internet: whoever does, please pass it on
    long time, member;
    byte[] voice = new byte[16];  // which spoken message this is a piece of
    int n;                        // which piece, or how many there were. In a hello, a fingerprint of the tribe
    byte[] tag = new byte[TAG];   // proof that the piece is genuine
    String name = "";
    byte[] audio = new byte[CHUNK]; // sealed for its listeners. Or a note, or what a phone already has

    // Filled in by Keys.open(): where this packet sits in its stream.
    byte[] stream;
    int seq, day;

    byte[] pack() {
        return ByteBuffer.allocate(SIZE).put((byte) (offline ? type | OFFLINE : type)).putLong(time).putLong(member).put((byte) animal)
                .put(Arrays.copyOf(name.getBytes(UTF_8), NAME)).put(voice).putInt(n).put(tag).put(audio, 0, CHUNK).array();
    }

    static Packet unpack(byte[] raw) {
        if (raw.length != SIZE) return null;
        ByteBuffer b = ByteBuffer.wrap(raw);
        Packet p = new Packet();
        int t = b.get();
        p.type = t & ~OFFLINE;
        p.offline = (t & OFFLINE) != 0;
        p.time = b.getLong();
        p.member = b.getLong();
        p.animal = b.get() & 0xff;
        byte[] name = new byte[NAME];
        b.get(name).get(p.voice);
        p.n = b.getInt();
        b.get(p.tag).get(p.audio);
        p.name = new String(name, UTF_8).replaceAll("\\p{Cc}", "");
        return p;
    }

    /** Longest beginning of a name that fits, never cutting a letter in half. */
    static String fit(String s) {
        s = s.trim();
        while (s.getBytes(UTF_8).length > NAME) s = s.substring(0, s.offsetByCodePoints(s.length(), -1));
        return s;
    }
}
