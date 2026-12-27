package app.lumbre;

/**
 * The two volume keys. One of them moves the volume, and both together talk for as long as they are held.
 * Two fingers never land at once: so a single key waits a moment before it means anything.
 */
final class Chord {
    static final int NOTHING = 0, LOUDER = 1, SOFTER = 2, TALK = 3, STOP = 4;
    static final long WAIT = 250;

    private boolean up, down;       // which ones are held
    private boolean both;           // they were together: until both are let go, no key moves the volume
    private boolean talking;        // and still are
    private boolean waiting;        // one is held, and has not done anything yet

    private int step() {
        return up ? LOUDER : SOFTER;
    }

    /** @param again Android repeats a key that is held */
    int press(boolean louder, boolean again) {
        if (both) return keep(louder, NOTHING);
        if (louder ? up : down) return again && !waiting ? step() : NOTHING;
        keep(louder, 0);
        if (up && down) {
            both = talking = true;
            waiting = false;
            return TALK;
        }
        waiting = true;
        return NOTHING;
    }

    private int keep(boolean louder, int then) {
        if (louder) up = true;
        else down = true;
        return then;
    }

    /** The moment is over, and the other one has not come. */
    int late() {
        if (!waiting) return NOTHING;
        waiting = false;
        return step();
    }

    int release(boolean louder) {
        if (!(louder ? up : down)) return NOTHING;
        int does = both ? talking ? STOP : NOTHING : waiting ? step() : NOTHING;
        waiting = talking = false;
        if (louder) up = false;
        else down = false;
        if (!up && !down) both = false;
        return does;
    }

    /** Another window has come in between, and nobody will tell us when they are let go. */
    void forget() {
        up = down = both = talking = waiting = false;
    }
}
