package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static java.nio.charset.StandardCharsets.UTF_8;

/** What there is to do, which day, and who owes whom, in each conversation. */
final class Tasks extends Part {
    private static final int TASK = 23, ALL = 24; // envelopes: something written, and "tell me everything, I have nothing"
    static final int MOST = 3000;
    private static final int HEAD = 1 + 8 + 1 + 1, FIELD = 1 + 8 + 4 + 1;

    private Map<Long, Task> tasks; // read from the disk when somebody first asks
    private final Set<Long> asked = new HashSet<>(); // phones that we have asked for everything
    private boolean dirty;

    Tasks(Hearth h) {
        super(h);
    }

    // ---------------------------------------------------------------- what the screens ask

    /** Those of one conversation: first what has a day, in order, then the rest as they came. */
    List<Task> of(long circle) {
        synchronized (h) {
            List<Task> out = new ArrayList<>();
            for (Task t : all().values()) if (!t.dropped() && t.circle() == circle) out.add(t.copy());
            out.sort((a, b) -> a.day() != b.day() ? Integer.compare(a.day() == 0 ? Integer.MAX_VALUE : a.day(), b.day() == 0 ? Integer.MAX_VALUE : b.day())
                    : born(a) != born(b) ? Long.compare(born(a), born(b)) : Long.compare(a.id, b.id));
            return out;
        }
    }

    /** Who is in this conversation, though nobody has written a word in it yet. Without us. */
    Set<Integer> people(long circle) {
        Set<Integer> out = new TreeSet<>();
        for (Task t : of(circle)) for (int p : t.list) if (p != h.me) out.add(p);
        return out;
    }

    private static long born(Task t) {
        long time = Long.MAX_VALUE;
        for (Task.Field f : t.fields) if (f != null) time = Math.min(time, f.time);
        return time;
    }

    /** How many are ours to do. */
    int mine(long circle) {
        int n = 0;
        for (Task t : of(circle)) if (t.who() == h.me && !t.done()) n++;
        return n;
    }

    /** A new one, for the people of this conversation. Nobody named: for all. */
    Task add(Set<Integer> to) {
        synchronized (h) {
            if (h.me == 0 || h.closed || all().size() >= MOST) return null;
            Item i = h.item(Item.TEXT, to);
            return new Task(i.id, i.family, i.list);
        }
    }

    /** Writes down what is different, and tells the others. */
    void write(Task t, int field, byte[] value) {
        synchronized (h) {
            if (h.me == 0 || h.closed || !t.sane(field, value)) return;
            Task now = all().get(t.id);
            if (now == null) now = new Task(t.id, t.family, t.list);
            Task.Field was = now.fields[field];
            if (was == null ? value.length == 0 : java.util.Arrays.equals(was.value, value)) return;
            Task.Field f = new Task.Field(value, was == null ? h.world.now() : Math.max(h.world.now(), was.time + 1), h.me);
            if (!now.write(field, f)) return;
            all().put(now.id, now);
            t.write(field, f);
            changed();
            for (int id : now.list) tell(h.tribe.get(id));
            if (field == Task.COST && value.length > 0) renew(now);
        }
    }

    /** We need these. What was bought before comes back to the list, with its memory. */
    void need(Set<Integer> people, String typed) {
        synchronized (h) {
            for (String[] one : Shop.read(typed)) need(people, one[0], one[1]);
        }
    }

    private void need(Set<Integer> people, String name, String amount) {
        Task now = add(people);
        if (now == null) return;
        int[] days = {};
        int section = 0;
        for (Task t : of(now.circle())) {
            if (!t.shop() || !Shop.key(t.text()).equals(Shop.key(name))) continue;
            if (sees(t, now.list)) {
                if (t.done()) write(t, Task.AMOUNT, amount(amount)); // the one of last time no longer counts
                else if (!amount.isEmpty()) write(t, Task.AMOUNT, amount(amount));
                write(t, Task.DONE, Task.flag(false));
                return;
            }
            days = t.bought(); // somebody has come since then, and does not know it
            section = t.section();
            write(t, Task.DROP, Task.flag(true));
        }
        write(now, Task.TEXT, text(name));
        write(now, Task.SHOP, new byte[]{(byte) section});
        write(now, Task.AMOUNT, amount(amount));
        write(now, Task.BOUGHT, Shop.days(days));
    }

    /** It is in the basket, or not after all. */
    void bought(Shop.Product p, boolean yes, int today) {
        synchronized (h) {
            for (Task t : p.all) {
                write(t, Task.DONE, Task.flag(yes));
                write(t, Task.BOUGHT, Shop.days(yes ? Shop.bought(p.days, today) : Shop.notToday(p.days, today)));
            }
        }
    }

    static byte[] amount(String s) {
        List<String> all = Note.split(Note.clean(s.trim().getBytes(UTF_8)), Task.MUCH);
        return all.isEmpty() ? new byte[0] : all.get(0).getBytes(UTF_8);
    }

