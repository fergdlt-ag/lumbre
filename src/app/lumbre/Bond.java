package app.lumbre;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Somebody's animal eats what we say to each other, and most of all that we see each other: it grows with those days, and is hungry when they stop.
 * Nothing is sent for it. Each phone reads it in the messages it has, where what is deleted no longer counts, and in Days.
 * It says that we talk, and never that somebody can be trusted.
 */
final class Bond {
    static final int SMALL = 0, MEDIUM = 1, LARGE = 2;
    static final int FED = 0, HUNGRY = 1, STARVING = 2;
    static final int MOUTHFUL = 6; // what each of the two can give in a day: a hundred messages feed no more than a good talk
    private static final int GROWN = 5 * 2 * MOUTHFUL, BIG = 25 * 2 * MOUTHFUL, PACE = 10;

    int size, hunger;

    /** How much one message feeds. Between two it is worth twice as much as said to several. */
    private static int food(Item i) {
        int n = i.kind == Item.VOICE ? i.length > 0 && i.length < 5 ? 0 : 6 : i.media() || i.kind == Item.OUTING ? 4 : i.kind == Item.TEXT ? 2 : 0;
        return i.list.length > 2 ? n / 2 : n;
    }

    /** For each person that we have ever talked to, or seen. */
    static Map<Integer, Bond> of(int me, Iterable<Item> said, Map<Integer, ? extends Iterable<Integer>> met, long now) {
        Map<Integer, TreeMap<Long, int[]>> days = new HashMap<>(); // person -> day -> what they gave, what we gave
        Map<Integer, Long> last = new HashMap<>();
        for (Item i : said) {
            int food = food(i);
            if (food == 0 || i.time > now || !i.isFor(me)) continue;
            for (int p : i.list) if (p != me && (i.author == me || i.author == p)) {
                int[] day = days.computeIfAbsent(p, x -> new TreeMap<>()).computeIfAbsent(i.time / Keys.DAY, x -> new int[2]);
                int who = i.author == me ? 1 : 0;
                day[who] = Math.min(MOUTHFUL, day[who] + food);
                last.merge(p, i.time, Math::max);
            }
        }
        for (Map.Entry<Integer, ? extends Iterable<Integer>> e : met.entrySet()) for (long d : e.getValue()) if (d * Keys.DAY <= now) {
            int[] day = days.computeIfAbsent(e.getKey(), x -> new TreeMap<>()).computeIfAbsent(d, x -> new int[2]);
            for (int who = 0; who < 2; who++) day[who] += MOUTHFUL; // on top of what we say: more than any voice alone
            last.merge(e.getKey(), Math.min(now, (d + 1) * Keys.DAY), Math::max);
        }
        Map<Integer, Bond> out = new HashMap<>();
        for (Map.Entry<Integer, TreeMap<Long, int[]>> e : days.entrySet()) {
            int they = 0, we = 0;
            for (int[] d : e.getValue().values()) {
                they += d[0];
                we += d[1];
            }
            Bond b = new Bond();
            int eaten = Math.min(they + we, 4 * Math.min(they, we)); // it takes two
            b.size = eaten >= BIG ? LARGE : eaten >= GROWN ? MEDIUM : SMALL;
            // Everybody has their own pace: every day with some, once a month with others.
            Long[] when = e.getValue().keySet().toArray(new Long[0]);
            when = Arrays.copyOfRange(when, Math.max(0, when.length - PACE), when.length);
            double usual = when.length < 3 ? 7 : Math.max(1, Math.min(30, (when[when.length - 1] - when[0]) / (when.length - 1.0)));
            double quiet = (now - last.get(e.getKey())) / (double) Keys.DAY;
            b.hunger = quiet > Math.max(6, 5 * usual) ? STARVING : quiet > 2 * usual ? HUNGRY : FED;
            out.put(e.getKey(), b);
        }
        return out;
    }
}
