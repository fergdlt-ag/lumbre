package app.lumbre;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.LinkedHashMap;
import java.util.Map;

/** What the air sensors of Airthings say, as the maker publishes it for its own library. Only reading, nothing of Android. */
final class Airwave {
    static final int MAKER = 820;
    static final int PLUS = 2930, RADON = 2950, MINI = 2920; // the serial number begins with the model
    static final String VALUES = "-ade7-11e4-89d3-123b93f75cba"; // the end of all their names

    private Airwave() { }

    /** The number under its lid, or 0 if it is not one that we can read. */
    static long serial(byte[] shown) {
        if (shown == null || shown.length < 4) return 0;
        long n = ByteBuffer.wrap(shown).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xFFFFFFFFL;
        return where(n) == null ? 0 : n;
    }

    /** It speaks only with another one of the same maker, and not with us. */
    static boolean busy(byte[] shown) {
        long n = serial(shown);
        if (n == 0 || n / 1_000_000 == MINI || shown.length < 6) return false;
        int flags = ByteBuffer.wrap(shown).order(ByteOrder.LITTLE_ENDIAN).getShort(4) & 0xFFFF;
        return flags != 0x5AA5 && (flags & 1 << 12) != 0;
    }

    /** Under which name it keeps its values. */
    static String where(long serial) {
        int model = (int) (serial / 1_000_000);
        return serial < 1_000_000_000L || serial > 9_999_999_999L ? null : model == PLUS ? "b42e2a68" + VALUES : model == RADON ? "b42e4dcc" + VALUES : model == MINI ? "b42e3b98" + VALUES : null;
    }

    /** Everything in hundredths. What the sensor does not know yet, after new batteries for example, is not there. */
    static Map<Integer, Integer> read(long serial, byte[] v) {
        Map<Integer, Integer> out = new LinkedHashMap<>();
        if (v == null || where(serial) == null || v.length != 20) return out;
        ByteBuffer b = ByteBuffer.wrap(v).order(ByteOrder.LITTLE_ENDIAN);
        int model = (int) (serial / 1_000_000);
        if (model == MINI) {
            put(out, Thing.TEMPERATURE, u(b, 2) - 273_15, -40_00, 100_00);
            put(out, Thing.HUMIDITY, u(b, 6), 0, 100_00);
            put(out, Thing.PRESSURE, u(b, 4) * 2, 0, 1310_00);
            put(out, Thing.VOC, u(b, 8) * 100, 0, 65534_00);
            return out;
        }
        put(out, Thing.RADON, u(b, 4) * 100, 0, 16383_00);
        put(out, Thing.RADON_LONG, u(b, 6) * 100, 0, 16383_00);
        int wet = (v[1] & 255) * 50;
        put(out, Thing.HUMIDITY, wet, 0, 100_00);
        if (wet <= 100_00 && u(b, 8) != 0xFFFF) put(out, Thing.TEMPERATURE, b.getShort(8), -40_00, 100_00);
        if (model == RADON) return out;
        put(out, Thing.CO2, u(b, 12) * 100, 0, 65534_00);
        put(out, Thing.VOC, u(b, 14) * 100, 0, 65534_00);
        put(out, Thing.PRESSURE, u(b, 10) * 2, 0, 1310_00);
        return out;
    }

    private static int u(ByteBuffer b, int at) {
        return b.getShort(at) & 0xFFFF;
    }

    private static void put(Map<Integer, Integer> out, int what, int value, int least, int most) {
        if (value >= least && value <= most) out.put(what, value);
    }
}
