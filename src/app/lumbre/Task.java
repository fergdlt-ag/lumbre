package app.lumbre;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * One thing to do, or to share: what, who, which day, how much. Everybody it is for may change it, also at the same time and without
 * coverage. So each field remembers when it was last written and by whom, and the later one counts, on every phone the same.
 */
final class Task {
    static final int TEXT = 1, WHO = 2, DAY = 3, DONE = 4, COST = 5, DROP = 6, PURSE = 7, PAID = 8, SHOP = 9, AMOUNT = 10, BOUGHT = 11, HOUR = 12, EVENT = 13, FIELDS = 14; // never used twice
    static final int LONGEST = 100; // bytes of text
    static final int MUCH = 24;     // and of how much of it

    static final class Field {
        final byte[] value;
        final long time;
        final int by;
        final Set<Integer> told = new TreeSet<>(); // who has it, as far as this phone knows
        int lent; // who gave it to us, if it was not whoever wrote it. 0: we have it from themselves

        Field(byte[] value, long time, int by) {
            this.value = value;
            this.time = time;
            this.by = by;
        }

        /** Of two at the same moment, the same one on every phone. */
        boolean beats(Field o) {
            if (o == null) return true;
            if (time != o.time) return time > o.time;
            if (by != o.by) return by > o.by;
            return ByteBuffer.wrap(value).compareTo(ByteBuffer.wrap(o.value)) > 0;
        }
    }

    final long id;
    final boolean family;   // it was for everybody in the tribe at that moment
    final int[] list;       // whom it is for, in order. Like a message: whoever comes later does not see it
    final Field[] fields = new Field[FIELDS];

    Task(long id, boolean family, int[] list) {
        this.id = id;
        this.family = family;
        this.list = list;
    }

    long circle() {
        return family ? 0 : Item.circle(list);
    }

    boolean isFor(int person) {
        return Arrays.binarySearch(list, person) >= 0;
    }

    /** The same words, of the same person at the same moment. */
    boolean has(int field, Field f) {
        Field o = fields[field];
        return o != null && o.time == f.time && o.by == f.by && Arrays.equals(o.value, f.value);
    }

    /** Who says so, if we cannot be sure who wrote it. 0: everything comes from whoever wrote it. */
    int lent() {
        for (Field f : fields) if (f != null && f.lent != 0) return f.lent;
        return 0;
    }

    /** True if it says something new. What has been thrown away stays away, and nothing of it is kept. */
    boolean write(int field, Field f) {
        if (dropped() || !f.beats(fields[field])) return false;
        if (field == DROP) Arrays.fill(fields, null);
        fields[field] = f;
        return true;
    }

    Task copy() {
        Task t = new Task(id, family, list);
        System.arraycopy(fields, 0, t.fields, 0, FIELDS);
        return t;
    }

    // ---------------------------------------------------------------- what the fields say

    private ByteBuffer read(int field) {
        return fields[field] == null || fields[field].value.length == 0 ? null : ByteBuffer.wrap(fields[field].value);
    }

    boolean dropped() {
        return fields[DROP] != null;
    }

    String text() {
        return fields[TEXT] == null ? "" : new String(fields[TEXT].value, UTF_8);
    }

    /** 0: nobody yet. */
    int who() {
        return read(WHO) == null ? 0 : read(WHO).getInt();
    }

    /** Year, month and day, as in 20270131: it is the same day wherever one is. 0: none. */
    int day() {
        return read(DAY) == null ? 0 : read(DAY).getInt();
    }

    /** Minutes since midnight, wherever one is, or -1. */
    int hour() {
        return read(HOUR) == null ? -1 : read(HOUR).getShort();
    }

    /** It takes place, and nobody has to do it. */
    boolean event() {
        return read(EVENT) != null;
    }

    boolean done() {
        return read(DONE) != null && read(DONE).get() == 1;
    }

    /** Something to buy. Done: there is enough at home. */
    boolean shop() {
        return read(SHOP) != null;
    }

    /** Where it is in the shop. 0: nobody has said it. */
    int section() {
        return read(SHOP) == null ? 0 : read(SHOP).get();
    }

    String amount() {
        return fields[AMOUNT] == null ? "" : new String(fields[AMOUNT].value, UTF_8);
    }

    /** The days on which it was bought, the oldest first. */
    int[] bought() {
        ByteBuffer b = read(BOUGHT);
        int[] days = new int[b == null ? 0 : b.remaining() / 4];
        for (int i = 0; i < days.length; i++) days[i] = b.getInt();
        return days;
    }

