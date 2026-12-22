package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The family's written messages, kept only on the family's phones.
 * Every "hello" lists the recent messages a phone has. Whoever hears it passes on the ones it lacks,
 * even those written by somebody else. So messages travel by themselves, with no cloud to keep them.
 */
final class Notes {
    static final int LIST = (Packet.CHUNK - 1) / 4; // 76 messages fit in one hello
    static final long SHARE = 7 * Keys.DAY, KEEP = 30 * Keys.DAY;
    private static final int MOST = 300;

    private final List<Note> all = new ArrayList<>(); // oldest first

    synchronized List<Note> all() {
        return new ArrayList<>(all);
    }

    /** True if it is new here. */
    synchronized boolean add(Note n, long now) {
        n.heard = now;
        for (Note o : all) if (o.id == n.id) {
            o.heard = now;
            return false;
        }
        if (n.time > now + Keys.SKEW || n.time < now - SHARE) return false;
        all.add(n);
        all.sort((a, b) -> a.time != b.time ? Long.compare(a.time, b.time) : Long.compare(a.id, b.id));
        all.removeIf(o -> o.time < now - KEEP);
        if (all.size() > MOST) all.subList(0, all.size() - MOST).clear();
        return true;
    }

    private List<Note> recent(long now) {
        List<Note> r = new ArrayList<>();
        for (Note n : all) if (n.time >= now - SHARE) r.add(n);
        return r.subList(Math.max(0, r.size() - LIST), r.size());
    }

    /** What this phone has: a count, then four bytes for each message. */
    synchronized byte[] list(long now) {
        List<Note> r = recent(now);
        ByteBuffer b = ByteBuffer.allocate(Packet.CHUNK).put((byte) r.size());
        for (Note n : r) b.putInt((int) n.id);
        return b.array();
    }

    /** Messages that the owner of this list does not have. */
    synchronized List<Note> missing(byte[] list, long now) {
        Set<Integer> has = read(list);
        List<Note> out = new ArrayList<>();
        long oldest = 0; // a full list says nothing about messages older than it
        for (Note n : all) if (has.contains((int) n.id)) {
            if (has.size() >= LIST) oldest = n.time;
            break;
        }
        for (Note n : recent(now)) if (n.time >= oldest && !has.contains((int) n.id)) out.add(n);
        return out;
    }

    /** Marks what a member has. True if that is news. */
    synchronized boolean reached(byte[] list, long member) {
        Set<Integer> has = read(list);
        boolean news = false;
        for (Note n : all) if (has.contains((int) n.id)) news |= n.reached.add(member);
        return news;
    }

    private static Set<Integer> read(byte[] list) {
        ByteBuffer b = ByteBuffer.wrap(list);
        Set<Integer> has = new HashSet<>();
        for (int i = Math.min(b.get() & 255, LIST); i > 0; i--) has.add(b.getInt());
        return has;
    }

    synchronized byte[] toBytes() {
        int size = 0;
        for (Note n : all) size += Packet.CHUNK + 1 + 8 * Math.min(n.reached.size(), 127);
        ByteBuffer b = ByteBuffer.allocate(size);
        for (Note n : all) {
            int left = Math.min(n.reached.size(), 127);
            b.put(n.pack()).put((byte) left);
            for (long m : n.reached) if (left-- > 0) b.putLong(m);
        }
        return b.array();
    }

    synchronized void fromBytes(byte[] raw) {
        all.clear();
        if (raw == null) return;
        ByteBuffer b = ByteBuffer.wrap(raw);
        while (b.remaining() > Packet.CHUNK) {
            byte[] one = new byte[Packet.CHUNK];
            b.get(one);
            Note n = Note.unpack(one);
            for (int i = b.get(); i > 0; i--) n.reached.add(b.getLong());
            all.add(n);
        }
    }
}
