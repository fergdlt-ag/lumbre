package app.lumbre;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;

import static app.lumbre.CoreTest.check;

/** My shadow: what is written down of a walk or a run. */
final class EffortTest {
    private static final int LAT = 42_600_000, LON = 700_000;

    /** So many metres to the north of the start. */
    private static int north(double metres) {
        return LAT + (int) Math.round(metres / .111195);
    }

    private static Effort begin(long id) {
        Effort e = new Effort(id);
        e.began = 5_000_000;
        e.boot = 7;
        return e;
    }

    static void run() throws Exception {
        // the clock, and how far
        Effort e = begin(1);
        for (int s = 0; s <= 600; s += 2) e.add(e.began + s * 1000L, north(s * 3), LON, 4);
        e.finish(e.began + 600_000);
        check(e.points.size() == 301 && e.lasted == 600_000 && Math.abs(e.far - 1800) < 15 && e.missing == 0 && e.whole(), "ten minutes at three metres a second: " + e.far);
        check(!e.add(e.began + 601_000, north(1803), LON, 4), "after the end nothing more comes in");

        Effort still = begin(2);
        for (int s = 0; s <= 1200; s += 2) still.add(still.began + s * 1000L, LAT + TribeTest.luck.nextInt(40) - 20, LON + TribeTest.luck.nextInt(40) - 20, 4);
        still.finish(still.began + 1_200_000);
        check(still.far < 30 && still.lasted == 1_200_000 && !still.whole(), "standing still is no distance, but the time goes on: " + still.far);

        Effort light = begin(3);
        for (int s = 0; s <= 300; s += 2) light.add(light.began + s * 1000L, north(Math.min(s, 100) * 3 + Math.max(0, s - 200) * 3), LON, 4);
        light.finish(light.began + 300_000);
        check(light.lasted == 300_000 && Math.abs(light.far - 600) < 15 && light.missing == 0, "a red light counts, and nothing is missing for it");

        Effort slow = begin(9);
        for (int s = 0; s <= 400; s += 2) slow.add(slow.began + s * 1000L, north(s * 3), LON, 4);
        slow.finish(slow.began + 301_000); // the button, and then a minute and a half until "Save"
        check(slow.lasted == 301_000 && slow.points.size() == 151 && Math.abs(slow.far - 900) < 15 && slow.whole(), "it ends when the button was pressed, not when the question was answered: " + slow.far);

        // what the satellites say wrongly, or not at all
        Effort bad = begin(4);
        check(bad.add(bad.began, LAT, LON, 4) && !bad.add(bad.began - 1000, LAT, LON, 4) && !bad.add(bad.began, LAT, LON, 4), "no point from before");
        check(!bad.add(bad.began + 2000, north(6), LON, 31) && !bad.add(bad.began + 2000, north(6), LON, Float.NaN) && !bad.add(bad.began + 2000, north(6), LON, -1) && !bad.add(bad.began + 2000, 0, 0, 4), "nor one that says nothing");
        check(!bad.add(bad.began + 2000, north(400), LON, 4) && bad.add(bad.began + 4000, north(12), LON, 4), "nor a leap that nobody runs");
        check(bad.points.size() == 2 && bad.missing == 0, "a few bad ones do no harm");

        Effort hole = begin(5);
        for (int s = 0; s <= 600; s += 2) if (s <= 200 || s > 242) hole.add(hole.began + s * 1000L, north(s * 3), LON, 4);
        hole.finish(hole.began + 620_000);
        check(hole.missing == 44_000 + 20_000 && !hole.whole() && Math.abs(hole.far - 1668) < 15, "it says how much is missing, in the middle and at the end, and adds no straight line: " + hole.missing + " " + hole.far);
        Effort late = begin(6);
        late.add(late.began + 30_000, LAT, LON, 4);
        check(late.missing == 30_000, "and at the beginning");
        Effort none = begin(7);
        none.finish(none.began + 60_000);
        check(none.missing == 60_000 && none.far == 0 && !none.whole(), "or all of it");

        // the phone: killed, switched off, forgotten in the pocket
        Effort open = begin(8);
        check(open.alive(open.began + 1000, 7) && !open.alive(open.began + 1000, 8) && !open.alive(open.began - 1, 7) && !open.alive(open.began + Effort.LONGEST, 7), "it goes on only while the phone has not been off");
        check(!open.add(open.began + Effort.LONGEST + 1, LAT, LON, 4), "and not for ever");
        open.add(open.began, LAT, LON, 4);
        open.add(open.began + 2000, north(6), LON, 4);
        open.cut();
        check(open.over && open.cut && open.lasted == 2000 && !open.whole() && !open.alive(open.began + 3000, 7), "what was cut ends where we were last, and says so");

        disk();
    }

