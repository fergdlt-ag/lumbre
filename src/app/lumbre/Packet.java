package app.lumbre;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static java.nio.charset.StandardCharsets.UTF_8;

/** What one phone says to the others. Every packet has the same size, so its length reveals nothing. */
final class Packet {
    static final int HELLO = 0, TALK = 1, OVER = 2, BYE = 3, NOTE = 4, KEY = 5;
    private static final int OFFLINE = 64;
    static final int NAME = 24, CHUNK = 305, TAG = 16, SIZE = 1 + 8 + 8 + 1 + NAME + 8 + TAG + CHUNK;

    int type, animal;
    boolean offline; // the sender has no internet: whoever does, please pass it on
    long time, member;
    long to;                      // one person, or 0 for everybody
    byte[] tag = new byte[TAG];   // proof for private speech
    String name = "";
    byte[] audio = new byte[CHUNK]; // or a note, or the list of notes in a hello

    // Filled in by Keys.open(): where this packet sits in its stream.
    byte[] stream;
    int seq, day;

    byte[] pack() {
        byte[] n = name.getBytes(UTF_8);
        return ByteBuffer.allocate(SIZE).put((byte) (offline ? type | OFFLINE : type)).putLong(time).putLong(member).put((byte) animal)
                .put(Arrays.copyOf(n, NAME)).putLong(to).put(tag).put(audio, 0, CHUNK).array();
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
        byte[] n = new byte[NAME];
        b.get(n);
        p.to = b.getLong();
        b.get(p.tag).get(p.audio);
        p.name = new String(n, UTF_8).replaceAll("\\p{Cc}", "");
        return p;
    }

    /** Longest beginning of a name that fits, never cutting a letter in half. */
    static String fit(String s) {
        s = s.trim();
        while (s.getBytes(UTF_8).length > NAME) s = s.substring(0, s.offsetByCodePoints(s.length(), -1));
        return s;
    }
}
