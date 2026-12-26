package app.lumbre;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Who pays whom, after sharing what was spent. In cents, so that nothing is lost or invented on the way.
 * Some people pay together, like a parent with three children among friends: that is a purse, and only whoever keeps it pays or is paid.
 */
final class Costs {
    static final long MOST = 100_000_000_00L; // nobody shares more than this, and sums of them still fit

    /** "12.5", "12,50" or "12", as people write it. -1 if it is no amount. */
    static long read(String s) {
        s = s.trim().replace(',', '.');
        int dot = s.indexOf('.');
        String whole = dot < 0 ? s : s.substring(0, dot), rest = dot < 0 ? "" : s.substring(dot + 1);
        if (whole.isEmpty() || whole.length() > 9 || rest.length() > 2 || !(whole + rest).chars().allMatch(c -> c >= '0' && c <= '9')) return -1;
        return Long.parseLong(whole) * 100 + Long.parseLong((rest + "00").substring(0, 2));
    }

    /** Without a currency: each group knows its own. */
    static String show(long cents) {
        char dot = java.text.DecimalFormatSymbols.getInstance().getDecimalSeparator();
        return (cents < 0 ? "-" : "") + Math.abs(cents) / 100 + dot + (Math.abs(cents) % 100 < 10 ? "0" : "") + Math.abs(cents) % 100;
    }

    /** Somebody paid something for some people. */
    static final class Cost {
        final int payer;
        final long cents;
        final TreeSet<Integer> who;

        Cost(int payer, long cents, Collection<Integer> who) {
            if (cents <= 0 || cents > MOST || who.isEmpty()) throw new IllegalArgumentException();
            this.payer = payer;
            this.cents = cents;
            this.who = new TreeSet<>(who);
        }
    }

    /** People who pay together. As one: the four of them count like one person alone. Otherwise each of them counts. */
    static final class Purse {
        final int keeper;
        final TreeSet<Integer> who;
        final boolean one;

        Purse(int keeper, boolean one, Collection<Integer> who) {
            this.keeper = keeper;
            this.who = new TreeSet<>(who);
            this.who.add(keeper);
            this.one = one;
        }
    }

    static final class Payment {
        final int from, to;
        final long cents;

        Payment(int from, int to, long cents) {
            this.from = from;
            this.to = to;
            this.cents = cents;
        }
    }

    /**
     * What each has to get back, or to pay if it is less than zero. They add up to zero. It is rounded only once, at the end,
     * so everybody is less than a cent away from their exact part, also after a hundred costs.
     */
    static Map<Integer, Long> balances(List<Cost> costs, Collection<Purse> purses) {
        Map<Integer, Purse> purse = new TreeMap<>();
        for (Purse p : purses) for (int one : p.who) if (purse.put(one, p) != null) throw new IllegalArgumentException("in two purses");
        BigInteger[] scale = {BigInteger.ONE}; // all parts are kept as whole numbers of 1/scale cents
        List<Map<Integer, Integer>> parts = new ArrayList<>();
        for (Cost c : costs) {
            Map<Integer, Integer> part = new TreeMap<>();
            for (int one : c.who) {
                Purse p = purse.get(one);
                if (p == null || !p.one) part.merge(p == null ? one : p.keeper, 1, Integer::sum);
                else part.put(p.keeper, 1);
            }
            parts.add(part);
            BigInteger all = BigInteger.valueOf(part.values().stream().mapToInt(x -> x).sum());
            scale[0] = scale[0].multiply(all).divide(scale[0].gcd(all));
        }
        Map<Integer, BigInteger> exact = new TreeMap<>();
        for (int n = 0; n < costs.size(); n++) {
            Cost c = costs.get(n);
            Purse p = purse.get(c.payer);
            BigInteger paid = BigInteger.valueOf(c.cents).multiply(scale[0]);
            exact.merge(p == null ? c.payer : p.keeper, paid, BigInteger::add);
            BigInteger one = paid.divide(BigInteger.valueOf(parts.get(n).values().stream().mapToInt(x -> x).sum()));
            for (Map.Entry<Integer, Integer> e : parts.get(n).entrySet()) exact.merge(e.getKey(), one.multiply(BigInteger.valueOf(-e.getValue())), BigInteger::add);
        }
        // Down to whole cents, and the cents that are left go to whoever lost most. If two lost the same, the same one on every phone.
        Map<Integer, Long> out = new TreeMap<>();
        List<Integer> order = new ArrayList<>(exact.keySet());
        long left = 0;
        Map<Integer, BigInteger> lost = new TreeMap<>();
        for (int who : order) {
            BigInteger[] q = exact.get(who).divideAndRemainder(scale[0]);
            if (q[1].signum() < 0) q = new BigInteger[]{q[0].subtract(BigInteger.ONE), q[1].add(scale[0])};
            out.put(who, q[0].longValueExact());
            lost.put(who, q[1]);
            left -= q[0].longValueExact();
        }
        order.sort((a, b) -> lost.get(b).equals(lost.get(a)) ? Integer.compare(a, b) : lost.get(b).compareTo(lost.get(a)));
        for (int n = 0; n < left; n++) out.merge(order.get(n), 1L, Long::sum);
        return out;
    }

