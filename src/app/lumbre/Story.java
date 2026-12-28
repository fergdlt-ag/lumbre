package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Everything ever said to us, until we delete it. Kept in one file per month, so old months are never rewritten. */
final class Story {
    private static final long MONTH = 30 * Keys.DAY;

    private final Disk disk;
    private final TreeMap<String, Item> all = new TreeMap<>(); // in order of time
    private final Map<Long, Item> byId = new HashMap<>();
    private final Map<String, Item> byVoice = new HashMap<>();
    private final Set<Long> dirty = new HashSet<>();
    private final Set<Item> partial = new HashSet<>(); // photos and videos that are not here yet
    final Set<Item> markers = new HashSet<>();
    private final Set<Item> news = new HashSet<>(); // not looked at yet
    int changes;                                    // one more each time that something is different

    Story(Disk disk) {
        this.disk = disk;
        for (String name : disk.names("story-")) {
            byte[] raw = disk.load(name);
            for (ByteBuffer b = ByteBuffer.wrap(raw == null ? new byte[0] : raw); b.hasRemaining(); ) {
                byte[] one = new byte[Note.INSIDE];
                b.get(one);
                Item i = Item.unpack(one);
                int flags = b.get();
                int length = b.getShort();
                Set<Integer> sent = read(b), reached = read(b);
                if (i == null) continue;
                i.fresh = (flags & 1) != 0;
                i.whole = (flags & 2) != 0;
                i.unsure = (flags & 4) != 0;
                i.guest = (flags & 8) != 0;
                i.length = length;
                i.sent.addAll(sent);
                i.reached.addAll(reached);
                put(i);
            }
        }
    }

    private static Set<Integer> read(ByteBuffer b) {
        Set<Integer> s = new HashSet<>();
        for (int n = b.get(); n > 0; n--) s.add(b.getInt());
        return s;
    }

    static String place(long time, long id) {
        return String.format("%016x%016x", time, id);
    }

    private void put(Item i) {
        all.put(place(i.time, i.id), i);
        byId.put(i.id, i);
        if (i.kind == Item.DELETED) markers.add(i);
        if (i.fresh) news.add(i);
        if (i.media() && !i.whole) partial.add(i);
        if (i.voice != null && (i.kind != Item.DELETED || !byVoice.containsKey(Voices.name(i.voice)))) byVoice.put(Voices.name(i.voice), i);
    }

    boolean add(Item i) {
        if (byId.containsKey(i.id)) return false;
        put(i);
        touch(i);
        return true;
    }

    void touch(Item i) {
        changes++;
        dirty.add(i.time / MONTH);
        if (!i.fresh) news.remove(i);
        if (i.whole) partial.remove(i);
        else if (i.media() && byId.get(i.id) == i) partial.add(i);
    }

    void delete(Item i) {
        all.remove(place(i.time, i.id));
        byId.remove(i.id);
        markers.remove(i);
        news.remove(i);
        partial.remove(i);
        if (i.voice != null) byVoice.remove(Voices.name(i.voice), i);
        touch(i);
    }

    /** What nobody has looked at yet in one conversation, the oldest first. A button touched by mistake is no message. */
    List<Item> unread(long circle) {
        List<Item> out = new ArrayList<>();
        for (Item i : news) if (i.circle() == circle && !(i.kind == Item.VOICE && i.length > 0 && i.length < 5)) out.add(i);
        out.sort((a, b) -> a.time != b.time ? Long.compare(a.time, b.time) : Long.compare(a.id, b.id));
        return out;
    }

    /** The conversations where something waits. */
    Set<Long> waiting() {
        Set<Long> out = new HashSet<>();
        for (Item i : news) out.add(i.circle());
        return out;
    }

    Item get(long id) {
        return byId.get(id);
    }

    /** Is there a message for this recording? */
    boolean knows(String voice) {
        return byVoice.containsKey(voice);
    }

    Item byVoice(byte[] voice) {
        return byVoice.get(Voices.name(voice));
    }

    Collection<Item> all() {
        return all.values();
    }

    Collection<Item> since(long time) {
        return new ArrayList<>(all.tailMap(place(Math.max(0, time), 0)).values());
    }

    /** Some messages that a person took part in, right after a given place. For giving a history back. */
    List<Item> with(int person, String after, int most, int me) {
        List<Item> out = new ArrayList<>();
        for (Item i : all.tailMap(after, false).values()) {
            if (out.size() == most) break;
            if (i.isFor(person) && (i.kind != Item.DELETED || i.author == me)) out.add(i);
        }
        return out;
    }

    List<Item> circle(long circle, String search) {
        String s = search.trim().toLowerCase();
        List<Item> out = new ArrayList<>();
        for (Item i : all.values()) if (i.circle() == circle && (s.isEmpty() || i.text.toLowerCase().contains(s))) out.add(i);
        return out;
    }

    /** The last message of every conversation, newest conversation first. */
    List<Item> circles() {
        Map<Long, Item> last = new LinkedHashMap<>();
        for (Item i : all.descendingMap().values()) last.putIfAbsent(i.circle(), i);
        return new ArrayList<>(last.values());
    }

    /** Photos and videos that we do not have yet, newest first. */
    List<Item> partial() {
        List<Item> out = new ArrayList<>(partial);
        out.sort((a, b) -> Long.compare(b.time, a.time));
        return out;
    }

    /** When the latest message was said, as far as we know. */
    long latest() {
        return all.isEmpty() ? 0 : all.lastEntry().getValue().time;
    }

    boolean talked(int me) {
        boolean we = false, they = false;
        for (Item i : all.values()) {
            if (i.author == me) we = true;
            else they = true;
            if (we && they) return true;
        }
        return false;
    }

    /** What we have not heard or read yet from one person: how many voices, and how much of everything else. */
    int[] waiting(int author) {
        int[] n = {0, 0};
        for (Item i : news) if (i.author == author) n[i.kind == Item.VOICE ? 0 : 1]++;
        return n;
    }

    /** Of what waits: what several can read, or what is between two. */
    int fresh(boolean shared) {
        int n = 0;
        for (Item i : news) if ((i.family || i.list.length > 2) == shared) n++;
        return n;
    }

    int fresh(Long circle) {
        int n = 0;
        for (Item i : news) if (circle == null || i.circle() == circle) n++;
        return n;
    }

    void save() {
        for (long month : dirty) {
            List<Item> in = new ArrayList<>();
            int size = 0;
            for (Item i : all.subMap(place(month * MONTH, 0), place((month + 1) * MONTH, 0)).values()) {
                in.add(i);
                size += Note.INSIDE + 5 + 4 * (i.sent.size() + i.reached.size());
            }
            ByteBuffer b = ByteBuffer.allocate(size);
            for (Item i : in) {
                b.put(i.pack()).put((byte) ((i.fresh ? 1 : 0) | (i.whole ? 2 : 0) | (i.unsure ? 4 : 0) | (i.guest ? 8 : 0))).putShort((short) i.length);
                for (Set<Integer> s : java.util.Arrays.asList(i.sent, i.reached)) {
                    b.put((byte) s.size());
                    for (int p : s) b.putInt(p);
                }
            }
            disk.save("story-" + month, b.array());
        }
        dirty.clear();
    }
}
