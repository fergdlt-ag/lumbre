package app.lumbre;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * One message: words, voice, a photo, a video or an outing. It is born with the list of the people it is for, and that list never changes:
 * whoever joins later does not see it, and there is no way to show it to them.
 */
final class Item {
    static final int TEXT = 1, VOICE = 2, PHOTO = 9, VIDEO = 10, DELETED = 12, OUTING = 18; // the numbers between are taken, see Hearth
    private static final int HEAD = 1 + 8 + 4 + 8 + 1 + 1;
    private static final long EPOCH = 1_600_000_000_000L; // nobody used Lumbre before 2020
    static final int PEOPLE = 24, MOST = 30 << 20; // 30 MB

    int kind, author;
    long id, time;
    boolean family;         // it was for everybody in the tribe at that moment
    int[] list = {};        // everybody it is for, the author too, in order
    String text = "";
    byte[] voice, key;      // which recording, photo or video, and the key that opens it
    int size, wide, high;   // of a photo or a video
    long due;               // when they expect to be back from an outing. Where they are is in Route

    // Only on this phone:
    boolean fresh;                                 // not looked at yet
    boolean guest;                                 // from a phone in the author's place that nobody here has said is theirs
    boolean unsure;                                // handed back by somebody else, and the author has not confirmed it yet
    boolean whole;                                 // every piece of the recording is here
    int length;                                    // of a recording, in tenths of a second
    final Set<Integer> sent = new TreeSet<>();     // people we have sealed an envelope for
    final Set<Integer> reached = new TreeSet<>();  // people who have it

    volatile boolean withdrawn; // invalidates queued playback of an earlier instance

    Item marker() {
        Item m = new Item();
        m.kind = DELETED;
        m.author = author;
        m.time = time;
        m.id = id;
        m.family = family;
        m.list = list.clone();
        m.voice = voice; // opaque transfer id only, never the media key
        return m;
    }

    boolean media() {
        return kind == PHOTO || kind == VIDEO;
    }

    int pieces() {
        return (size + Packet.BIG - 1) / Packet.BIG;
    }

    boolean isFor(int person) {
        return Arrays.binarySearch(list, person) >= 0;
    }

    /** Messages for the same people form one conversation. Those for the whole tribe are always number 0. */
    long circle() {
        return family ? 0 : circle(list);
    }

    static long circle(int[] list) {
        long h = 1125899906842597L;
        for (int p : list) h = 31 * h + p;
        return h == 0 ? 1 : h;
    }

    static int room(int people) {
        return Note.INSIDE - HEAD - 4 * people;
    }

    /** What goes inside each envelope. */
    byte[] pack() {
        ByteBuffer b = ByteBuffer.allocate(Note.INSIDE).put((byte) kind).putLong(id).putInt(author).putLong(time)
                .put((byte) (family ? 1 : 0)).put((byte) list.length);
        for (int p : list) b.putInt(p);
        if (kind == DELETED) {
            if (voice != null) b.put((byte) 1).put(voice);
        } else if (kind != TEXT && kind != OUTING) b.put(voice).put(key);
        if (kind == OUTING) b.putLong(due);
        if (media()) b.putInt(size).putShort((short) wide).putShort((short) high);
        if (kind == TEXT || kind == OUTING) b.put(text.getBytes(UTF_8));
        return b.array();
    }

    /** Null if it makes no sense. */
    static Item unpack(byte[] raw) {
        ByteBuffer b = ByteBuffer.wrap(raw);
        Item i = new Item();
        i.kind = b.get();
        i.id = b.getLong();
        i.author = b.getInt();
        i.time = b.getLong();
        i.family = b.get() == 1;
        int n = b.get();
        if (i.kind != TEXT && i.kind != VOICE && !i.media() && i.kind != DELETED && i.kind != OUTING || n < 1 || n > PEOPLE) return null;
        i.list = new int[n];
        for (int k = 0; k < n; k++) {
            i.list[k] = b.getInt();
            if (k > 0 && i.list[k] <= i.list[k - 1]) return null;
        }
        if (!i.isFor(i.author) || i.time < EPOCH) return null;
        if (i.kind == DELETED) {
            if (b.get() == 1) b.get(i.voice = new byte[16]);
        } else if (i.kind != TEXT && i.kind != OUTING) {
            i.voice = new byte[16];
            i.key = new byte[32];
            b.get(i.voice).get(i.key);
            if (i.media()) {
                i.size = b.getInt();
                i.wide = b.getShort();
                i.high = b.getShort();
                if (i.size < 1 || i.size > MOST) return null;
            }
        } else {
            if (i.kind == OUTING && !Route.sane(i.time, i.due = b.getLong())) return null;
            byte[] t = new byte[b.remaining()];
            b.get(t);
            i.text = Note.clean(t);
        }
        return i;
    }
}