    /**
     * The fewest payments that leave everybody even. People whose balances add up to zero can settle among themselves, and a group of n needs
     * n - 1 payments: so it looks for as many such groups as possible. Exact up to 16 people who owe or are owed; good beyond that.
     */
    static List<Payment> settle(Map<Integer, Long> balances) {
        List<Integer> who = new ArrayList<>();
        long sum = 0;
        for (Map.Entry<Integer, Long> e : balances.entrySet()) {
            sum += e.getValue();
            if (e.getValue() != 0) who.add(e.getKey());
        }
        if (sum != 0) throw new IllegalArgumentException("it does not add up");
        List<Payment> out = new ArrayList<>();
        if (who.size() > 16) { // first those who fit exactly in pairs
            for (int i = 0; i < who.size(); i++) for (int j = i + 1; j < who.size(); j++) if (balances.get(who.get(i)) == -balances.get(who.get(j))) {
                group(balances, java.util.Arrays.asList(who.get(i), who.get(j)), out);
                who.remove(j);
                who.remove(i--);
                break;
            }
        }
        if (who.size() > 16) {
            group(balances, who, out);
            return out;
        }
        int all = 1 << who.size();
        long[] total = new long[all];
        byte[] best = new byte[all]; // how many groups that add up to zero can be made with these people
        for (int set = 1; set < all; set++) {
            int low = Integer.numberOfTrailingZeros(set);
            total[set] = total[set & set - 1] + balances.get(who.get(low));
            for (int i = 0; i < who.size(); i++) if ((set >> i & 1) != 0) best[set] = (byte) Math.max(best[set], best[set ^ 1 << i]);
            if (total[set] == 0) best[set]++;
        }
        List<Integer> now = new ArrayList<>();
        for (int set = all - 1; set != 0; ) { // back along the best way: each time the rest adds up to zero, a group is complete
            for (int i = 0; i < who.size(); i++) if ((set >> i & 1) != 0 && best[set ^ 1 << i] == best[set] - (total[set] == 0 ? 1 : 0)) {
                now.add(who.get(i));
                set ^= 1 << i;
                break;
            }
            if (total[set] != 0) continue;
            group(balances, now, out);
            now = new ArrayList<>();
        }
        return out;
    }

    /** One group: whoever owes most pays whoever is owed most, so that nobody has to make many small payments. */
    private static void group(Map<Integer, Long> balances, List<Integer> who, List<Payment> out) {
        Map<Integer, Long> left = new TreeMap<>();
        for (int one : who) left.put(one, balances.get(one));
        while (true) {
            int poor = 0, rich = 0;
            long owes = 0, gets = 0;
            for (Map.Entry<Integer, Long> e : left.entrySet()) {
                if (e.getValue() < owes) {
                    owes = e.getValue();
                    poor = e.getKey();
                }
                if (e.getValue() > gets) {
                    gets = e.getValue();
                    rich = e.getKey();
                }
            }
            if (owes == 0) return;
            long pays = Math.min(-owes, gets);
            out.add(new Payment(poor, rich, pays));
            left.merge(poor, pays, Long::sum);
            left.merge(rich, -pays, Long::sum);
        }
    }
}
