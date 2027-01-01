package app.lumbre;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;

import static app.lumbre.CoreTest.check;
import static app.lumbre.TribeTest.Phone;
import static app.lumbre.TribeTest.find;
import static app.lumbre.TribeTest.pass;
import static app.lumbre.TribeTest.speak;
import static app.lumbre.TribeTest.to;
import static app.lumbre.TribeTest.whole;

/** Messages that wait in a place. */
final class PinsTest {
    private static final int[] MILL = {40_850_000, -3_950_000};

    /** So many metres to the north of the mill. */
    private static int[] north(int metres) {
        return new int[]{MILL[0] + (int) Math.round(metres / .111195), MILL[1]};
    }

    private static void rules() {
        Pin p = new Pin(1, MILL[0], MILL[1], 50);
        check(Pin.there(p, north(45), 10) && !Pin.there(p, north(60), 10), "it is said as near as its author chose");
        check(!Pin.there(p, MILL, 80) && Pin.there(p, MILL, 50), "a position that may be wrong by more says nothing");
        check(Pin.there(new Pin(1, MILL[0], MILL[1], 20), north(5), 25) && !Pin.there(new Pin(1, MILL[0], MILL[1], 0), MILL, 5), "nor one that no longer waits");
        check(Pin.pace(new ArrayList<>(), MILL) == Pin.SELDOM && Pin.pace(Collections.singletonList(p), north(5000)) == Pin.SELDOM, "far from everything the phone hardly looks");
        long mid = Pin.pace(Collections.singletonList(p), north(350));
        check(mid > 95_000 && mid < 105_000 && Pin.pace(Collections.singletonList(p), north(60)) == Pin.OFTEN && Pin.pace(Collections.singletonList(p), MILL) == Pin.OFTEN, "and the nearer, the more often");
        for (int metres : new int[]{4000, 900, 300, 120, 70}) check(Pin.pace(Collections.singletonList(p), north(metres)) <= Math.max(Pin.OFTEN, (metres - 50) * 1000L / 3 + 50), "so that somebody who runs does not miss it");
        long due = 0;
        ArrayList<Integer> points = new ArrayList<>();
        for (int s = 0; s <= 3600; s += s < 1200 ? 15 : s < 2400 ? 60 : 299) { // close to one, then less, then far away, where Android is a second early
            long next = Route.next(due, 1_000_000_000L + s * 1000L, s < 2400);
            if (next > 0) points.add(s);
            if (next > 0) due = next;
        }
        check(points.size() == 13, "a point every five minutes, whatever makes us look: " + points);
        for (int n = 1; n < points.size(); n++) check(points.get(n) - points.get(n - 1) >= 270, "and none in between, which would tell the others that something waits there: " + points);
        check(points.subList(0, 9).equals(java.util.Arrays.asList(0, 300, 600, 900, 1200, 1500, 1800, 2100, 2400)), "on the minute: " + points);
        for (int[] when : new int[][]{{0, 590, 605, 880, 890}, {0, 290, 310, 590, 600}, {0, 301, 316, 600, 601}, {0, 575, 599, 600, 615}}) for (int first = 0; first < 4; first++) {
            long last = -1, next = 0; // after a while without satellites, and with the pace changing in between
            for (int n = 0; n < when.length; n++) {
                long got = Route.next(next, 1_000_000_000L + when[n] * 1000L, (first + n) % 2 == 0 ^ first > 1);
                if (got == 0) continue;
                check(last < 0 || when[n] - last >= 270, "a late point does not bring the next one closer: " + last + " " + when[n]);
                last = when[n];
                next = got;
            }
        }
        check(Route.next(0, 1_000_000, false) == 1_000_000 + Route.PACE && Route.next(300_000, 1_000_000, true) == 1_000_000 + Route.PACE, "after a gap it begins again");
        for (int near : Pin.NEAR) check(Pin.read(ByteBuffer.wrap(new Pin(1, 1, 1, near).pack())) != null, "each distance arrives");
        check(Pin.read(ByteBuffer.wrap(new Pin(1, 1, 1, 5000).pack())) == null && Pin.read(ByteBuffer.wrap(new Pin(1, 91_000_000, 1, 50).pack())) == null
                && Pin.read(ByteBuffer.wrap(new Pin(1, 1, Integer.MIN_VALUE, 50).pack())) == null && Pin.read(ByteBuffer.allocate(9)) == null, "nonsense does not");
    }

