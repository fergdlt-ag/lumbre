package app.lumbre;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * One message, written or spoken. It is born with the list of the people it is for, and that list never changes:
 * whoever joins later does not see it, and there is no way to show it to them.
 */
final class Item {
    static final int TEXT = 1, VOICE = 2;
    private static final int HEAD = 1 + 8 + 4 + 8 + 1 + 1;
    static final int PEOPLE = 24;

    int kind, author;
    long id, time;
    boolean family;         // it was for everybody in the tribe at that moment
    int[] list = {};        // everybody it is for, the author too, in order
    String text = "";
    byte[] voice, key;      // spoken: which recording, and the key that opens it

    // Only on this phone:
    boolean fresh;                                 // not looked at yet
    boolean whole;                                 // every piece of the recording is here
    int length;                                    // of a recording, in tenths of a second
    final Set<Integer> sent = new TreeSet<>();     // people we have sealed an envelope for
    final Set<Integer> reached = new TreeSet<>();  // people who have it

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
        if (kind == VOICE) b.put(voice).put(key);
        else b.put(text.getBytes(UTF_8));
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
        if (i.kind != TEXT && i.kind != VOICE || n < 1 || n > PEOPLE) return null;
        i.list = new int[n];
        for (int k = 0; k < n; k++) {
            i.list[k] = b.getInt();
            if (k > 0 && i.list[k] <= i.list[k - 1]) return null;
        }
        if (!i.isFor(i.author)) return null;
        if (i.kind == VOICE) {
            i.voice = new byte[16];
            i.key = new byte[32];
            b.get(i.voice).get(i.key);
        } else {
            byte[] t = new byte[b.remaining()];
            b.get(t);
            i.text = Note.clean(t);
        }
        return i;
    }
}