    /** Walking on while the question is open: what came after the button must not stay on the disk, in no file. */
    private static void tail(int kept, int walked, boolean save) throws Exception {
        File dir = Files.createTempDirectory("tail").toFile();
        Disk disk = new Disk(dir, Keys.random(32));
        Efforts all = new Efforts(disk);
        Effort e = begin(50);
        for (int n = 0; n < walked; n++) {
            e.add(e.began + n * 2000L, north(n * 6), LON, 4);
            if (n % 15 == 0) all.save(e);
        }
        all.save(e);
        int points = walked;
        if (save) {
            e.finish(e.began + (kept - 1) * 2000L + 500);
            points = kept;
        }
        all.save(e);
        long bytes = 0;
        for (int n = 0; n < 4; n++) {
            File f = disk.file(disk.hide("50." + n));
            check(f.exists() == (n * Effort.BLOCK < points), "a file for each block, and no more: " + n + " of " + kept + " " + walked);
            if (f.exists()) bytes += f.length() - 28; // what the seal adds
        }
        check(bytes == points * 14L, "and in them only what counts: " + bytes / 14 + " " + points);
        Effort back = new Efforts(disk).load(50);
        check(back != null && back.points.size() == points && back.far == e.far && back.missing == 0, "and it can be read");
        all.delete(50);
        check(dir.list().length == 1, "and deleted");
        for (File f : dir.listFiles()) f.delete();
        dir.delete();
    }

    /** What an earlier build wrote is still read, and what came of a race comes back. */
    private static void raced() throws Exception {
        Effort e = begin(60);
        e.add(e.began, LAT, LON, 4);
        e.add(e.began + 20_000, north(60), LON, 4);
        e.restart(e.began + 30_000);
        check(e.points.isEmpty() && e.far == 0 && e.missing == 0 && e.lasted == 0, "on the way to the start nothing counts");
        for (int s = 0; s <= 100; s += 2) e.add(e.began + s * 1000L, north(s * 3), LON, 4);
        e.finish(e.began + 100_000);
        Race r = new Race(new Course(e), 0);
        for (int[] p : e.points) r.feed(p);
        e.against = 50;
        e.from = 35;
        e.judge(r);
        check(e.verdict == Effort.CLOSE && e.whole(), "against oneself nobody wins");
        r.gap = 12.25;
        e.judge(r);
        byte[] head = e.head();
        Effort back = Effort.read(head).getFirst();
        check(back.verdict == Effort.WON && back.gap == 12_250 && back.against == 50 && back.from == 35 && back.unseen == 0, "won by twelve seconds");
        r.unseen = 60;
        e.judge(r);
        check(e.verdict == Effort.OPEN && e.unseen == 60, "but not if part of the way is unseen");
        r.unseen = 0;
        r.gap = -9;
        e.judge(r);
        check(e.verdict == Effort.LOST, "or lost");
        r.done = false;
        e.judge(r);
        check(e.verdict == Effort.LEFT, "or not finished");
        byte[] first = Arrays.copyOf(head, head.length - 25);
        first[0] = 1;
        Effort old = Effort.read(first).getFirst();
        check(old.id == 60 && old.far == back.far && old.verdict == Effort.NONE && Effort.read(Arrays.copyOf(head, 30)) == null && Effort.read(new byte[0]) == null, "one from before the races is read too");
    }