    static byte[] text(String s) {
        List<String> all = Note.split(Note.clean(s.getBytes(UTF_8)), Task.LONGEST);
        return all.isEmpty() ? new byte[0] : all.get(0).getBytes(UTF_8);
    }

    /**
     * What the same people have spent together. Somebody who came later does not know of what was spent before: so that is settled apart,
     * and each of these sums is the same on the phone of everybody who sees it.
     */
    static final class Account {
        final int[] list;
        final boolean family;
        final List<Task> costs = new ArrayList<>(); // also what has been given back
        Map<Integer, Long> balances;
        List<Costs.Payment> payments;

        Account(Task t) {
            list = t.list;
            family = t.family;
        }
    }

    List<Account> accounts(long circle) {
        Map<Long, Account> all = new LinkedHashMap<>();
        List<Task> of = of(circle);
        for (Task t : of) if (t.cost() != null || t.paid() != null) all.computeIfAbsent(Item.circle(t.list), x -> new Account(t)).costs.add(t);
        for (Account a : all.values()) {
            List<Costs.Cost> spent = new ArrayList<>();
            for (Task t : a.costs) {
                if (t.cost() != null) spent.add(t.cost());
                Costs.Payment p = t.paid();
                if (p != null) spent.add(new Costs.Cost(p.from, p.cents, java.util.Collections.singleton(p.to))); // whoever gives money has paid something for the other
            }
            a.balances = Costs.balances(spent, purses(of, a.list).values());
            a.payments = Costs.settle(a.balances);
        }
        return new ArrayList<>(all.values());
    }

    /** Who pays together, as far as all of these people know. In two at once? Then the older one counts, on every phone. */
    static Map<Task, Costs.Purse> purses(List<Task> of, int[] list) {
        List<Task> all = new ArrayList<>(of);
        all.sort((a, b) -> born(a) != born(b) ? Long.compare(born(a), born(b)) : Long.compare(a.id, b.id));
        Map<Task, Costs.Purse> out = new LinkedHashMap<>();
        Set<Integer> taken = new HashSet<>();
        for (Task t : all) {
            Costs.Purse p = t.purse();
            if (p == null || !sees(t, list)) continue;
            Set<Integer> who = new TreeSet<>(p.who);
            who.removeAll(taken);
            if (!who.contains(p.keeper) || who.size() < 2) continue;
            taken.addAll(who);
            out.put(t, new Costs.Purse(p.keeper, p.one, who));
        }
        return out;
    }

    private static boolean sees(Task t, int[] list) {
        for (int p : list) if (!t.isFor(p)) return false;
        return true;
    }

    /** Somebody has come since then, and has to know who pays together: it is written once more, for all who are here now. */
    private void renew(Task cost) {
        List<Task> of = of(cost.circle());
        Map<Task, Costs.Purse> count = new LinkedHashMap<>();
        for (Task t : of) if (t.purse() != null && !sees(t, cost.list)) count.put(t, purses(of, t.list).get(t)); // null: another one counted
        for (Map.Entry<Task, Costs.Purse> e : count.entrySet()) {
            Costs.Purse p = e.getValue();
            Task now = new Task(Keys.RANDOM.nextLong(), cost.family, cost.list);
            if (p != null) write(now, Task.PURSE, Task.purse(p.keeper, p.one, p.who));
            if (p == null || now.purse() != null) write(e.getKey(), Task.DROP, Task.flag(true));
        }
    }

    // ---------------------------------------------------------------- between phones

    private void changed() {
        dirty = true;
        h.keep();
        h.world.changed();
    }

    private boolean trusted(Tribe.Person p) {
        return p != null && p.id != h.me && !p.gone && !h.unproven.contains(p.device) && h.peers.ready(p.device);
    }

    /** What this person does not have yet. Each of us says only what we wrote ourselves, and gives back to others what was theirs. */
    private void tell(Tribe.Person p) {
        if (h.me == 0 || h.closed || !trusted(p)) return;
        for (Task t : all().values()) {
            if (!t.isFor(p.id)) continue;
            ByteBuffer b = null;
            for (int k = 1; k < Task.FIELDS; k++) {
                Task.Field f = t.fields[k];
                if (f == null || f.by != h.me && f.by != p.id || f.told.contains(p.id)) continue;
                if (b != null && b.remaining() < FIELD + f.value.length) b = post(p, b);
                if (h.mail.pending(p.device) >= Mail.EACH) return; // the rest goes when we meet again
                if (b == null) b = head(t);
                b.put((byte) k).putLong(f.time).putInt(f.by).put((byte) f.value.length).put(f.value);
                f.told.add(p.id);
                dirty = true;
            }
            if (b != null) post(p, b);
        }
    }

    private static ByteBuffer head(Task t) {
        ByteBuffer b = ByteBuffer.allocate(Note.INSIDE - 1).putLong(t.id).put((byte) (t.family ? 1 : 0)).put((byte) t.list.length);
        for (int p : t.list) b.putInt(p);
        return b;
    }

    private ByteBuffer post(Tribe.Person p, ByteBuffer b) {
        h.post(p.device, Hearth.inside(TASK, b.array()), 0, false);
        return null;
    }

