package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Envelopes on their way. Every phone carries those of the others until they arrive, for up to a month.
 * Each "hello" describes what a phone has in 300 bytes, as a Bloom filter with fresh salt every time:
 * it may now and then claim an envelope too many, but the next hello will not repeat the same mistake.
 */
final class Mail {
    static final long KEEP = 30 * Keys.DAY;
    private static final int BITS = (Packet.CHUNK - 4) * 8, MOST = 1000, MINE = 100, SHUT = 300, STRANGE = 50;
    static final int EACH = 300; // envelopes of ours under way to one phone. The rest wait their turn

    private final List<Note> all = new ArrayList<>();
    private final Map<Long, byte[]> done = new LinkedHashMap<>(); // do not take them back. With the proof that they arrived, or zeros
    private final long me;

    Mail(long me) {
        this.me = me;
    }

    List<Note> all() {
        return new ArrayList<>(all);
    }

    /** True if it is new here. */
    boolean add(Note n, long now, boolean stranger) {
        n.heard = now;
        for (Note o : all) if (o.id == n.id) {
            o.heard = now;
            return false;
        }
        if (done.containsKey(n.id) || n.time > now + Keys.SKEW || n.time < now - KEEP) return false;
        all.removeIf(o -> o.time < now - KEEP);
        int read = 0, shut = 0, carried = 0;
        for (Note o : all) if (o.to == me) {
            if (o.opened) read++;
            else shut++;
        } else if (o.from != me) carried++;
        if (n.to == me && shut >= (stranger ? STRANGE : SHUT)) return false; // it can come again when there is room
        all.add(n);
        if (read >= MINE) drop(true);
        if (carried >= MOST) drop(false);
        return true;
    }

    private void drop(boolean mine) {
        for (Note o : all) if (mine ? o.to == me && o.opened : o.to != me && o.from != me && !o.door) {
            done(o, o.proof);
            return;
        }
    }

    /** How many envelopes of ours are under way to this phone. */
    int pending(long device) {
        int n = 0;
        for (Note o : all) if (o.from == me && o.to == device) n++;
        return n;
    }

    void done(Note n, byte[] proof) {
        all.remove(n);
        done.put(n.id, proof);
        if (done.size() > 4000) done.remove(done.keySet().iterator().next());
    }

    /** The proof that this envelope arrived, or null if we have none. */
    byte[] proof(long id) {
        for (Note n : all) if (n.id == id) return n.opened ? n.proof : null;
        byte[] p = done.get(id);
        return p == null || Arrays.equals(p, new byte[16]) ? null : p;
    }

    byte[] describe() {
        byte[] b = new byte[Packet.CHUNK];
        System.arraycopy(Keys.random(4), 0, b, 0, 4);
        for (Note n : all) for (int k = 0; k < 4; k++) {
            int i = bit(b, n.id, k);
            b[4 + i / 8] |= (byte) (1 << i % 8);
        }
        return b;
    }

    static boolean has(byte[] b, long id) {
        for (int k = 0; k < 4; k++) {
            int i = bit(b, id, k);
            if ((b[4 + i / 8] >> i % 8 & 1) == 0) return false;
        }
        return true;
    }

    private static int bit(byte[] salt, long id, int k) {
        long x = id ^ (ByteBuffer.wrap(salt).getInt() & 0xffffffffL) * 0x9E3779B97F4A7C15L + k * 0xC2B2AE3D27D4EB4FL;
        x = (x ^ x >>> 31) * 0xBF58476D1CE4E5B9L;
        x = (x ^ x >>> 27) * 0x94D049BB133111EBL;
        return (int) (((x ^ x >>> 31) >>> 1) % BITS);
    }

    byte[] toBytes() {
        ByteBuffer b = ByteBuffer.allocate(4 + all.size() * (Packet.CHUNK + 25) + done.size() * 24).putInt(all.size());
        for (Note n : all) b.put(n.pack()).putLong(n.item).put((byte) (n.opened ? 1 : 0)).put(n.proof);
        for (Map.Entry<Long, byte[]> e : done.entrySet()) b.putLong(e.getKey()).put(e.getValue());
        return b.array();
    }

    void fromBytes(byte[] raw) {
        if (raw == null) return;
        ByteBuffer b = ByteBuffer.wrap(raw);
        for (int i = b.getInt(); i > 0; i--) {
            byte[] one = new byte[Packet.CHUNK];
            b.get(one);
            Note n = Note.unpack(one);
            n.item = b.getLong();
            n.opened = b.get() == 1;
            b.get(n.proof);
            all.add(n);
        }
        while (b.hasRemaining()) {
            long id = b.getLong();
            byte[] proof = new byte[16];
            b.get(proof);
            done.put(id, proof);
        }
    }
}