    /** Envelopes live for a month. Whoever is away for longer has to hear all the same of what was moved or taken away. */
    private static void away(Phone ana, Phone ben, Phone eva) throws Exception {
        ana.h.write("la fuente está seca", to());
        ana.h.write("solo Ben: la llave", to(ben));
        pass(300_000);
        Item dry = words(ana, "la fuente está seca"), key = words(ana, "solo Ben: la llave");
        check(ana.h.pins.put(dry, MILL, 50) && ana.h.pins.put(key, MILL, 50), "two places");
        pass(600_000);
        check(ben.h.pins.of(find(ben, dry)) != null && ben.h.pins.of(find(ben, key)) != null && eva.h.pins.of(find(eva, dry)) != null, "both hear of them");
        ben.on = false;
        check(ana.h.pins.put(dry, MILL, 0) && ana.h.pins.put(key, north(500), 100), "one is taken away and the other moves");
        pass(300_000);
        TribeTest.now += 31 * Keys.DAY;
        ana.h.write("para tirar lo viejo", to(eva)); // a new envelope throws out the old ones
        pass(300_000);
        ana.restart();
        int before = ana.h.mail.pending(ben.h.peers.me);
        ben.on = true;
        pass(900_000);
        check(ben.h.pins.of(find(ben, dry)) == null, "after a month without coverage it no longer waits there");
        check(ben.h.pins.of(find(ben, key)) != null && ben.h.pins.of(find(ben, key)).near == 100, "and the other waits where it is now");
        check(eva.h.pins.list().stream().noneMatch(p -> p.id == key.id) && find(eva, key) == null, "nobody else has heard of it");
        pass(900_000);
        check(ana.h.mail.pending(ben.h.peers.me) == 0 && before < 20, "and it is not sent again and again");
        Pin mine = ana.h.pins.of(key);
        check(mine.told.size() == 1 && mine.told.get(ben.h.peers.me) == 0, "once he has it, she knows");
    }

    private static Item words(Phone p, String text) {
        return p.h.story.all().stream().filter(i -> i.text.equals(text)).findFirst().get();
    }

