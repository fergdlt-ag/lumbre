package app.lumbre;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Who holds our few Bluetooth places. Anybody may connect, since there is no pairing, but only the family can make a packet that
 * opens. Whoever has not sent one yet is a stranger: they get few places, and for a short time, so that they cannot keep the family out.
 */
final class Guests<L> {
    static final int MOST = 6, STRANGERS = 3; // the radio cannot hold many more
    static final long PROVE = 30_000, SOON = 5_000;

    private final Map<L, Long> strangers = new LinkedHashMap<>(); // since when, the oldest first
    private final List<L> family = new ArrayList<>();

    /** Is there a place, or a stranger who has had time enough? */
    synchronized boolean room(long now) {
        return strangers.size() < STRANGERS && strangers.size() + family.size() < MOST
                || !strangers.isEmpty() && now - strangers.values().iterator().next() >= SOON;
    }

    /** Somebody connects. Returns whom to hang up on: nobody, a stranger who makes way, or the newcomer. Null means nobody. */
    synchronized L enter(L l, long now) {
        if (!room(now)) return l;
        L out = null;
        if (strangers.size() >= STRANGERS || strangers.size() + family.size() >= MOST) strangers.remove(out = strangers.keySet().iterator().next());
        strangers.put(l, now);
        return out;
    }

    /** They have sent something that only the family can make. True the first time. */
    synchronized boolean prove(L l) {
        return strangers.remove(l) != null && family.add(l);
    }

    synchronized boolean stranger(L l) {
        return strangers.containsKey(l);
    }

    synchronized void leave(L l) {
        strangers.remove(l);
        family.remove(l);
    }

    /** Strangers do not count. */
    synchronized int count() {
        return family.size();
    }
}