    /** Past the finish between two points: the times on the screen are those of the race. "From": metres beyond the start. */
    private static void times(int from) throws Exception {
        Effort then = begin(70);
        for (int s = 0; s <= 40; s += 2) then.add(then.began + s * 1000L, north(s * 5), LON, 4);
        then.finish(then.began + 40_000);
        Effort e = begin(71);
        for (int s = 0; s <= 38; s += 2) e.add(e.began + s * 1000L, north(from + s * (195 - from) / 38.), LON, 4);
        e.add(e.began + 40_000, north(215), LON, 4);
        Race r = new Race(new Course(then), from);
        for (int[] p : e.points) r.feed(p);
        e.finish(e.began + 40_000);
        e.judge(r);
        Effort back = Effort.read(e.head()).getFirst();
        check(r.done && Math.abs(back.arrived - 38_500) < 100 && back.then() == 40 - from / 5 && back.now() == back.then() - Math.round(back.gap / 1000f) && back.lasted == 40_000, "both times of the race: " + back.now() + " and then " + back.then());
    }

    private static void disk() throws Exception {
        raced();
        for (int gap : new int[]{-12_500, 12_500, -12_499, 9_500}) {
            Effort half = begin(80);
            half.verdict = gap < 0 ? Effort.LOST : Effort.WON;
            half.gap = gap;
            half.arrived = 100_000;
            check(Math.abs(half.then() - half.now()) == Math.round(Math.abs(gap) / 1000.), "the times differ by what we say, also by a half: " + half.now() + " " + half.then());
        }
        times(0);
        times(10);
        for (int kept : new int[]{1, 449, 450, 451, 899, 900, 901}) for (int more : new int[]{1, 2, 30, 460}) {
            tail(kept, kept + more, true);
            tail(kept, kept + more, false);
        }
        File dir = Files.createTempDirectory("efforts").toFile();
        byte[] key = Keys.random(32);
        Efforts all = new Efforts(new Disk(dir, key));
        check(all.all().isEmpty() && all.open() == null && all.load(3) == null, "nothing yet");
        Effort e = begin(1_700_000_000_000L);
        e.full = 80;
        all.save(e);
        for (int s = 0; s < 2200; s += 2) {
            e.add(e.began + s * 1000L, north(s * 3), LON, 4.5f);
            if (s % 30 == 0) all.save(e);
        }
        // Android closes Lumbre here: what came after the last time it was written is lost
        Efforts again = new Efforts(new Disk(dir, key));
        Effort r = again.open();
        check(r != null && r.id == e.id && r.began == e.began && r.boot == 7 && r.full == 80 && r.points.size() == 1096, "what was written is there after a restart: " + (r == null ? 0 : r.points.size()));
        check(r.alive(e.began + 2_250_000, 7), "and it can go on");
        for (int s = 2250; s <= 2400; s += 2) r.add(r.began + s * 1000L, north(s * 3), LON, 4.5f);
        r.left = 78;
        r.finish(r.began + 2_400_000);
        again.save(r);
        check(r.missing == 60_000 && Math.abs(r.far - 7020) < 40 && !r.whole(), "with the hole marked, and the distance of what we know: " + r.missing + " " + r.far);

        Efforts third = new Efforts(new Disk(dir, key));
        Effort back = third.load(e.id);
        check(third.open() == null && back != null && back.over && back.points.size() == r.points.size() && back.far == r.far && back.missing == r.missing && back.lasted == 2_400_000 && back.left == 78, "all of it comes back");
        boolean same = true;
        for (int n = 0; n < back.points.size(); n++) same &= Arrays.equals(back.points.get(n), r.points.get(n));
        check(same, "point by point");
        Effort other = begin(1_700_000_100_000L);
        other.add(other.began, LAT, LON, 4);
        other.finish(other.began + 1000);
        third.save(other);
        check(third.all().size() == 2 && third.all().get(0).id == other.id, "the latest first");

        String names = String.join(" ", dir.list());
        check(!names.contains("170000") && new Efforts(new Disk(dir, Keys.random(32))).all().isEmpty(), "without the key nobody sees when we went out, nor where");
        third.delete(e.id);
        check(third.all().size() == 1 && third.load(e.id) == null && dir.list().length == 3, "deleted, nothing of it stays: " + Arrays.toString(dir.list()));
        third.delete(other.id);
        check(dir.list().length == 1 && new Efforts(new Disk(dir, key)).all().isEmpty(), "only an empty list");
        for (File f : dir.listFiles()) f.delete();
        dir.delete();
    }
}
