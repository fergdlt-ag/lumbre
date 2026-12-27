package app.lumbre;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

import static app.lumbre.CoreTest.check;
import static app.lumbre.TribeTest.Phone;
import static app.lumbre.TribeTest.pass;

/** What the things at home say. */
final class ThingsTest {
    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    private static byte[] shown(long serial, int flags) {
        return ByteBuffer.allocate(6).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt((int) serial).putShort((short) flags).array();
    }

    private static void air() {
        long plus = 2930_123456L, radon = 2950_000001L, mini = 2920_000001L;
        check(Airwave.serial(shown(plus, 0)) == plus && Airwave.serial(shown(2900_000001L, 0)) == 0 && Airwave.serial(new byte[3]) == 0 && Airwave.serial(null) == 0, "only those that we can read");
        check(Airwave.busy(shown(plus, 1 << 12)) && !Airwave.busy(shown(plus, 0)) && !Airwave.busy(shown(plus, 0x5AA5)) && !Airwave.busy(shown(mini, 1 << 12)), "one that speaks only with its hub");
        Map<Integer, Integer> v = Airwave.read(plus, hex("01380d800b002200bd094cc31d036c0000007d05")); // the example of the maker
        check(v.get(Thing.HUMIDITY) == 28_00 && v.get(Thing.RADON) == 11_00 && v.get(Thing.RADON_LONG) == 34_00 && v.get(Thing.TEMPERATURE) == 24_93
                && v.get(Thing.CO2) == 797_00 && v.get(Thing.VOC) == 108_00 && v.get(Thing.PRESSURE) == 999_92, "a Wave Plus");
        check(Airwave.read(plus, hex("01380d800b0022000cfe4cc31d036c0000007d05")).get(Thing.TEMPERATURE) == -5_00, "in the cold");
        check(Airwave.read(radon, hex("01380d800b002200bd094cc31d036c0000007d05")).size() == 4, "a Wave Radon says less");
        v = Airwave.read(mini, hex("1800327431c168102e000000ff940700ffffffff"));
        check(v.get(Thing.TEMPERATURE) == 24_31 && v.get(Thing.PRESSURE) == 989_14 && v.get(Thing.HUMIDITY) == 42_00 && v.get(Thing.VOC) == 46_00 && v.size() == 4, "a Wave Mini");
        check(Airwave.read(plus, hex("01ffffffffffffffffffffffffffffffffffffff")).isEmpty() && Airwave.read(plus, new byte[19]).isEmpty() && Airwave.read(plus, null).isEmpty(), "with new batteries it knows nothing yet");
        for (int n = 0; n < 2000; n++) Airwave.read(new long[]{plus, radon, mini}[n % 3], Keys.random(20));
    }

    static void run() throws Exception {
        air();
        TribeTest.air.clear();
        TribeTest.plans.clear();
        Phone ana = new Phone("Ana", null, 0), ben = TribeTest.join(ana, "Ben", 1, 0), eva = TribeTest.join(ana, "Eva", 2, 0);
        pass(600_000);
        Map<Integer, Integer> good = new TreeMap<>();
        good.put(Thing.RADON, 80_00);
        good.put(Thing.TEMPERATURE, -3_50);
        ana.h.things.say(7, "Dormitorio", good);
        pass(600_000);
        check(ben.h.things.list().size() == 1 && ben.h.things.list().get(0).says.equals(good) && ben.h.things.list().get(0).name.equals("Dormitorio") && ben.h.things.list().get(0).host == ana.h.me, "everybody sees how it is");
        check(!ben.news.contains("alarm Dormitorio"), "and all is well");
        Map<Integer, Integer> bad = Collections.singletonMap(Thing.RADON, 420_00);
        for (int n = 0; n < 3; n++) {
            ana.h.things.say(7, "Dormitorio", bad);
            pass(600_000);
        }
        check(Collections.frequency(ben.news, "alarm Dormitorio") == 1 && Collections.frequency(ana.news, "alarm Dormitorio") == 1, "too much is said once, not every hour");
        ben.h.things.say(7, "Mentira", good);
        pass(300_000);
        check(eva.h.things.list().get(0).name.equals("Dormitorio") && ben.h.things.list().get(0).name.equals("Dormitorio"), "nobody else speaks for it");
        Thing lie = new Thing(7, ben.h.me, "Mentira");
        lie.time = TribeTest.now;
        ben.h.post(eva.h.peers.me, Hearth.inside(26, lie.pack()), 0, false);
        ben.h.post(eva.h.peers.me, Hearth.inside(27, ByteBuffer.allocate(8).putLong(7).array()), 0, false);
        Thing old = new Thing(7, ana.h.me, "Ayer");
        old.time = TribeTest.now - 86_400_000;
        ana.h.post(eva.h.peers.me, Hearth.inside(26, old.pack()), 0, false);
        Thing late = new Thing(8, ben.h.me, "Futuro");
        late.time = TribeTest.now + 86_400_000;
        ben.h.post(eva.h.peers.me, Hearth.inside(26, late.pack()), 0, false);
        pass(600_000);
        check(eva.h.things.list().size() == 1 && eva.h.things.list().get(0).name.equals("Dormitorio"), "not even with an envelope made by hand, nor from yesterday or tomorrow");
        ben.restart();
        check(ben.h.things.list().size() == 1 && ben.h.things.list().get(0).says.equals(bad), "it survives a restart");
        // Somebody is away for a day: what waits for him does not grow.
        ben.on = false;
        pass(3_600_000);
        int before = ana.h.mail.pending(ben.h.peers.me);
        for (int n = 0; n < 24; n++) ana.h.things.say(7, "Dormitorio", good);
        check(ana.h.mail.pending(ben.h.peers.me) == before, "whoever is away gets only the latest");
        ben.on = true;
        pass(900_000);
        check(ben.h.things.list().get(0).says.equals(good), "when he comes back");
        Phone leo = TribeTest.join(ana, "Leo", 3, 0);
        pass(900_000);
        check(leo.h.things.list().size() == 1, "somebody new sees it too");
        for (int n = 0; n < 40; n++) ben.h.things.say(100 + n, "n" + n, good);
        pass(900_000);
        check(leo.h.things.list().size() <= 1 + Things.EACH, "nobody can fill the page");
        for (int n = 0; n < 3000; n++) synchronized (leo.h) {
            leo.h.things.hear(26 + n % 2, leo.h.tribe.get(ben.h.me), ByteBuffer.wrap(Keys.random(TribeTest.luck.nextInt(200))));
        }
        check(leo.h.things.list().size() <= 1 + Things.EACH, "rubbish does no harm");
        ana.h.things.remove(7);
        pass(900_000);
        check(eva.h.things.list().stream().noneMatch(t -> t.id == 7), "taken away, it is gone everywhere");
        ana.h.expel(ben.h.me);
        pass(900_000);
        check(eva.h.things.list().isEmpty(), "and whoever goes takes his things along");
    }
}
