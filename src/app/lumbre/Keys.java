package app.lumbre;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * All the cryptography. One random 256-bit secret travels by QR code, never over a network.
 * Only HMAC-SHA256 and AES-256-GCM are used: there is no public-key step for a quantum computer to break.
 * Private conversations add a second layer on top: see Peers.
 *
 *   chain(day + 1) = HMAC(chain(day), "next")      one way: today's secret cannot reveal yesterday's
 *   stream key     = HMAC(HMAC(chain, "talk"), stream id)   fresh for every press of the button
 *   nonce          = packet number                 so a key and nonce are never used twice
 */
final class Keys {
    static final long DAY = 86_400_000L, SKEW = 5 * 60_000L;
    static final int HEAD = 4 + 16 + 4, SEALED = HEAD + Packet.SIZE + 16, SEALED_BIG = HEAD + Packet.SIZE_BIG + 16;
    static final String RELAY = "[A-Za-z0-9.-]{1,24}:[0-9]{1,5}";
    static final SecureRandom RANDOM = new SecureRandom();
    private static final byte[] MAGIC = {'L', 'B', 'R', 4};

    final int day;
    final long inviter;  // the phone of the admin who showed the QR, or our own if we lit the fire
    final byte[] ticket; // works once and for ten minutes, so an old photo of the QR lets nobody in
    final String relay;
    private final byte[] chain;
    static volatile long wrongClock; // when we last heard a relative whose clock is far from ours

    private Keys(int day, byte[] chain, long inviter, byte[] ticket, String relay) {
        this.inviter = inviter;
        this.ticket = ticket;
        this.day = day;
        this.chain = chain;
        this.relay = relay;
    }

    static Keys create(String relay, int today, long me) {
        return new Keys(today, random(32), me, new byte[6], relay);
    }

    /** What an admin shows to somebody who joins today: nothing in it opens earlier days. */
    Keys invitation(int today, long me, byte[] ticket) {
        Keys k = from(today);
        return new Keys(k.day, k.chain, me, ticket, relay);
    }

    /** Does this QR give somebody their identity back? */
    boolean returning() {
        return (ticket[0] & 1) == 1;
    }

    static int today() {
        return (int) (System.currentTimeMillis() / DAY);
    }

    static byte[] random(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    /** The same family from a later day on. Everything older becomes unreadable. */
    Keys from(int later) {
        byte[] c = chain;
        for (int d = day; d < later; d++) c = hmac(c, "next".getBytes(UTF_8));
        return new Keys(Math.max(day, later), c, inviter, ticket, relay);
    }

    /** The contents of the QR code, and of the encrypted vault. */
    byte[] toBytes() {
        byte[] r = relay.getBytes(UTF_8);
        return ByteBuffer.allocate(54 + r.length).put(MAGIC).putInt(day).put(chain).putLong(inviter).put(ticket).put(r).array();
    }

    static Keys fromBytes(byte[] raw) {
        if (raw == null || raw.length < 54 || !Arrays.equals(MAGIC, Arrays.copyOf(raw, 4))) return null;
        String relay = new String(raw, 54, raw.length - 54, UTF_8);
        if (!relay.matches(RELAY)) return null;
        return new Keys(ByteBuffer.wrap(raw, 4, 4).getInt(), Arrays.copyOfRange(raw, 8, 40), ByteBuffer.wrap(raw, 40, 8).getLong(),
                Arrays.copyOfRange(raw, 48, 54), relay);
    }

    /** The meeting point on the relay. It changes daily and looks random. */
    String topic(int d) {
        StringBuilder s = new StringBuilder("l/");
        for (byte b : Arrays.copyOf(hmac(from(d).chain, "topic".getBytes(UTF_8)), 16)) s.append(String.format("%02x", b));
        return s.toString();
    }

    /** Where the pieces of one photo or video pass. Only phones that want it listen there. */
    String topic(int d, byte[] media) {
        StringBuilder s = new StringBuilder("m/");
        for (byte b : Arrays.copyOf(hmac(hmac(from(d).chain, "media".getBytes(UTF_8)), media), 16)) s.append(String.format("%02x", b));
        return s.toString();
    }

    /** The name under which the family's phones find each other by Bluetooth, for one day. */
    UUID beacon(int d) {
        ByteBuffer b = ByteBuffer.wrap(hmac(from(d).chain, "blue".getBytes(UTF_8)));
        return new UUID(b.getLong(), b.getLong());
    }

    byte[] seal(Packet p, byte[] stream, int seq) {
        int d = (int) (p.time / DAY);
        byte[] head = ByteBuffer.allocate(HEAD).putInt(d).put(stream).putInt(seq).array();
        try {
            byte[] body = gcm(Cipher.ENCRYPT_MODE, d, stream, seq, head).doFinal(p.pack());
            return ByteBuffer.allocate(HEAD + body.length).put(head).put(body).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Returns null for anything that is not a genuine, recent packet from this family. */
    Packet open(byte[] sealed, long now) {
        if (sealed.length != SEALED && sealed.length != SEALED_BIG) return null;
        ByteBuffer b = ByteBuffer.wrap(sealed);
        int d = b.getInt();
        byte[] stream = new byte[16];
        b.get(stream);
        int seq = b.getInt();
        if (d < day || Math.abs(d - now / DAY) > 1 || seq < 0) return null;
        try {
            Cipher c = gcm(Cipher.DECRYPT_MODE, d, stream, seq, Arrays.copyOf(sealed, HEAD));
            Packet p = Packet.unpack(c.doFinal(sealed, HEAD, sealed.length - HEAD));
            if (p == null) return null;
            if (Math.abs(p.time - now) > SKEW) { // genuine, but from another hour: a replay, or one of the two clocks is wrong
                wrongClock = now;
                return null;
            }
            p.stream = stream;
            p.seq = seq;
            p.day = d;
            return p;
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    private Cipher gcm(int mode, int d, byte[] stream, int seq, byte[] head) throws GeneralSecurityException {
        byte[] key = hmac(hmac(from(d).chain, "talk".getBytes(UTF_8)), stream);
        byte[] nonce = ByteBuffer.allocate(12).putInt(8, seq).array();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        c.updateAAD(head);
        return c;
    }

    static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return m.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
