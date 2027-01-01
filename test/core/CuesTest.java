package app.lumbre;

import java.util.ArrayList;
import java.util.List;

import static app.lumbre.CoreTest.check;

/** My shadow: what is said into the ear, and when. */
final class CuesTest {
    private static String said(Cues c, double t, Double ahead, double along) {
        Cues.Cue q = c.next(t, ahead == null ? Race.How.OFF : Race.How.FAIR, ahead, along);
        return q == null ? "" : q.what + (q.what == Cues.What.AWAY ? "" : " " + Math.round(q.ahead));
    }

    /** A point every two seconds, at so many metres a second, with these gaps one after another. */
    private static List<String> all(Cues c, double speed, double... gaps) {
        List<String> out = new ArrayList<>();
        for (int n = 0; n < gaps.length; n++) {
            String s = said(c, 2 + n * 2, Double.isNaN(gaps[n]) ? null : gaps[n], (2 + n * 2) * speed);
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    static void run() {
        check(new Cues(10_000, 3000).every == 1000 && new Cues(4000, 1300).every == 500 && new Cues(6000, 5400).every == 0 && new Cues(4000, 3000).every == 0, "by the way for who runs, by the clock for who walks");

        Cues run = new Cues(10_000, 3000);
        List<String> out = new ArrayList<>();
        for (int s = 2; s <= 3000; s += 2) {
            String q = said(run, s, 12., s * 3.3);
            if (!q.isEmpty()) out.add(s + " " + q);
        }
        check(out.size() == 9 && out.get(0).equals("304 GAP 12"), "once each kilometre, and not just before the finish: " + out);
        Cues walk = new Cues(6000, 5400);
        out.clear();
        for (int s = 2; s <= 2000; s += 2) {
            String q = said(walk, s, -20., s < 700 ? s * 1.1 : s < 1300 ? 770 : 770 + (s - 1300) * 1.1);
            if (!q.isEmpty()) out.add(s + " " + q);
        }
        check(out.toString().equals("[300 GAP -20, 600 GAP -20, 900 GAP -20, 1320 GAP -20, 1500 GAP -20, 1800 GAP -20]"), "every five minutes, and not again and again while one rests: " + out);

        check(all(new Cues(10_000, 3000), 3, 8, 8, 2, -2, 7, 7).isEmpty(), "trembling around level says nothing");
        check(all(new Cues(10_000, 3000), 3, 8, 8, -6, -8, -9, -10).toString().equals("[CHANGE -8]"), "two sure points on the other side: once");
        check(all(new Cues(10_000, 3000), 3, 8, -6, 8, -6, 8).isEmpty(), "one is not enough");
        check(all(new Cues(10_000, 3000), 3, 8, -6, -6, 8, 8, 8, -6, -6).toString().equals("[CHANGE -6]"), "nor again within two minutes");
        Cues slow = new Cues(10_000, 3000);
        out.clear();
        for (int s = 2; s <= 300; s += 2) {
            String q = said(slow, s, s < 10 ? 8. : s < 20 ? -8. : 9., s * 3);
            if (!q.isEmpty()) out.add(s + " " + q);
        }
        check(out.toString().equals("[12 CHANGE -8, 132 CHANGE 9]"), "but afterwards, if it is still so: " + out);

        check(all(new Cues(10_000, 3000), 3, 8, 8, Double.NaN, Double.NaN, Double.NaN, -9, -9, -9).toString().equals("[AWAY, GAP -9]"), "off the way once, and then how it stands, and no change of which nobody knows when");
        Cues dark = new Cues(10_000, 3000);
        check(said(dark, 2, 8., 6).isEmpty() && said(dark, 340, 8., 1010).equals("GAP 8") && said(dark, 342, 8., 1016).isEmpty(), "after the dark the same, and the kilometre in it is not said again");
        Cues end = new Cues(10_000, 3000);
        said(end, 2, 8., 6);
        check(end.next(4, Race.How.DONE, 14., 10_000).what == Cues.What.DONE, "the finish comes before everything");

        mouth();
    }

    /** Headphones, a walkie and an engine that speaks, all made of nothing. */
    private static final class Fake implements Mouth.Sound {
        String ears = "buds";
        boolean busy;
        final List<String> heard = new ArrayList<>();

        @Override public String ears() { return ears; }
        @Override public boolean busy() { return busy; }
        @Override public void play(String text) { heard.add(text); }
        @Override public void hush() { heard.add("-"); }
    }

    private static void mouth() {
        String buds = Mouth.key(8, "Buds", "XX:XX:XX:XX:12:34", 7, 3);
        check(buds.equals(Mouth.key(8, "Buds", "XX:XX:XX:XX:12:34", 9, 4)) && Mouth.key(8, "Buds", "A1:B2:C3:D4:12:34", 7, 3).equals(Mouth.key(8, "Buds", "A1:B2:C3:D4:12:34", 9, 4)), "the same buds tomorrow, also if Android shows only the end of their address");
        check(!buds.equals(Mouth.key(8, "Buds", "XX:XX:XX:XX:56:78", 7, 3)), "others with the same name");
        for (String none : new String[]{"", "XX:XX:XX:XX:XX:XX", "00:00:00:00:00:00", "02:00:00:00:00:00", "XX:XX:XX:XX:XX:34", "bus", "12:34"}) {
            String once = Mouth.key(8, "Buds", none, 7, 3);
            check(once.equals(Mouth.key(8, "Buds", none, 7, 3)) && !once.equals(Mouth.key(8, "Buds", none, 8, 3)) && !once.equals(Mouth.key(8, "Buds", none, 7, 4)), "without an address only as long as it is connected");
        }
        check(!Mouth.key(4, "S10e", "1234", 7, 3).equals(Mouth.key(4, "S10e", "1234", 8, 3)), "nor a cable that was pulled out: now it may be a car");
        check("a".equals(Mouth.yes("a", "a")) && Mouth.yes("a", "b") == null && Mouth.yes(null, "b") == null && Mouth.yes("a", null) == null, "the yes is to what was on the screen");

        Fake f = new Fake();
        Mouth m = new Mouth(f, "buds");
        check(!new Mouth(f, null).say("x") && !new Mouth(f, "buds of somebody else").say("x") && f.heard.isEmpty(), "it speaks only where somebody has agreed to it");
        check(m.say("a") && m.watch() && f.heard.toString().equals("[a]"), "it speaks");
        f.busy = true;
        check(!m.watch() && f.heard.toString().equals("[a, -]") && !m.watch() && f.heard.size() == 2, "and stops in the middle when somebody speaks on the walkie");
        check(!m.say("b") && f.heard.size() == 2, "nor begins while they do");
        f.busy = false;
        check(!m.watch() && f.heard.size() == 2, "what was not said is not said later");
        check(m.say("c"), "only the next one");
        f.ears = null;
        check(!m.watch() && f.heard.toString().equals("[a, -, c, -]") && !m.say("d"), "without headphones it is silent at once");
        f.ears = "car";
        check(!m.say("d"), "another output is not where we were asked to speak");
        f.ears = "buds";
        m.say("e");
        f.ears = "car";
        check(!m.watch() && f.heard.toString().equals("[a, -, c, -, e, -]"), "nor does it go on there");
        f.ears = "buds";
        m.say("e");
        m.said();
        f.busy = true;
        check(!m.watch() && f.heard.toString().equals("[a, -, c, -, e, -, e]"), "what has been said to the end is not cut off");
    }
}
