package app.lumbre;

/**
 * When to look for the family without the internet, so that nobody has to remember a "mode". Without coverage we ask once,
 * and if the person says "always", Bluetooth goes on when it is needed and off when it is not. Wi-Fi needs no question.
 */
final class Reach {
    static final int ASK = 0, AUTO = 1, ALWAYS = 2, NEVER = 3;
    static final long CALM = 20_000, STAY = 2 * 60_000, TRY = 10 * 60_000, PEEK = 30_000;

    private long since, back = -STAY, until; // without a connection since then, or -1. Connected again since. Bluetooth stays on until
    private boolean once, offered, insisted;

    Reach(long now) {
        since = now;
    }

    synchronized void link(boolean up, long now) {
        if (up && since >= 0) {
            since = -1;
            back = now;
        } else if (!up && since < 0) {
            if (now - back > STAY) once = offered = insisted = false; // another day, another question
            since = now;
        }
    }

    /** Not a lift or a tunnel: we have been without a connection for a while. */
    synchronized boolean lost(long now) {
        return since >= 0 && now - since >= CALM;
    }

    /** Only until there is coverage again. */
    synchronized void once() {
        once = true;
    }

    /** Somebody may be close by, and without coverage: look for them for a while. */
    synchronized void look(long now, long how) {
        until = Math.max(until, now + how);
    }

    /** Should Bluetooth be on? "Needed": somebody hears the others only through us. */
    synchronized boolean blue(int mode, long now, boolean needed) {
        if (mode == NEVER) return false;
        if (mode == ALWAYS) return true;
        if (mode == ASK && !once) return false;
        if (lost(now) || needed) look(now, STAY);
        return now < until;
    }

    /** Is this the moment to ask? Once when coverage is lost, and once more if the person then sends something. */
    synchronized boolean ask(int mode, long now, boolean sending) {
        if (mode != ASK || once || !lost(now) || (sending ? insisted : offered)) return false;
        offered = true;
        insisted |= sending;
        return true;
    }
}