    static void run() throws Exception {
        rules();
        TribeTest.air.clear();
        TribeTest.plans.clear();
        Phone ana = new Phone("Ana", null, 0), ben = TribeTest.join(ana, "Ben", 1, 0), eva = TribeTest.join(ana, "Eva", 2, 0);
        pass(600_000);
        Item voice = speak(ana, to(), 40);
        pass(300_000);
        check(whole(ben, voice) && ben.h.pins.reached(MILL, 5).isEmpty(), "an ordinary voice waits nowhere");
        check(ana.h.pins.put(voice, MILL, 50) && !ana.h.pins.put(voice, MILL, 7) && !ben.h.pins.put(find(ben, voice), MILL, 50), "its author leaves it in a place");
        eva.on = false;
        pass(300_000);
        Item his = find(ben, voice);
        check(ben.h.pins.of(his) != null && ben.h.pins.of(his).near == 50 && ben.h.pins.list().size() == 1, "and the others know where");
        check(ben.h.pins.reached(north(400), 5).isEmpty(), "far away nothing is said");
        java.util.List<Item> here = ben.h.pins.reached(north(30), 5);
        check(here.size() == 1 && here.get(0) == his, "whoever gets there is told");
        check(ben.h.pins.reached(north(20), 5).isEmpty() && ben.h.pins.pace(north(20)) == Pin.SELDOM, "once, and then the phone rests");
        check(ana.h.pins.reached(MILL, 5).isEmpty(), "and not its author");
        ben.restart();
        check(ben.h.pins.reached(MILL, 5).isEmpty() && ben.h.pins.list().size() == 1, "nor again after a restart");
        TribeTest.now += Pin.AGAIN;
        check(ben.h.pins.reached(MILL, 5).size() == 1, "tomorrow it is said again");
        eva.on = true;
        pass(900_000);
        check(eva.h.pins.reached(MILL, 5).size() == 1, "whoever was away hears of it later");

        // Nobody else moves it: not with an envelope made by hand, nor its author's own word of yesterday.
        Pin lie = new Pin(voice.id, 1, 1, 300);
        lie.time = TribeTest.now;
        ben.h.post(eva.h.peers.me, Hearth.inside(30, lie.pack()), 0, false);
        Pin old = new Pin(voice.id, 2, 2, 300);
        old.time = 1;
        ana.h.post(eva.h.peers.me, Hearth.inside(30, old.pack()), 0, false);
        Pin late = new Pin(voice.id, 3, 3, 300);
        late.time = TribeTest.now + 86_400_000;
        ana.h.post(eva.h.peers.me, Hearth.inside(30, late.pack()), 0, false);
        pass(600_000);
        check(eva.h.pins.of(find(eva, voice)).lat == MILL[0], "only its author moves it");
        for (int n = 0; n < 2000; n++) synchronized (eva.h) {
            eva.h.pins.hear(30, eva.h.tribe.get(ben.h.me), ByteBuffer.wrap(Keys.random(TribeTest.luck.nextInt(60))));
        }
        check(eva.h.pins.list().size() == 1, "rubbish does no harm");

        // What was for one is for one.
        ana.h.write("solo para Ben", to(ben));
        pass(300_000);
        Item secret = ana.h.story.all().stream().filter(i -> i.text.equals("solo para Ben")).findFirst().get();
        check(ana.h.pins.put(secret, north(1000), 20), "words can wait too");
        pass(600_000);
        check(ben.h.pins.list().size() == 2 && eva.h.pins.list().size() == 1, "and only those whom it was for know of it");

        // A month later the voice is still there, because it waits somewhere. The one that waits nowhere is not.
        Item plain = speak(ana, to(), 40);
        pass(300_000);
        check(whole(ben, plain), "two voices");
        TribeTest.now += 31 * Keys.DAY;
        for (File f : ben.dir.listFiles()) if (f.getName().startsWith("voice-")) f.setLastModified(TribeTest.START);
        ben.h.daily();
        ben.restart();
        check(ben.h.sound(find(ben, voice), 0) != null && ben.h.sound(find(ben, plain), 0) == null, "a voice that waits somewhere does not grow old");

        // What is no longer on the phone cannot be left anywhere, nor is anybody told of it.
        check(ana.h.pins.can(plain), "she still has hers");
        for (File f : ana.dir.listFiles()) if (f.getName().startsWith("voice-")) f.setLastModified(TribeTest.START);
        check(ana.h.pins.put(plain, north(2000), 50), "and leaves it in a place");
        pass(600_000);
        check(ben.h.pins.of(find(ben, plain)) != null && !ben.h.pins.here(find(ben, plain)) && ben.h.pins.reached(north(2000), 5).isEmpty(), "whose recording is gone is not told of silence");
        check(ana.h.pins.put(plain, north(2000), 0), "she takes it back");
        ana.h.daily();
        check(find(ana, plain).whole && !ana.h.pins.can(plain) && !ana.h.pins.put(plain, MILL, 50), "a voice that is gone cannot be left anywhere");

        check(ana.h.pins.put(voice, MILL, 0) && ana.h.pins.of(voice) == null, "its author takes it away");
        pass(900_000);
        check(ben.h.pins.of(find(ben, voice)) == null && ben.h.pins.reached(MILL, 5).isEmpty(), "and it waits for nobody any more");
        away(ana, ben, eva);
        ana.h.delete(words(ana, "solo para Ben")); // she has started again meanwhile
        pass(900_000);
        check(ben.h.pins.list().stream().noneMatch(p -> p.id == secret.id) && ben.h.pins.list().size() == 1, "a deleted message leaves nothing in its place");
        TribeTest.air.clear();
    }
}
