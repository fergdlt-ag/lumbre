package app.lumbre;

import java.util.Random;
import java.util.function.IntToDoubleFunction;

import static app.lumbre.CoreTest.check;

/** My shadow: the race against an earlier effort. */
final class RaceTest {
    private static final int LAT = 42_600_000, LON = 700_000;
    private static final double EAST = Math.cos(Math.toRadians(42.6)) * .111195;

    private static final long SEED = Long.getLong("race", System.nanoTime());
    private static final Random luck = new Random(SEED);

    /** A way: corners in metres to the east and to the north, and a place so many metres along it. */
    private static double[] on(double[][] way, double far) {
        for (int n = 1; n < way.length; n++) {
            double d = Math.hypot(way[n][0] - way[n - 1][0], way[n][1] - way[n - 1][1]);
            if (far <= d || n == way.length - 1) {
                double part = far / d;
                return new double[]{way[n - 1][0] + (way[n][0] - way[n - 1][0]) * part, way[n - 1][1] + (way[n][1] - way[n - 1][1]) * part};
            }
            far -= d;
        }
        return way[0];
    }

    private static double length(double[][] way) {
        double d = 0;
        for (int n = 1; n < way.length; n++) d += Math.hypot(way[n][0] - way[n - 1][0], way[n][1] - way[n - 1][1]);
        return d;
    }

    private static int[] point(double seconds, double east, double north) {
        return new int[]{(int) Math.round(seconds * 1000), LAT + (int) Math.round(north / .111195), LON + (int) Math.round(east / EAST), 40};
    }

    private static double noise(double most) {
        return (luck.nextDouble() * 2 - 1) * most;
    }

    /** An effort along a way, so many metres after each second, with the place wrong by up to so much. */
    private static Effort run(double[][] way, int seconds, double wrong, IntToDoubleFunction far) {
        Effort e = new Effort(1);
        for (int s = 0; s <= seconds; s += 2) {
            double[] p = on(way, far.applyAsDouble(s));
            int[] q = point(s, p[0] + noise(wrong), p[1] + noise(wrong));
            e.add(s * 1000L, q[1], q[2], 4);
        }
        e.finish(seconds * 1000L);
        return e;
    }

    private static Race race(Effort then, Effort now) {
        Race r = new Race(new Course(then), 0);
        for (int[] p : now.points) r.feed(p);
        return r;
    }

    private static boolean near(double a, double b, double most) {
        return Math.abs(a - b) <= most;
    }

