package app.lumbre;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Private conversations: a separate key for every two people, which the rest of the family cannot work out.
 *
 * Each phone has its own ML-KEM key pair, and its number in the family is the fingerprint of the public half.
 * Each of the two phones makes a secret that only the other can open. The conversation key mixes both secrets,
 * so whoever holds it must own one of the two phones. That also proves who wrote.
 * All of this travels inside the family's own encryption: outsiders would have to break both.
 */
final class Peers {
    private static final int ASK_KEY = 0, ASK_HALF = 1, KEY = 2, HALF = 3;
    private static final int HEAD = 1 + 1 + 8 + 8 + 8, PIECE = Packet.CHUNK - HEAD, PIECES = (Kem.PUBLIC + PIECE - 1) / PIECE;

    private static final class Peer {
        byte[] pub = {}, myHalf = {}, mySecret = {}, theirHalf = {}, theirSecret = {}, key;
    }

    final long me;
    private final byte[] seed, pub;
    private final Map<Long, Peer> all = new TreeMap<>();
    private final Map<String, byte[][]> arriving = new HashMap<>();
    private long toldKey;
    private boolean dirty;

    Peers(byte[] saved) {
        ByteBuffer b = saved == null ? null : ByteBuffer.wrap(saved);
        seed = b == null ? Keys.random(Kem.SEED) : take(b);
        pub = Kem.publicKey(seed);
        me = id(pub);
        dirty = b == null;
        while (b != null && b.hasRemaining()) {
            Peer p = peer(b.getLong());
            p.pub = take(b);
            p.myHalf = take(b);
            p.mySecret = take(b);
            p.theirHalf = take(b);
            p.theirSecret = take(b);
        }
    }

    /** Everything worth keeping if something changed, or null. */
    synchronized byte[] changes() {
        if (!dirty) return null;
        dirty = false;
        ByteBuffer b = ByteBuffer.allocate(2 + seed.length + all.size() * (8 + 5 * 2 + 3 * Kem.PUBLIC + 2 * 32));
        put(b, seed);
        for (Map.Entry<Long, Peer> e : all.entrySet()) {
            Peer p = e.getValue();
            b.putLong(e.getKey());
            for (byte[] x : new byte[][]{p.pub, p.myHalf, p.mySecret, p.theirHalf, p.theirSecret}) put(b, x);
        }
        return Arrays.copyOf(b.array(), b.position());
    }

    private static void put(ByteBuffer b, byte[] x) {
        b.putShort((short) x.length).put(x);
    }

    private static byte[] take(ByteBuffer b) {
        byte[] x = new byte[b.getShort()];
        b.get(x);
        return x;
    }

    private Peer peer(long id) {
        Peer p = all.get(id);
        if (p == null) all.put(id, p = new Peer());
        return p;
    }

    static long id(byte[] pub) {
        return ByteBuffer.wrap(Kem.sha3(256, pub)).getLong() | 1;
    }

    // ---------------------------------------------------------------- getting acquainted

    /** What to ask of a member we have just heard. Nothing, once we have both of their pieces. */
    synchronized List<byte[]> ask(long id) {
        if (id == me) return Collections.emptyList();
        Peer p = peer(id);
        if (p.pub.length > 0 && p.theirSecret.length > 0) return Collections.emptyList();
        return Collections.singletonList(piece(p.pub.length == 0 ? ASK_KEY : ASK_HALF, 0, id, 0, new byte[0]));
    }

