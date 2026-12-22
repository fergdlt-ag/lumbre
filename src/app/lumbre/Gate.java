package app.lumbre;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Lets each genuine packet through once. Stops replays, and echoes when Wi-Fi and internet both deliver. */
final class Gate {
    private final Map<String, long[]> seen = new HashMap<>(); // stream -> {highest number, last 64 seen, when}

    boolean fresh(byte[] stream, int seq, long now) {
        seen.values().removeIf(s -> now - s[2] > 3 * Keys.SKEW);
        long[] s = seen.computeIfAbsent(Arrays.toString(stream), k -> new long[]{seq, 0, now});
        s[2] = now;
        long ahead = seq - s[0];
        if (ahead > 0) {
            s[1] = ahead > 63 ? 0 : s[1] << ahead;
            s[0] = seq;
        }
        long bit = ahead > 0 ? 1 : ahead < -63 ? 0 : 1L << -ahead;
        if (bit == 0 || (s[1] & bit) != 0) return false;
        s[1] |= bit;
        return true;
    }
}
