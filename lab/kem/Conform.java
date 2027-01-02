package app.lumbre;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/** Do our Kem and that of Bouncy Castle do what NIST and Wycheproof have published, and do they understand each other? Ends with 1 if not. Conform vectors.txt */
final class Conform {
    /** One of the two, as Lumbre would use it. Null: it refuses. An exception is not an answer, unless it is how this one refuses. */
    interface Kind {
        byte[] publicKey(byte[] seed);
        byte[] expanded(byte[] seed);            // the long private key. Null if it has none
        byte[][] wrap(byte[] pub, byte[] random);
        byte[] unwrap(byte[] seed, byte[] cipher);
        byte[] unwrapExpanded(byte[] key, byte[] cipher);
        boolean valid(byte[] pub);
        boolean validExpanded(byte[] key);
        boolean knowsExpanded();
    }

    /** Ours asks for the sizes outside: Peers puts keys and halves together from pieces that only fit if they are whole, and CallKeys looks at both before. So that belongs to it here. */
    static final Kind OURS = new Kind() {
        public byte[] publicKey(byte[] seed) { return Kem.publicKey(seed); }
        public byte[] expanded(byte[] seed) { return null; }
        public byte[][] wrap(byte[] pub, byte[] random) { return Kem.valid(pub) ? Kem.wrap(pub, random) : null; }
        public byte[] unwrap(byte[] seed, byte[] cipher) { return seed.length == Kem.SEED && cipher.length == Kem.CIPHER ? Kem.unwrap(seed, cipher) : null; }
        public byte[] unwrapExpanded(byte[] key, byte[] cipher) { throw new UnsupportedOperationException(); }
        public boolean valid(byte[] pub) { return Kem.valid(pub); }
        public boolean validExpanded(byte[] key) { throw new UnsupportedOperationException(); }
        public boolean knowsExpanded() { return false; } // it keeps the 64 bytes of the seed and nothing else
    };

    static final Kind BOUNCY = new Kind() {
        public byte[] publicKey(byte[] seed) { return KemBouncy.publicKey(seed); }
        public byte[] expanded(byte[] seed) { return KemBouncy.own(seed).getEncoded(); }
        public byte[][] wrap(byte[] pub, byte[] random) { try { return KemBouncy.wrap(pub, random); } catch (IllegalArgumentException e) { return null; } }
        public byte[] unwrap(byte[] seed, byte[] cipher) { try { return seed.length == Kem.SEED ? KemBouncy.unwrap(seed, cipher) : null; } catch (IllegalArgumentException e) { return null; } }
        public byte[] unwrapExpanded(byte[] key, byte[] cipher) { try { return new org.bouncycastle.crypto.kems.MLKEMExtractor(KemBouncy.own(key)).extractSecret(cipher); } catch (IllegalArgumentException e) { return null; } }
        public boolean valid(byte[] pub) { return KemBouncy.valid(pub); }
        public boolean validExpanded(byte[] key) { try { return key.length > Kem.SEED && KemBouncy.own(key) != null; } catch (IllegalArgumentException e) { return false; } }
        public boolean knowsExpanded() { return true; }
    };