    static void run() {
        System.out.println("  the luck of the race: -Drace=" + SEED);
        double[][] road = {{0, 0}, {0, 1500}, {900, 2100}, {900, 3200}};
        double all = length(road);

        // The bridge: 10:12 then, 10:00 now
        double bridge = 1800;
        Effort then = run(road, (int) Math.ceil(all / (bridge / 612)) + 6, 0, s -> Math.min(all, s * bridge / 612));
        Course c = new Course(then);
        check(c.real() && near(c.length(), all, 20) && near(c.time(bridge), 612, 2) && near(c.reached(612), bridge, 6), "when we were where: " + c.time(bridge));
        Race r = new Race(c, 0);
        Effort now = run(road, 600, 0, s -> s * bridge / 600);
        for (int[] p : now.points) r.feed(p);
        check(r.how(600) == Race.How.FAIR && Math.round(r.ahead(600)) == 12 && near(r.along, bridge, 8), "ten minutes at the bridge, twelve seconds ahead: " + r.ahead(600));
        check(near(r.shadow(600), bridge * 600 / 612, 8) && near(r.left(), all - bridge, 20), "and where the one of then was");

        for (double wrong : new double[]{0, 3}) {
            Effort old = run(road, 1200, wrong, s -> Math.min(all, s * 3.2));
            Race same = race(old, run(road, 1200, wrong, s -> Math.min(all, s * 3.2)));
            check(same.done && (wrong > 0 ? near(same.gap, 0, 14) : same.close()) && same.proven(), "the same again is too close to call: " + same.gap + " " + same.unseen);
            Race quick = race(old, run(road, 1100, wrong, s -> Math.min(all, s * 3.6)));
            check(quick.done && !quick.close() && quick.proven() && near(quick.gap, all / 3.2 - all / 3.6, 9), "faster: " + quick.gap);
            Race slow = race(old, run(road, 3200, wrong, s -> Math.min(all, s * 1.3)));
            check(slow.done && slow.proven() && near(slow.gap, all / 3.2 - all / 1.3, 12), "on foot: " + slow.gap);
        }

        // Standing still: before setting off it does not count, on the way it does, then and now
        Effort waits = run(road, 1400, 2, s -> Math.min(all, Math.max(0, s - 20) * 3.2));
        check(near(new Course(waits).lasted(), all / 3.2, 9), "putting the phone in the pocket is not part of the race: " + new Course(waits).lasted());
        Effort light = run(road, 1400, 1, s -> Math.min(all, Math.min(s, 300) * 3.2 + Math.max(0, s - 390) * 3.2));
        Course red = new Course(light);
        check(near(red.lasted(), all / 3.2 + 90, 9) && near(red.time(940), 940 / 3.2, 4) && near(red.time(985), 985 / 3.2 + 90, 6), "a red light does: " + red.lasted());
        Race stood = race(run(road, 1200, 0, s -> Math.min(all, s * 3.2)), light);
        check(stood.done && stood.proven() && near(stood.gap, -90, 6), "also now: " + stood.gap);

        // There and back by the same path, a figure of eight, hairpins
        double[][] back = {{0, 0}, {0, 1000}, {0, 0}};
        double[][] eight = {{0, 0}, {300, 300}, {600, 0}, {300, -300}, {0, 0}, {-300, 300}, {-600, 0}, {-300, -300}, {0, 0}};
        double[][] pins = {{0, 0}, {400, 0}, {400, 18}, {0, 18}, {0, 36}, {400, 36}, {400, 54}, {0, 54}};
        for (double[][] way : new double[][][]{back, eight, pins}) {
            double whole = length(way);
            Effort old = run(way, (int) (whole / 2.5) + 20, 2, s -> Math.min(whole, s * 2.5));
            Race again = new Race(new Course(old), 0);
            double worst = 0;
            Effort next = run(way, (int) (whole / 3) + 20, 2, s -> Math.min(whole, s * 3));
            for (int[] p : next.points) {
                again.feed(p);
                if (!again.done) worst = Math.max(worst, Math.abs(again.along - p[0] / 1000. * 3));
            }
            check(worst < 60 && again.done && again.proven(), "it never jumps to another part of the way: " + worst + " " + again.unseen + " " + again.done);
            check(near(again.gap, whole / 2.5 - whole / 3, 15), "and the time is right: " + again.gap);
        }

        // Turning round too early, or cutting across the loop and waiting for the right moment
        Effort there = run(back, 820, 1, s -> Math.min(2000, s * 2.5));
        double[][] early = {{0, 0}, {0, 700}, {0, 0}};
        Race cheat = race(there, run(early, 600, 1, s -> Math.min(1400, s * 2.5)));
        check(!cheat.proven() || !cheat.done, "turning round early is no victory: " + cheat.unseen);
        double[][] loop = {{0, 0}, {600, 0}, {600, 600}, {0, 600}, {0, 0}};
        Effort round = run(loop, 980, 1, s -> Math.min(2400, s * 2.5));
        double[][] cut = {{0, 0}, {300, 0}, {300, 300}, {300, 600}, {0, 600}, {0, 0}};
        Race wait = race(round, run(cut, 980, 1, s -> s < 240 ? s * 2.5 : s < 480 ? 600 : Math.min(1800, 600 + (s - 480) * 2.5)));
        check(wait.done && !wait.proven(), "nor cutting across, also if one waits for the one of then: " + wait.unseen);
        Race first = race(round, run(loop, 100, 1, s -> s * 2.5));
        check(!first.done && first.along < 300, "the finish beside the start is not reached by setting off");

        // Losing the way, or the satellites
        double[][] lost = {{0, 0}, {0, 900}, {400, 900}, {0, 900}, {0, 1500}, {900, 2100}, {900, 3200}};
        Race away = new Race(new Course(run(road, 1200, 0, s -> Math.min(all, s * 3.2))), 0);
        for (int[] p : run(lost, 400, 0, s -> s * 3.2).points) away.feed(p);
        check(away.how(400) == Race.How.OFF && away.ahead(400) == null, "off the way it says nothing");
        for (int[] p : run(lost, 1500, 0, s -> s * 3.2).points) if (p[0] > 400_000) away.feed(p);
        check(away.done && away.proven() && near(away.gap, -250, 15), "back where one left it, the detour only costs time: " + away.gap);
        Race dark = new Race(new Course(run(road, 1200, 0, s -> Math.min(all, s * 3.2))), 0);
        Effort hole = run(road, 1200, 0, s -> Math.min(all, s * 3.2));
        for (int[] p : hole.points) if (p[0] <= 300_000) dark.feed(p);
        check(dark.how(305) == Race.How.FAIR && dark.how(330) == Race.How.BLIND && dark.ahead(330) == null, "without satellites neither");
        for (int[] p : hole.points) if (p[0] > 360_000) dark.feed(p);
        check(dark.done && dark.close() && dark.proven(), "but on a straight road nothing can have been gained: " + dark.unseen);
        Race corner = new Race(new Course(round), 0);
        for (int[] p : round.points) if (p[0] <= 160_000 || p[0] >= 320_000) corner.feed(p);
        check(corner.done && corner.close() && near(corner.unseen, 400, 30), "round a corner it can: " + corner.unseen);
        Race wide = new Race(new Course(run(pins, 620, 1, s -> Math.min(1254, s * 2.5))), 0);
        for (int s = 0; s <= 130; s += 2) {
            wide.feed(point(s, s * 3, s >= 50 && s <= 84 ? 24 : 0));
            check(wide.along < s * 3 + 20, "on the other side of the street one is not in the next one: " + wide.along);
        }
        check(wide.proven() && wide.how(130) == Race.How.FAIR && near(wide.along, 390, 8), "and it costs nothing");
        Race short_ = new Race(new Course(there), 0);
        double[][] soon = {{0, 0}, {0, 988}, {0, 0}};
        for (int[] p : run(soon, 720, 2, s -> Math.min(1976, s * 3)).points) short_.feed(p);
        check(short_.done && short_.proven(), "turning round a few steps early is the same way, and not the same one backwards: " + short_.along);

        // The ends: pressing the button at once, or standing there first
        double[][] track = {{0, 0}, {0, 200}};
        for (int rest : new int[]{0, 2, 4, 8, 30}) for (double wrong : new double[]{0, 2}) {
            Effort e = run(track, 40 + rest, 0, s -> Math.min(200, s * 5));
            for (int[] p : e.points) if (p[0] > 40_000) p[1] += (int) (noise(wrong) / .111195);
            Course k = new Course(e);
            check(near(k.length(), 200, 4) && near(k.lasted(), 40, 1.1), "the way ends where we arrived: " + rest + " " + k.length() + " m " + k.lasted() + " s");
            Race m = race(e, run(track, 44, 0, s -> Math.min(200, s * 5)));
            check(m.done && near(m.gap, 0, 1.1) && m.along > 196, "and so does the race: " + m.gap + " " + m.along);
        }
        double[][] longer = {{0, 0}, {0, 260}};
        Race past = race(run(track, 40, 0, s -> Math.min(200, s * 5)), run(longer, 50, 0, s -> s * 4.6));
        check(past.done && near(past.gap, 40 - 200 / 4.6, .3), "who runs past the finish has passed it in between: " + past.gap);
        check(near(past.arrived, 200 / 4.6, .1), "and that is the time: " + past.arrived);
        Race blind = new Race(new Course(run(track, 100, 0, s -> s * 2)), 0);
        for (int s = 0; s <= 60; s += 2) blind.feed(point(s, 0, s * 190 / 60.));
        blind.feed(point(120, 0, 210)); // it stood ten metres before the finish until 110
        check(blind.done && blind.proven() && blind.close(), "nobody saw when the finish was crossed: no victory, " + blind.gap + " " + blind.unsure);
        Race soon_ = new Race(new Course(run(track, 100, 0, s -> s * 2)), 0);
        for (int s = 0; s <= 40; s += 2) soon_.feed(point(s, 0, s * 190 / 40.));
        soon_.feed(point(56, 0, 210));
        check(soon_.done && !soon_.close() && soon_.gap > 40, "but it is one if that makes no difference: " + soon_.gap + " " + soon_.unsure);
        Race stop = new Race(new Course(run(road, 1200, 0, s -> Math.min(all, s * 3))), 0);
        for (int s = 0; s <= 200; s += 2) stop.feed(point(s, 0, s * 3.15));
        check(stop.ahead(200) > 5, "ahead");
        for (int s = 262; s <= 264; s += 2) {
            stop.feed(point(s, 0, 630));
            check(stop.how(s) == Race.How.FAIR && stop.ahead(s) < -40, "and after a minute in the dark at once behind, not still ahead: " + stop.ahead(s));
        }
        Effort sparse = new Effort(1);
        int[] first_ = point(0, 0, 0);
        sparse.add(0, first_[1], first_[2], 5);
        for (int n = 0; n < 15; n++) {
            int[] p = point(4 + 2 * n, 0, 65 + 10 * n);
            sparse.add(p[0], p[1], p[2], 5);
        }
        sparse.finish(32_000);
        Course thin = new Course(sparse);
        check(sparse.points.size() == 16 && thin.lasted() > 30 && thin.lasted() < 33 && thin.time(100) > 0 && thin.time(100) < 32 && near(thin.reached(thin.time(100)), 100, 1), "a few places at the start are enough: " + thin.lasted());
        Race again = race(sparse, sparse);
        check(again.done && near(again.gap, 0, 2), "and to race: " + again.gap);

        // The door: the satellites say all the time that we are some metres before the recorded end
        double[][] home = {{0, 0}, {0, 600}};
        Course door = new Course(run(home, 220, 0, s -> Math.min(600, s * 3)));
        for (int miss : new int[]{5, 9, 16}) {
            Race stands = new Race(door, 0), button = new Race(door, 0);
            int there_ = (600 - miss) / 4;
            for (int s = 0; s <= there_ + 30; s += 2) {
                int[] p = point(s, 2, Math.min(600 - miss, s * 4));
                stands.feed(p);
                if (s <= there_ + 2) button.feed(p);
            }
            check(stands.done && stands.proven() && near(stands.arrived, there_, 3) && near(stands.gap, (600 - miss) / 3. - there_, 3), miss + " metres before it, who stands has arrived, and waiting for that costs nothing: " + stands.arrived + " " + stands.gap);
            check(!button.done, "it does not know yet");
            button.rest(there_ + 3);
            check(button.done && near(button.gap, stands.gap, 1.1), "but the button does");
        }
        Race short2 = new Race(door, 0), unseen = new Race(door, 0), blind2 = new Race(door, 0);
        for (int s = 0; s <= 200; s += 2) short2.feed(point(s, 0, Math.min(565, s * 4)));
        short2.rest(200);
        check(!short2.done, "35 metres before it one has not arrived");
        for (int s = 0; s <= 146; s += 2) unseen.feed(point(s, 0, Math.min(590, s * 4)));
        unseen.rest(170);
        check(!unseen.done, "nor if nobody has seen us for a while");
        for (int s = 0; s <= 152; s += 2) blind2.feed(point(s, 0, Math.min(590, s * 4)));
        for (int s = 230; s <= 232; s += 2) blind2.feed(point(s, 0, 590));
        check(!blind2.done, "the dark is not standing still");
        for (int s = 234; s <= 244; s += 2) blind2.feed(point(s, 0, 590));
        check(blind2.done && blind2.close(), "and when we came nobody knows: " + blind2.gap + " " + blind2.unsure);
        Race edge = new Race(door, 0), tap = new Race(door, 0), walks = new Race(door, 0);
        for (int s = 0; s <= 220; s += 2) {
            int[] p = point(s, 0, s <= 192 ? s * 3 : s == 194 ? 579.5 : 581.5);
            edge.feed(p);
            if (s <= 198) tap.feed(p);
        }
        tap.rest(199);
        check(edge.done && near(edge.arrived, 196, .1) && tap.done && near(tap.arrived, 196, .1), "the last two metres into it count too: " + edge.arrived);
        for (int s = 0; s <= 240; s += 2) walks.feed(point(s, Math.min(18, Math.max(0, s - 196) * 1.5), Math.min(590, s * 3)));
        check(walks.done && near(walks.arrived, 196, 2.1), "a few steps aside and then standing: one arrived before those: " + walks.arrived);
        Race about = new Race(door, 0);
        for (int s = 0; s <= 208; s += 2) about.feed(point(s, Math.max(0, s - 196) * 1.5, Math.min(590, s * 3)));
        check(!about.done, "who walks past it, to the side, has not arrived");
        Effort late = new Effort(1);
        late.judge(about);
        check(late.verdict == Effort.LEFT, "and if it stops by itself then, it was not the finish");
        about.rest(209);
        late.judge(about);
        check(late.verdict != Effort.LEFT && near(about.arrived, 197, 1.1), "but if one says so, it was");
        for (boolean asked : new boolean[]{true, false}) {
            Effort going = run(home, 198, 0, s -> s * 588 / 198.);
            going.judge(door, asked);
            check((going.verdict == Effort.LEFT) != asked, "twelve metres before it: the button says that this is the end, and twelve hours do not: " + going.verdict);
        }
        double eighty = length(eight);
        Race pause = new Race(new Course(run(eight, (int) (eighty / 2.5) + 20, 1, s -> Math.min(eighty, s * 2.5))), 0);
        double middle = eighty / 2;
        for (int[] p : run(eight, 800, 1, s -> Math.min(middle, s * 3)).points) pause.feed(p);
        pause.rest(800);
        check(!pause.done && near(pause.along, middle, 12), "standing at the same door half way is not the finish: " + pause.along);

        // The start
        check(c.line(point(0, 0, -25)) == Course.Line.BEFORE && c.line(point(0, 3, 4)) == Course.Line.HERE && c.line(point(0, 0, 25)) == Course.Line.PAST
                && c.line(point(0, 0, -60)) == Course.Line.FAR && c.line(point(0, 25, -5)) == Course.Line.FAR, "before the line, on it, beyond it, or somewhere else");
        check(near(c.crossed(point(0, 0, -6), point(0, 0, 2), 2000), 1500, 30) && c.crossed(point(0, 0, -6), point(0, 0, -1), 2000) == null && c.crossed(point(0, 0, 1), point(0, 0, 5), 2000) == null, "the clock begins when it is crossed");
        check(near(c.crossed(point(0, 0, -2), point(0, 3, 38), 2000), 100, 15) && c.crossed(point(0, 40, -2), point(0, 40, 8), 2000) == null && c.crossed(point(0, 0, -20), point(0, 0, 20), 15_000) == null
                && c.crossed(point(0, 0, -6), point(0, 0, 2), 0) == null && c.crossed(point(0, 0, -6), point(0, 0, 2), -1000) == null, "also fast, but not beside it, nor unseen");
        Course.Line none = c.line(point(0, 300, 300));
        check(none == Course.Line.FAR, "far away there is no start");
        Race given = new Race(c, 8);
        for (int s = 0; s <= 200; s += 2) given.feed(point(s, 0, 8 + s * bridge / 612));
        check(near(given.ahead(200), 0, 1), "a start eight metres beyond the line is no present: " + given.ahead(200));
    }
}
