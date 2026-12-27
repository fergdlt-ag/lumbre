package app.lumbre;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Something that Lumbre can do without. Off until somebody turns it on, for one tribe and on one phone: the one that is near the thing.
 * It is given nothing: neither messages, nor keys, nor who is in the tribe. It only says what its things say.
 *
 * One that needs no library is a class like this one. One that needs a library does not come in here: it would be an app of its own.
 */
abstract class Plugin {
    static final List<Plugin> ALL = Collections.singletonList(new Airthings());
    static final long HOUR = 60 * 60_000;

    static final class Found {
        final long serial;
        final int strength;
        final boolean busy;     // it is there, but it does not speak with us

        Found(long serial, int strength, boolean busy) {
            this.serial = serial;
            this.strength = strength;
            this.busy = busy;
        }
    }

    final String key;
    final int name, about;      // for people

    Plugin(String key, int name, int about) {
        this.key = key;
        this.name = name;
        this.about = about;
    }

    /** What Android has to allow. */
    abstract String[] needs();

    /** Looks around for a moment. */
    abstract void find(Context c, Consumer<List<Found>> then);

    /** Asks these how they are. What cannot be reached is left out. Not on the main thread, and it may take its time. */
    abstract void read(Context c, List<Long> serials, BiConsumer<Long, Map<Integer, Integer>> says);

    // ---------------------------------------------------------------- which ones are ours to read

    private String key(Camp camp) {
        return "plugin." + camp.id + "." + key;
    }

    List<Long> mine(Camp camp) {
        List<Long> out = new ArrayList<>();
        for (String s : Vault.prefs(camp.radio).getString(key(camp), "").split(",")) if (!s.isEmpty()) out.add(Long.parseLong(s));
        return out;
    }

    void mine(Camp camp, long serial, boolean yes) {
        List<Long> all = mine(camp);
        all.remove(serial);
        if (yes) all.add(serial);
        StringBuilder s = new StringBuilder();
        for (long one : all) s.append(s.length() > 0 ? "," : "").append(one);
        SharedPreferences.Editor e = Vault.prefs(camp.radio).edit();
        (all.isEmpty() ? e.remove(key(camp)) : e.putString(key(camp), s.toString())).apply();
    }

    /** Its number in the tribe. It does not give away the serial number. */
    long id(Camp camp, long serial) {
        try {
            byte[] all = java.security.MessageDigest.getInstance("SHA-256").digest((key + serial + "@" + camp.hearth.peers.me).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.nio.ByteBuffer.wrap(all).getLong();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------------------------------------------------------------- once an hour

    private static long next;
    private static final java.util.concurrent.ExecutorService QUIET = java.util.concurrent.Executors.newSingleThreadExecutor();

    /** Radio calls this at every beat. */
    static void beat(Radio r) {
        if (android.os.SystemClock.elapsedRealtime() < next) return;
        boolean any = false;
        for (Plugin p : ALL) for (Camp c : r.camps) any |= !p.mine(c).isEmpty();
        if (!any) return;
        next = android.os.SystemClock.elapsedRealtime() + HOUR - 60_000;
        now(r);
    }

    static void now(Radio r) {
        android.os.PowerManager.WakeLock wake = r.getSystemService(android.os.PowerManager.class).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "lumbre:things");
        wake.acquire(3 * 60_000);
        QUIET.execute(() -> {
            try {
                for (Plugin p : ALL) for (Camp c : r.camps) {
                    List<Long> mine = p.mine(c);
                    boolean may = true;
                    for (String n : p.needs()) may &= r.checkSelfPermission(n) == android.content.pm.PackageManager.PERMISSION_GRANTED;
                    if (mine.isEmpty() || !may) continue;
                    p.read(r, mine, (serial, says) -> {
                        long id = p.id(c, serial);
                        if (says.isEmpty()) return;
                        for (Thing t : c.hearth.things.list()) if (t.id == id) c.hearth.things.say(id, t.name, says); // its name was given when it was added
                    });
                }
            } catch (RuntimeException e) { // Bluetooth went off half way: in an hour again
                android.util.Log.w("lumbre", "things", e);
            } finally {
                if (wake.isHeld()) wake.release();
            }
        });
    }
}