    /** Takes in one piece of the exchange and returns the pieces to answer with. */
    synchronized List<byte[]> hear(byte[] raw, long now) {
        List<byte[]> nothing = Collections.emptyList();
        ByteBuffer b = ByteBuffer.wrap(raw);
        int kind = b.get(), index = b.get();
        long from = b.getLong(), to = b.getLong(), tag = b.getLong();
        if (from == me || to != me && to != 0) return nothing;
        if (!all.containsKey(from) && all.size() >= 64) return nothing;
        Peer p = peer(from);
        if (kind == ASK_KEY) { // everybody hears the answer, so do not repeat it for each one who asks
            if (now - toldKey < 1500) return nothing;
            toldKey = now;
            return cut(KEY, 0, pub);
        }
        if (kind == ASK_HALF) {
            if (p.pub.length == 0) return ask(from);
            if (p.myHalf.length == 0) {
                byte[][] made = Kem.wrap(p.pub, Keys.random(32));
                p.mySecret = made[0];
                p.myHalf = made[1];
                p.key = null;
                dirty = true;
            }
            return cut(HALF, from, p.myHalf);
        }
        if (kind != KEY && kind != HALF || index < 0 || index >= PIECES) return nothing;
        if ((kind == KEY ? p.pub : p.theirHalf).length > 0) return nothing; // the first one stays
        if (arriving.size() > 64) arriving.clear();
        String name = kind + " " + from + " " + tag;
        byte[][] parts = arriving.computeIfAbsent(name, k -> new byte[PIECES][]);
        parts[index] = Arrays.copyOfRange(raw, HEAD, raw.length);
        ByteBuffer whole = ByteBuffer.allocate(PIECES * PIECE);
        for (byte[] x : parts) {
            if (x == null) return nothing;
            whole.put(x);
        }
        arriving.remove(name);
        byte[] object = Arrays.copyOf(whole.array(), Kem.PUBLIC);
        if (id(object) != tag) return nothing;
        if (kind == KEY) {
            if (tag != from || !Kem.valid(object)) return nothing; // a number belongs to one key only
            p.pub = object;
        } else {
            p.theirHalf = object;
            p.theirSecret = Kem.unwrap(seed, object);
            p.key = null;
        }
        dirty = true;
        return ask(from);
    }

    private List<byte[]> cut(int kind, long to, byte[] object) {
        List<byte[]> out = new ArrayList<>();
        for (int i = 0; i < PIECES; i++) out.add(piece(kind, i, to, id(object),
                Arrays.copyOfRange(object, i * PIECE, Math.min(object.length, (i + 1) * PIECE))));
        return out;
    }

    private byte[] piece(int kind, int index, long to, long tag, byte[] data) {
        return ByteBuffer.allocate(Packet.CHUNK).put((byte) kind).put((byte) index).putLong(me).putLong(to).putLong(tag).put(data).array();
    }

    // ---------------------------------------------------------------- talking in private

    synchronized boolean ready(long id) { // both halves are here
        return key(id) != null;
    }

    private byte[] key(long id) {
        Peer p = all.get(id);
        if (p == null || p.mySecret.length == 0 || p.theirSecret.length == 0) return null;
        if (p.key != null) return p.key;
        boolean first = me < id; // both phones must mix in the same order
        ByteBuffer secret = ByteBuffer.allocate(64).put(first ? p.mySecret : p.theirSecret).put(first ? p.theirSecret : p.mySecret);
        byte[] about = Kem.sha3(256, first ? pub : p.pub, first ? p.pub : pub,
                first ? p.myHalf : p.theirHalf, first ? p.theirHalf : p.myHalf);
        return p.key = Keys.hmac(secret.array(), about);
    }

    /**
     * Seals or opens something for one person. "About" names the item and must never repeat:
     * every item gets its own key, so the nonce can stay at zero. Returns null if it is not genuine.
     */
    synchronized byte[] crypt(boolean seal, long with, byte[] about, byte[] data) {
        byte[] key = key(with);
        if (key == null) return null;
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(seal ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, new SecretKeySpec(Keys.hmac(key, about), "AES"),
                    new GCMParameterSpec(128, new byte[12]));
            return c.doFinal(data);
        } catch (AEADBadTagException e) {
            return null;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Thirty digits that match on both phones only if nobody stands in between. */
    synchronized String code(long id) {
        Peer p = all.get(id);
        if (p == null || p.pub.length == 0) return null;
        ByteBuffer h = ByteBuffer.wrap(me < id ? Kem.sha3(256, pub, p.pub) : Kem.sha3(256, p.pub, pub));
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 6; i++) s.append(i == 0 ? "" : i == 3 ? "\n" : "  ").append(String.format("%05d", (h.getInt() & 0x7fffffff) % 100000));
        return s.toString();
    }
}
