package app.lumbre;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** The keys of a call: both have the same, nobody else has them, and whoever changes one letter on the way stops it. */
class CallKeysTest {
    private static final Random luck = TribeTest.luck;

    private interface Road { byte[] pass(int n, byte[] said); }

    private static final Road CLEAR = (n, x) -> x;

    private static void check(boolean ok, String what) { CoreTest.check(ok, what); }

    /** The three messages. What one of the two has at the end, or null if it has nothing. */
    private static byte[][] meet(byte[] mine, byte[] theirs, Road road) {
        CallKeys a = new CallKeys(true, mine), b = new CallKeys(false, theirs);
        byte[] x = b.hear(road.pass(0, a.begin()));
        if (x != null) x = a.hear(road.pass(1, x));
        if (x != null) x = b.hear(road.pass(2, x));
        return new byte[][]{a.getDone() ? a.key(true, "voice") : null, b.getDone() ? b.key(true, "voice") : null};
    }

    private static boolean same(byte[][] k) { return k[0] != null && Arrays.equals(k[0], k[1]); }

    static void run() {
        byte[] psk = Keys.random(32);
        Set<String> all = new HashSet<>();
        boolean well = true;
        for (int i = 0; i < 20; i++) { byte[][] k = meet(psk, psk, CLEAR); well &= same(k); all.add(Arrays.toString(k[0])); }
        check(well && all.size() == 20, "both phones have the same key for a call, and a new one each time, also with the same old key");

        CallKeys a = new CallKeys(true, psk), b = new CallKeys(false, psk);
        byte[] hello = a.begin(), answer = b.hear(hello), end = a.hear(answer);
        check(a.getDone() && !b.getDone() && b.hear(end).length == 0 && b.getDone(), "three messages, and the last one opens it on both sides");
        check(hello.length < 2000 && answer.length < 2000 && end.length < 200, "small enough for our envelopes: " + hello.length + ", " + answer.length + " and " + end.length + " bytes");
        check(!Arrays.equals(a.key(true, "voice"), a.key(false, "voice")) && !Arrays.equals(a.key(true, "voice"), a.key(true, "video"))
            && Arrays.equals(a.key(false, "voice"), b.key(false, "voice")), "each direction and each kind of sound has its own key");
        check(a.hear(new byte[]{1, 2, 3, 4, 5, 6, 7, 8}) == null && !a.getDone(), "after a broken message there is no key any more");

        byte[][] no = meet(psk, Keys.random(32), CLEAR);
        check(no[0] == null && no[1] == null, "who does not have the key of the two gets nothing");

        // TLS 1.3 tells everybody to ignore bytes 1 and 2 of each piece, an old version number, and a whole piece of one byte that is there for old machines: they decide nothing
        int open = 0, pieces = 0;
        for (int i = 0; i < 150; i++) {
            int which = luck.nextInt(3);
            boolean[] old = {false};
            byte[][] k = meet(psk, psk, (n, x) -> {
                if (n != which) return x;
                byte[] y = x.clone();
                int at = luck.nextInt(y.length);
                for (int p = 0, size; p < y.length; p += 5 + size) {
                    size = (y[p + 3] & 255) << 8 | y[p + 4] & 255;
                    if (at == p + 1 || at == p + 2 || size == 1 && at >= p && at < p + 6) old[0] = true;
                }
                y[at] ^= 1 << luck.nextInt(8);
                return y;
            });
            pieces++;
            if (!old[0] && k[1] != null) open++; // the one who is called is the last to be content
        }
        check(open == 0, "one changed bit on the way, in any of " + pieces + " calls, and it gets no key");

        // somebody repeats what was said in an earlier call
        CallKeys c = new CallKeys(true, psk), d = new CallKeys(false, psk);
        c.begin();
        check(c.hear(answer) == null && !c.getDone(), "an old answer fits no new call");
        check(d.hear(hello) != null && d.hear(end) == null && !d.getDone(), "and who repeats an old call does not get in");
        boolean strong = true;
        for (int i = 0; i < 300; i++) { // nothing that arrives may stop the app
            byte[] junk = new byte[luck.nextInt(300)];
            luck.nextBytes(junk);
            CallKeys e = new CallKeys(i % 2 == 0, psk);
            if (i % 2 == 0) e.begin();
            if (junk.length > 5 && i % 3 > 0) { junk[0] = 22; junk[1] = 3; junk[2] = 3; junk[3] = 0; junk[4] = (byte) (junk.length - 5); }
            e.hear(junk);
            strong &= !e.getDone();
        }
        check(strong, "nonsense opens nothing and breaks nothing");

        Peers ana = new Peers(null), ben = new Peers(null), eva = new Peers(null);
        CoreTest.meet(0, ana, ben, eva);
        byte[] one = {1}, two = {2};
        check(Arrays.equals(ana.call(ben.me, one), ben.call(ana.me, one)) && !Arrays.equals(ana.call(ben.me, one), ana.call(ben.me, two))
            && !Arrays.equals(ana.call(ben.me, one), ana.call(eva.me, one)) && ana.call(77, one) == null, "the key before the call belongs to these two and to this call");
    }
}