    /** Who paid how much, and for whom. Null if it costs nothing. */
    Costs.Cost cost() {
        ByteBuffer b = read(COST);
        if (b == null) return null;
        long cents = b.getLong();
        int payer = b.getInt();
        return new Costs.Cost(payer, cents, rest(b));
    }

    /** Some of us pay together. */
    Costs.Purse purse() {
        ByteBuffer b = read(PURSE);
        return b == null ? null : new Costs.Purse(b.getInt(), b.get() == 1, rest(b));
    }

    /** Money that has gone from one hand to another. */
    Costs.Payment paid() {
        ByteBuffer b = read(PAID);
        return b == null ? null : new Costs.Payment(b.getInt(), b.getInt(), b.getLong());
    }

    private static Set<Integer> rest(ByteBuffer b) {
        Set<Integer> s = new TreeSet<>();
        while (b.remaining() >= 4) s.add(b.getInt());
        return s;
    }

    static byte[] number(int n) {
        return n == 0 ? new byte[0] : ByteBuffer.allocate(4).putInt(n).array();
    }

    static byte[] hour(int minutes) {
        return minutes < 0 ? new byte[0] : ByteBuffer.allocate(2).putShort((short) minutes).array();
    }

    static byte[] flag(boolean yes) {
        return new byte[]{(byte) (yes ? 1 : 0)};
    }

    static byte[] cost(long cents, int payer, Set<Integer> who) {
        return people(ByteBuffer.allocate(12 + 4 * who.size()).putLong(cents).putInt(payer), who);
    }

    static byte[] purse(int keeper, boolean one, Set<Integer> who) {
        return people(ByteBuffer.allocate(5 + 4 * who.size()).putInt(keeper).put((byte) (one ? 1 : 0)), who);
    }

    static byte[] paid(int from, int to, long cents) {
        return ByteBuffer.allocate(16).putInt(from).putInt(to).putLong(cents).array();
    }

    private static byte[] people(ByteBuffer b, Set<Integer> who) {
        for (int p : who) b.putInt(p);
        return b.array();
    }

    /** What comes from another phone may be anything. Empty means that somebody has taken it away. */
    boolean sane(int field, byte[] v) {
        if (field == TEXT || field == AMOUNT) {
            String s = Note.clean(v);
            return v.length <= (field == TEXT ? LONGEST : MUCH) && Arrays.equals(s.getBytes(UTF_8), v);
        }
        if (field == DONE || field == DROP) return v.length == 1 && (v[0] == 1 || v[0] == 0 && field == DONE);
        if (v.length == 0) return field > 0 && field < FIELDS;
        ByteBuffer b = ByteBuffer.wrap(v);
        if (field == SHOP) return v.length == 1 && v[0] >= 0 && v[0] <= Shop.OTHER;
        if (field == EVENT) return v.length == 1 && v[0] == 1;
        if (field == HOUR) return v.length == 2 && b.getShort(0) >= 0 && b.getShort(0) < 24 * 60;
        if (field == BOUGHT) {
            if (v.length % 4 != 0 || v.length > 4 * Shop.KEEP) return false;
            for (int last = 0; b.hasRemaining(); ) {
                int d = b.getInt();
                if (d <= last || d > 100_000) return false;
                last = d;
            }
            return true;
        }
        if (field == WHO) return v.length == 4 && isFor(b.getInt());
        if (field == DAY) return v.length == 4 && day(b.getInt());
        if (field == PAID) return v.length == 16 && isFor(b.getInt()) && isFor(b.getInt()) && b.getInt(0) != b.getInt(4) && money(b.getLong());
        int head = field == COST ? 12 : field == PURSE ? 5 : 0;
        if (head == 0 || v.length < head + 4 || (v.length - head) % 4 != 0) return false;
        if (field == COST && !money(b.getLong()) || !isFor(b.getInt())) return false;
        if (field == PURSE && (b.get() & ~1) != 0) return false;
        Set<Integer> who = new TreeSet<>();
        while (b.hasRemaining()) {
            int p = b.getInt();
            if (!isFor(p) || !who.add(p)) return false;
        }
        return field == COST || who.contains(ByteBuffer.wrap(v).getInt()) && who.size() > 1;
    }

    private static boolean money(long cents) {
        return cents > 0 && cents <= Costs.MOST;
    }

    static boolean day(int d) {
        int month = d / 100 % 100, day = d % 100;
        return d >= 2020_01_01 && d <= 2199_12_31 && month >= 1 && month <= 12 && day >= 1 && day <= java.time.YearMonth.of(d / 10_000, month).lengthOfMonth();
    }
}
