package app.lumbre;

import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Something at home that says how it is: a sensor, an oven. One phone stays near it and speaks for it. */
final class Thing {
    /** What can be said, in hundredths. Never used twice. A version that does not know one leaves it out. */
    static final int TEMPERATURE = 1, HUMIDITY = 2, RADON = 3, RADON_LONG = 4, CO2 = 5, VOC = 6, PRESSURE = 7, KNOWN = 8;
    static final int NAME = 32, SAYS = 12;
    static final int TOO_MUCH = 300_00; // Bq/m³ of radon: the most that Spain and Switzerland want at home

    final long id;
    final int host;     // whose phone speaks for it
    String name;
    long time;
    Map<Integer, Integer> says = new LinkedHashMap<>();

    Thing(long id, int host, String name) {
        this.id = id;
        this.host = host;
        this.name = name;
    }

    /** There is so much radon that one should open the windows. */
    boolean alarm() {
        return says.getOrDefault(RADON, 0) >= TOO_MUCH;
    }

    Thing copy() {
        Thing t = new Thing(id, host, name);
        t.time = time;
        t.says = new LinkedHashMap<>(says);
        return t;
    }

    byte[] pack() {
        byte[] n = name.getBytes(UTF_8);
        ByteBuffer b = ByteBuffer.allocate(8 + 8 + 1 + n.length + 1 + 5 * says.size()).putLong(id).putLong(time).put((byte) n.length).put(n).put((byte) says.size());
        for (Map.Entry<Integer, Integer> e : says.entrySet()) b.put((byte) (int) e.getKey()).putInt(e.getValue());
        return b.array();
    }

    /** Null if it is rubbish. */
    static Thing read(ByteBuffer b, int host) {
        if (b.remaining() < 18) return null;
        long id = b.getLong(), time = b.getLong();
        int size = b.get() & 255;
        if (size > NAME || b.remaining() < size + 1) return null;
        byte[] raw = Hearth.read(b, new byte[size]);
        String name = Note.clean(raw).trim();
        int n = b.get() & 255;
        if (name.isEmpty() || n > SAYS || b.remaining() < 5 * n) return null;
        Thing t = new Thing(id, host, name);
        t.time = time;
        for (; n > 0; n--) {
            int what = b.get() & 255, value = b.getInt();
            if (what > 0 && what < KNOWN) t.says.put(what, value);
        }
        return t;
    }
}