    private static int bad;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "  ok  " : "  BAD ") + what);
        if (!ok) bad++;
    }

    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** Null if this one does not know how, or whether it is right. */
    private static Boolean right(Kind k, String[] v) {
        if (v[0].endsWith("-expanded") && !k.knowsExpanded()) return null;
        switch (v[0]) {
            case "keygen": return Arrays.equals(k.publicKey(hex(v[2])), hex(v[3])) && (!k.knowsExpanded() || Arrays.equals(k.expanded(hex(v[2])), hex(v[4])));
            case "wrap": {
                byte[][] w = k.wrap(hex(v[2]), hex(v[3]));
                return v[4].equals("no") ? w == null : w != null && Arrays.equals(w[1], hex(v[4])) && Arrays.equals(w[0], hex(v[5]));
            }
            case "unwrap": case "unwrap-expanded": {
                byte[] s = v[0].equals("unwrap") ? k.unwrap(hex(v[2]), hex(v[3])) : k.unwrapExpanded(hex(v[2]), hex(v[3]));
                return v[4].equals("no") ? s == null : s != null && Arrays.equals(s, hex(v[4]));
            }
            case "public": return k.valid(hex(v[2])) == v[3].equals("true");
            case "private-expanded": return k.validExpanded(hex(v[2])) == v[3].equals("true");
            default: throw new IllegalArgumentException(v[0]);
        }
    }

    /** How many there are of each kind in the versions that compare.sh fetches. With other versions, other numbers: look at them and write them down here. Those with the long private key are the only ones that ours may leave out. */
    private static final String[][] THERE = {
        {"keygen of NIST", "25"},
        {"keygen of Wycheproof", "100"},
        {"private-expanded of NIST", "20"},
        {"public of NIST", "20"},
        {"unwrap of NIST", "15"},
        {"unwrap of Wycheproof", "202"},
        {"unwrap-expanded of NIST", "37"},
        {"unwrap-expanded of Wycheproof", "9"},
        {"wrap of NIST", "50"},
        {"wrap of Wycheproof", "269"},
    };

    private static String kind(String[] v) { return v[0] + " of " + (v[1].startsWith("ml-kem") ? "NIST" : "Wycheproof"); }

    /** What is missing, twice or too much among the examples, or null if they are all there. */
    private static String wrong(List<String> lines) {
        Map<String, Integer> n = new TreeMap<>();
        Set<String> names = new HashSet<>();
        for (String line : lines) {
            String[] v = line.split(";", -1);
            if (!names.add(v[1])) return v[1] + " is there twice";
            n.merge(kind(v), 1, Integer::sum);
        }
        for (String[] k : THERE) {
            Integer is = n.remove(k[0]);
            if (is == null || is != Integer.parseInt(k[1])) return k[0] + ": " + is + " and not " + k[1];
        }
        return n.isEmpty() ? null : "nobody expects " + n;
    }

    /** All of them have to be there, and it has to be noticed if they are not. */
    private static void whole(List<String> lines) {
        check(wrong(lines) == null, "all " + lines.size() + " examples are there, each once" + (wrong(lines) == null ? "" : ". No: " + wrong(lines)));
        boolean noticed = true;
        for (String[] k : THERE) {
            List<String> none = new ArrayList<>(lines), less = new ArrayList<>(lines), twice = new ArrayList<>(lines);
            none.removeIf(x -> kind(x.split(";", -1)).equals(k[0]));
            String one = null;
            for (String x : lines) if (kind(x.split(";", -1)).equals(k[0])) one = x;
            less.remove(one);
            twice.add(one);
            List<String> instead = new ArrayList<>(less); // as many as before, but one of them twice
            for (String x : less) if (kind(x.split(";", -1)).equals(k[0])) { instead.add(x); break; }
            noticed &= wrong(none) != null && wrong(less) != null && wrong(twice) != null && wrong(instead) != null;
        }
        check(noticed, "it is noticed if a whole kind is missing, if one example is missing, and if one is there twice");
    }

    private static void published(String name, Kind k, List<String> lines) {
        Map<String, int[]> all = new TreeMap<>(); // right, wrong, not known
        for (String line : lines) {
            String[] v = line.split(";", -1);
            int[] n = all.computeIfAbsent(kind(v), x -> new int[3]);
            Boolean r;
            try {
                r = right(k, v);
            } catch (RuntimeException e) {
                if (e instanceof IllegalArgumentException && v[0].equals(e.getMessage())) throw e;
                System.out.println("       " + v[1] + ": " + e);
                r = false;
            }
            n[r == null ? 2 : r ? 0 : 1]++;
            if (r != null && !r) System.out.println("       " + v[0] + " " + v[1]);
        }
        for (String[] t : THERE) {
            int[] n = all.getOrDefault(t[0], new int[3]);
            int there = Integer.parseInt(t[1]), out = t[0].contains("-expanded") && !k.knowsExpanded() ? there : 0;
            check(n[0] == there - out && n[1] == 0 && n[2] == out, name + ", " + t[0] + ": " + n[0] + " right, " + n[1] + " wrong" + (n[2] > 0 ? ", " + n[2] + " that it does not know how to do" : ""));
        }
    }

    private static void together() throws Exception {
        long luck = Long.getLong("seed", System.nanoTime());
        System.out.println("luck: -Dseed=" + luck);
        Random r = new Random(luck); // made up for the test, and for nothing else
        boolean same = true, sizes = true, hidden = true;
        for (int i = 0; i < 300; i++) {
            byte[] seed = new byte[64], m = new byte[32];
            r.nextBytes(seed);
            r.nextBytes(m);
            byte[] pub = Kem.publicKey(seed);
            byte[][] a = Kem.wrap(pub, m), b = KemBouncy.wrap(pub, m);
            same &= Arrays.equals(pub, KemBouncy.publicKey(seed)) && Arrays.equals(a[0], b[0]) && Arrays.equals(a[1], b[1])
                && Arrays.equals(Kem.unwrap(seed, b[1]), a[0]) && Arrays.equals(KemBouncy.unwrap(seed, a[1]), a[0]);
            sizes &= pub.length == 1568 && a[1].length == 1568 && a[0].length == 32;
            a[1][r.nextInt(1568)] ^= 1 << r.nextInt(8);
            byte[] x = Kem.unwrap(seed, a[1]);
            hidden &= Arrays.equals(x, KemBouncy.unwrap(seed, a[1])) && !Arrays.equals(x, a[0]);
        }
        check(same, "300 times with other numbers: the same public key from the same 64 bytes, the same ciphertext and the same secret, and each opens what the other has closed");
        check(sizes, "a public key and a ciphertext have 1568 bytes");
        check(hidden, "a changed ciphertext gives both the same useless secret");

        // An identity that Lumbre has saved, opened by a version with the other one, and back
        Peers ana = new Peers(null), ben = new Peers(null);
        CoreTest.meet(0, ana, ben);
        byte[] kept = ana.changes(), about = {1, 2, 3}, sealed = ben.crypt(true, ana.me, about, "hola".getBytes());
        PeersBouncy later = new PeersBouncy(kept);
        check(later.me == ana.me && Arrays.equals(later.crypt(false, ben.me, about, sealed), "hola".getBytes()), "an identity saved with one is the same with the other, and still reads its messages");
        PeersBouncy eva = new PeersBouncy(null);
        for (int i = 0; i < 20; i++) { // two versions in one tribe
            for (byte[] x : ben.ask(eva.me)) for (byte[] y : eva.hear(x, i * 5000L)) ben.hear(y, i * 5000L);
            for (byte[] x : eva.ask(ben.me)) for (byte[] y : ben.hear(x, i * 5000L)) eva.hear(y, i * 5000L);
        }
        check(ben.ready(eva.me) && eva.ready(ben.me) && Arrays.equals(eva.crypt(false, ben.me, about, ben.crypt(true, eva.me, about, "hola".getBytes())), "hola".getBytes()), "a phone with one and a phone with the other agree on their keys");
        Peers again = new Peers(eva.changes()); // not one word is exchanged after this
        byte[] fresh = ben.crypt(true, eva.me, about, "otra vez".getBytes()), back = again.crypt(true, ben.me, about, "y vuelta".getBytes());
        check(again.me == eva.me && again.ready(ben.me) && Arrays.equals(again.crypt(false, ben.me, about, fresh), "otra vez".getBytes()) && Arrays.equals(ben.crypt(false, eva.me, about, back), "y vuelta".getBytes()),
            "what the other one has saved is opened by ours with everybody it knew: both read each other at once");

        // A call between both versions, either way
        byte[] psk = Keys.random(32);
        CallKeys a = new CallKeys(true, psk);
        CallKeysBouncy b = new CallKeysBouncy(false, psk);
        b.hear(a.hear(b.hear(a.begin())));
        CallKeysBouncy c = new CallKeysBouncy(true, psk);
        CallKeys d = new CallKeys(false, psk);
        d.hear(c.hear(d.hear(c.begin())));
        check(a.getDone() && b.getDone() && Arrays.equals(a.key(true, "voice"), b.key(true, "voice")) && c.getDone() && d.getDone() && Arrays.equals(c.key(false, "voice"), d.key(false, "voice")), "a call between both versions, whoever calls");

        // And a third one, which knows neither
        if (java.security.Security.getAlgorithms("KEM").stream().noneMatch(x -> x.startsWith("ML-KEM"))) {
            if (System.getenv("CI") != null) check(false, "this Java has no ML-KEM, and on GitHub that is not optional");
            else System.out.println("  --  this Java has no ML-KEM to compare with (Java 24 does)");
            return;
        }
        javax.crypto.KEM jdk = javax.crypto.KEM.getInstance("ML-KEM");
        java.security.KeyPair pair = java.security.KeyPairGenerator.getInstance("ML-KEM-1024").generateKeyPair();
        byte[] x509 = pair.getPublic().getEncoded();
        int head = x509.length - 1568;
        boolean third = true;
        for (int i = 0; i < 50; i++) {
            byte[] seed = Keys.random(64), ours = x509.clone();
            System.arraycopy(KemBouncy.publicKey(seed), 0, ours, head, 1568);
            javax.crypto.KEM.Encapsulated e = jdk.newEncapsulator(java.security.KeyFactory.getInstance("ML-KEM").generatePublic(new java.security.spec.X509EncodedKeySpec(ours))).encapsulate();
            third &= Arrays.equals(e.key().getEncoded(), KemBouncy.unwrap(seed, e.encapsulation())) && Arrays.equals(e.key().getEncoded(), Kem.unwrap(seed, e.encapsulation()));
            byte[] pub = Arrays.copyOfRange(x509, head, x509.length);
            for (byte[][] w : new byte[][][]{Kem.wrap(pub, Keys.random(32)), KemBouncy.wrap(pub, Keys.random(32))}) third &= Arrays.equals(jdk.newDecapsulator(pair.getPrivate()).decapsulate(w[1]).getEncoded(), w[0]);
        }
        check(third, "the one of Java agrees with both, 50 times each way");
    }

    public static void main(String[] a) throws Exception {
        List<String> lines = Files.readAllLines(Paths.get(a[0]));
        whole(lines);
        published("ours", OURS, lines);
        published("Bouncy Castle", BOUNCY, lines);
        together();
        System.out.println(bad == 0 ? "ALL WELL" : bad + " BAD");
        System.exit(bad == 0 ? 0 : 1);
    }
}
