package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Who is who. A person belongs to the tribe, not to a phone: when Luna changes phones, an admin says
 * "Luna is now here", and she is still Luna. Only the word of an admin changes this list.
 */
final class Tribe {
    static final class Person {
        int id, when, animal;   // when: the date of the last admin decision about this person
        long device;            // the phone that speaks for this person now
        boolean admin, gone;
        String name = "";
        long seen;              // not part of the list, just what we notice. 0 after a goodbye
        long heard;             // the last sign of life, whatever it was
        boolean ears;           // they are listening: what we say sounds there at once
        long told;              // when they said so, by their clock
        int server;             // the family's latest meeting place where they have been

        boolean awake(long now) {
            return now - seen < 30 * 60_000;
        }
    }

    static final int ENTRY = 4 + 8 + 4 + 1 + 1 + Packet.NAME; // 42 bytes
    static final int SAME = 0, JOINED = 1, MOVED = 2, LEFT = 3, OTHER = 4;

    private final Map<Integer, Person> all = new TreeMap<>();

    /** The first phone gives a person their number for life. */
    static int number(long device) {
        int n = (int) (device >>> 32);
        return n == 0 ? 1 : n;
    }

    Person get(int id) {
        return all.get(id);
    }

    Person byDevice(long device) {
        for (Person p : all.values()) if (p.device == device && !p.gone) return p;
        return null;
    }

    /** Everybody in the tribe today. */
    List<Person> people() {
        List<Person> out = new ArrayList<>();
        for (Person p : all.values()) if (!p.gone) out.add(p);
        return out;
    }

    /** Takes in one decision. The latest one about each person wins, on every phone alike. */
    int merge(Person n, long now) {
        Person o = all.get(n.id);
        if (n.when > now / 1000 + 86_400) return SAME; // from an impossible future
        if (o != null && (n.when < o.when || n.when == o.when && n.device <= o.device)) return SAME;
        if (o != null) {
            n.seen = n.device == o.device ? o.seen : 0;
            n.heard = n.device == o.device ? o.heard : 0;
            n.ears = n.device == o.device && o.ears;
            n.told = n.device == o.device ? o.told : 0;
            n.server = n.device == o.device ? o.server : 0;
            if (!o.name.isEmpty()) { // names come fresh from their owners
                n.name = o.name;
                n.animal = o.animal;
            }
        }
        all.put(n.id, n);
        if (n.gone) return o == null || o.gone ? SAME : LEFT;
        if (o == null || o.gone) return JOINED;
        return o.device != n.device ? MOVED : OTHER;
    }

    /** A copy to change and merge back, dated so that it wins. */
    Person draft(int id, long now) {
        Person o = all.get(id), n = new Person();
        n.id = id;
        n.when = (int) (now / 1000);
        if (o != null) {
            n.when = Math.max(n.when, o.when + 1);
            n.device = o.device;
            n.admin = o.admin;
            n.gone = o.gone;
            n.animal = o.animal;
            n.name = o.name;
        }
        return n;
    }

    /** Equal on two phones only if both hold the same decisions. */
    int fingerprint() {
        int h = 1;
        for (Person p : all.values()) h = 31 * h + Arrays.hashCode(new long[]{p.id, p.device, p.when, p.admin ? 1 : 0, p.gone ? 1 : 0});
        return h;
    }

    byte[] toBytes() {
        ByteBuffer b = ByteBuffer.allocate(all.size() * ENTRY);
        for (Person p : all.values()) b.putInt(p.id).putLong(p.device).putInt(p.when)
                .put((byte) ((p.admin ? 1 : 0) | (p.gone ? 2 : 0))).put((byte) p.animal).put(Arrays.copyOf(p.name.getBytes(UTF_8), Packet.NAME));
        return b.array();
    }

    static List<Person> read(byte[] raw) {
        List<Person> out = new ArrayList<>();
        for (ByteBuffer b = ByteBuffer.wrap(raw); b.remaining() >= ENTRY; ) {
            Person p = new Person();
            p.id = b.getInt();
            p.device = b.getLong();
            p.when = b.getInt();
            int f = b.get();
            p.admin = (f & 1) != 0;
            p.gone = (f & 2) != 0;
            p.animal = b.get() & 255;
            byte[] name = new byte[Packet.NAME];
            b.get(name);
            p.name = Note.clean(name);
            if (p.id != 0) out.add(p); // zeros are padding
        }
        return out;
    }
}
