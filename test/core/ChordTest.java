package app.lumbre;

import static app.lumbre.CoreTest.check;

final class ChordTest {
    private static final boolean UP = true, DOWN = false;

    static void run() {
        Chord c = new Chord();
        check(c.press(UP, false) == 0 && c.release(UP) == Chord.LOUDER && c.late() == 0, "a short press is one step, and only one");
        check(c.press(DOWN, false) == 0 && c.late() == Chord.SOFTER && c.press(DOWN, true) == Chord.SOFTER && c.release(DOWN) == 0, "held, it goes on");
        check(c.press(DOWN, false) == 0 && c.press(DOWN, true) == 0, "but not before its moment");
        check(c.press(UP, false) == Chord.TALK && c.late() == 0, "both together talk, and the volume stays");
        check(c.press(UP, true) == 0 && c.press(DOWN, true) == 0, "while they are held");
        check(c.release(DOWN) == Chord.STOP && c.press(UP, true) == 0, "until one is let go");
        check(c.press(DOWN, false) == 0 && c.release(DOWN) == 0 && c.release(UP) == 0, "and nothing more until both are");
        check(c.press(UP, false) == 0 && c.release(UP) == Chord.LOUDER, "then all begins again");
        c.press(UP, false);
        c.press(DOWN, false);
        c.forget();
        check(c.release(UP) == 0 && c.release(DOWN) == 0 && c.press(DOWN, false) == 0 && c.release(DOWN) == Chord.SOFTER, "also if another window came in between");
        // Whatever the fingers do, every TALK has its STOP before the next one, and it never talks with less than two keys.
        boolean up = false, down = false, talks = false;
        for (int n = 0; n < 20_000; n++) {
            boolean key = TribeTest.luck.nextBoolean();
            int does;
            if (TribeTest.luck.nextInt(5) == 0) does = c.late();
            else if (key ? up : down) {
                if (TribeTest.luck.nextBoolean()) does = c.press(key, true);
                else {
                    does = c.release(key);
                    if (key) up = false;
                    else down = false;
                }
            } else {
                does = c.press(key, false);
                if (key) up = true;
                else down = true;
            }
            if (does == Chord.TALK && (talks || !up || !down) || does == Chord.STOP && !talks) throw new AssertionError("step " + n);
            if (does == Chord.TALK) talks = true;
            if (does == Chord.STOP) talks = false;
            if (talks && !(up && down)) throw new AssertionError("talks alone, step " + n);
        }
        check(true, "whatever the fingers do");
    }
}