    @Override
    void met(Tribe.Person p) {
        if (!trusted(p)) return;
        all();
        if (asked.add(p.device)) { // this phone is new, or had a version that knew nothing of this
            h.post(p.device, Hearth.inside(ALL, new byte[0]), 0, false);
            dirty = true;
        }
        tell(p);
        if (dirty) h.keep();
    }

    @Override
    boolean knows(int kind) {
        return kind == TASK || kind == ALL;
    }

    @Override
    boolean hear(int kind, Tribe.Person from, ByteBuffer b) {
        if (from == null) return true;
        boolean known = !h.unproven.contains(from.device);
        if (kind == ALL || !known) {
            all();
            if (!known && !asked.remove(from.device) && kind == TASK) return true;
            for (Task t : tasks.values()) for (Task.Field f : t.fields) if (f != null) f.told.remove(from.id);
            if (!known) { // nothing in or out until somebody has said that it is them. Then we begin from the beginning
                dirty = true;
                return true;
            }
            tell(from);
            changed();
            return true;
        }
        long id = b.getLong();
        boolean family = b.get() == 1;
        int n = b.get();
        if (n < 2 || n > Item.PEOPLE) return true;
        int[] list = new int[n];
        for (int k = 0; k < n; k++) if ((list[k] = b.getInt()) <= (k == 0 ? Integer.MIN_VALUE : list[k - 1])) return true;
        Task t = all().get(id);
        if (t == null && all().size() >= MOST) return true;
        if (t == null) t = new Task(id, family, list);
        if (t.family != family || !java.util.Arrays.equals(t.list, list) || !t.isFor(from.id) || !t.isFor(h.me)) return true;
        boolean news = false, ours = t.who() == h.me && !t.text().isEmpty(); // the words may come after
        while (b.remaining() >= FIELD) {
            int field = b.get();
            if (field == 0) break;
            long time = b.getLong();
            int by = b.getInt(), size = b.get() & 255;
            if (size > b.remaining()) break;
            byte[] value = Hearth.read(b, new byte[size]);
            // Nobody speaks for others. Only what we wrote ourselves, on a phone that we no longer have, may come from somebody else.
            boolean back = by == h.me && h.first.returning() && time < h.welcomed;
            if (field < 0 || field >= Task.FIELDS || by != from.id && !back || time > h.world.now() + Keys.SKEW || !t.sane(field, value)) continue;
            Task.Field f = new Task.Field(value, time, by);
            f.told.add(from.id);
            news |= t.write(field, f);
        }
        if (!news) return true;
        all().put(id, t);
        if (!ours && t.who() == h.me && !t.text().isEmpty() && !t.done()) h.world.asked(from, t);
        changed();
        return true;
    }

    // ---------------------------------------------------------------- on the disk

    private Map<Long, Task> all() {
        if (tasks != null) return tasks;
        tasks = new TreeMap<>();
        byte[] saved = h.disk.load("tasks");
        if (saved == null) return tasks;
        ByteBuffer b = ByteBuffer.wrap(saved);
        for (int n = b.getInt(); n > 0; n--) asked.add(b.getLong());
        while (b.hasRemaining()) {
            long id = b.getLong();
            boolean family = b.get() == 1;
            Task t = new Task(id, family, people(b));
            for (int k = b.get(); k != 0; k = b.get()) {
                long time = b.getLong();
                int by = b.getInt();
                Task.Field f = new Task.Field(Hearth.read(b, new byte[b.get() & 255]), time, by);
                for (int p : people(b)) f.told.add(p);
                if (k > 0 && k < Task.FIELDS) t.fields[k] = f;
            }
            tasks.put(id, t);
        }
        return tasks;
    }

    private static int[] people(ByteBuffer b) {
        int[] a = new int[b.get() & 255];
        for (int k = 0; k < a.length; k++) a[k] = b.getInt();
        return a;
    }

    private static void people(ByteBuffer b, Collection<Integer> all) {
        b.put((byte) all.size());
        for (int p : all) b.putInt(p);
    }

    @Override
    void save() {
        if (!dirty) return;
        dirty = false;
        int size = 4 + 8 * asked.size();
        for (Task t : tasks.values()) {
            size += 11 + 4 * t.list.length;
            for (Task.Field f : t.fields) if (f != null) size += FIELD + 1 + f.value.length + 4 * f.told.size();
        }
        ByteBuffer b = ByteBuffer.allocate(size).putInt(asked.size());
        for (long d : asked) b.putLong(d);
        for (Task t : tasks.values()) {
            b.putLong(t.id).put((byte) (t.family ? 1 : 0)).put((byte) t.list.length);
            for (int p : t.list) b.putInt(p);
            for (int k = 1; k < Task.FIELDS; k++) {
                Task.Field f = t.fields[k];
                if (f == null) continue;
                b.put((byte) k).putLong(f.time).putInt(f.by).put((byte) f.value.length).put(f.value);
                people(b, f.told);
            }
            b.put((byte) 0);
        }
        h.disk.save("tasks", b.array());
    }
}
