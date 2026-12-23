package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Where the family meets on the internet, and how it moves somewhere else without anybody noticing. An admin's phone names
 * the new place. Until every phone has been there, all of them listen in both. Afterwards the old one stays as a spare,
 * for the day when the new one does not answer.
 */
final class Server {
    static final long PATIENCE = 60 * Keys.DAY; // a phone that has been silent for so long holds up nobody
    /** The places that Lumbre itself has proposed over time, the present one last. Families that never chose their own follow. */
    static final String[] OURS = {"broker.hivemq.com:8883"};

    final int number;     // how often this family has moved
    final String now, before;
    long since;           // when this phone heard of it
    boolean arrived;      // this phone has been there
    boolean done;         // everybody has. "before" is only a spare

    Server(int number, String now, String before, long since) {
        this.number = number;
        this.now = now;
        this.before = before.equals(now) ? "" : before;
        this.since = since;
    }

    /** Of two decisions the later one counts, and of two made at once, the same one on every phone. */
    boolean beats(Server o) {
        return number > o.number || number == o.number && now.compareTo(o.now) > 0;
    }

    /** Where to be, all the time. */
    List<String> places() {
        List<String> all = new ArrayList<>();
        all.add(now);
        if (!done && !before.isEmpty()) all.add(before);
        return all;
    }

    /** Where to look when nobody answers. */
    String spare() {
        return done ? before : "";
    }

    /** For an envelope. */
    byte[] pack() {
        byte[] a = now.getBytes(UTF_8), b = before.getBytes(UTF_8);
        return ByteBuffer.allocate(6 + a.length + b.length).putInt(number).put((byte) a.length).put(a).put((byte) b.length).put(b).array();
    }

    /** Null if it makes no sense. */
    static Server unpack(ByteBuffer b, long now) {
        int n = b.getInt();
        String a = text(b), c = text(b);
        return n < 0 || n > 1_000_000 || !a.matches(Keys.RELAY) || !c.isEmpty() && !c.matches(Keys.RELAY) ? null : new Server(n, a, c, now);
    }

    private static String text(ByteBuffer b) {
        byte[] t = new byte[b.get() & 255];
        if (t.length > b.remaining()) return "?";
        b.get(t);
        return new String(t, UTF_8);
    }

    byte[] toBytes() {
        byte[] p = pack();
        return ByteBuffer.allocate(p.length + 10).put(p).putLong(since).put((byte) (arrived ? 1 : 0)).put((byte) (done ? 1 : 0)).array();
    }

    static Server fromBytes(byte[] raw) {
        ByteBuffer b = ByteBuffer.wrap(raw);
        Server s = unpack(b, 0);
        if (s == null) return null;
        s.since = b.getLong();
        s.arrived = b.get() == 1;
        s.done = b.get() == 1;
        return s;
    }
}
