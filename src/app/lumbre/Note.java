package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;

/** An envelope from one phone to one other. It fits in a single packet, so any phone can carry it, but only one can open it. */
final class Note {
    static final int INSIDE = 232, SEALED = INSIDE + 16;

    long id;                      // the fingerprint of all the rest, so nobody can pass off another envelope as this one
    long salt, from, to, time;
    boolean door;                 // brings a new family key or bad news: it may also travel under an older key
    byte[] lock = new byte[16];   // whoever shows what fits in here has opened the envelope
    byte[] sealed = new byte[SEALED];

    // Only on this phone:
    long item, heard;  // the message it carries, if it is ours; when it was last in the air
    int claims;        // how often its owner seemed to have it
    boolean opened;
    byte[] proof = new byte[16]; // what fits in the lock, once we know it

    byte[] pack() {
        return ByteBuffer.allocate(Packet.CHUNK).put((byte) (door ? 1 : 0)).putLong(salt).putLong(from).putLong(to).putLong(time).put(lock).put(sealed).array();
    }

    static Note unpack(byte[] raw) {
        ByteBuffer b = ByteBuffer.wrap(raw);
        Note n = new Note();
        n.door = b.get() == 1;
        n.salt = b.getLong();
        n.from = b.getLong();
        n.to = b.getLong();
        n.time = b.getLong();
        b.get(n.lock).get(n.sealed);
        return n.named();
    }

    Note named() {
        id = ByteBuffer.wrap(Kem.sha3(256, pack())).getLong();
        return this;
    }

    static byte[] lock(byte[] proof) {
        return java.util.Arrays.copyOf(Kem.sha3(256, proof), 16);
    }

    boolean fits(byte[] key) {
        return java.security.MessageDigest.isEqual(lock(key), lock);
    }

    /** Names this envelope, and nothing else, for its own key. */
    byte[] about() {
        return ByteBuffer.allocate(34).put((byte) 'n').put((byte) (door ? 1 : 0)).putLong(from).putLong(to).putLong(salt).putLong(time).array();
    }

    static String clean(byte[] text) {
        return new String(text, UTF_8).replaceAll("[\\p{Cc}&&[^\n]]", "");
    }

    /** Cuts a long text into pieces that fit, at a space where possible. */
    static List<String> split(String s, int most) {
        List<String> out = new ArrayList<>();
        for (s = s.trim(); !s.isEmpty(); ) {
            String piece = s;
            while (piece.getBytes(UTF_8).length > most) piece = piece.substring(0, piece.offsetByCodePoints(piece.length(), -1));
            int space = piece.lastIndexOf(' ');
            if (piece.length() < s.length() && space > piece.length() / 2) piece = piece.substring(0, space);
            out.add(piece.trim());
            s = s.substring(piece.length()).trim();
        }
        return out;
    }
}
