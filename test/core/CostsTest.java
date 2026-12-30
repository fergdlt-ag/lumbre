package app.lumbre;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static app.lumbre.CoreTest.check;

/** Shared costs: to the cent, with the fewest payments, and the same on every phone. */
final class CostsTest {
    private static Costs.Cost cost(int payer, long cents, Integer... who) {
        return new Costs.Cost(payer, cents, Arrays.asList(who));
    }

    private static void written() {
        String[] good = {"12", "12.5", "12,50", " 0.05 ", "999999999"}, bad = {"", ".", "-3", "1.234", "1,2,3", "doce", "1e3", "9999999999", "٣"};
        long[] is = {12_00, 12_50, 12_50, 5, 999_999_999_00L};
        for (int n = 0; n < good.length; n++) check(Costs.read(good[n]) == is[n] && Costs.read(Costs.show(is[n])) == is[n], "an amount: " + good[n]);
        for (String s : bad) check(Costs.read(s) == -1, "no amount: " + s);
        check(Costs.show(-105).matches("-1.05"), "less than nothing");
    }

    private static String said(List<Costs.Payment> pay) {
        StringBuilder s = new StringBuilder();
        for (Costs.Payment p : pay) s.append(p.from).append('>').append(p.to).append(':').append(p.cents).append(' ');
        return s.toString();
    }

    /** Several answers may be right, but every phone has to give the same one, also with an older version. These are those of the first one. */
    private static void frozen() {
        Map<Integer, Long> b = new TreeMap<>();
        for (int i = 1; i <= 16; i++) b.put(i, -1L);
        b.put(17, 16L);
        check(said(Costs.settle(b)).equals("1>17:1 2>17:1 3>17:1 4>17:1 5>17:1 6>17:1 7>17:1 8>17:1 9>17:1 10>17:1 11>17:1 12>17:1 13>17:1 14>17:1 15>17:1 16>17:1 "), "seventeen, and no two that fit");
        b.put(1, 1L);
        b.put(17, 14L);
        check(said(Costs.settle(b)).equals("2>1:1 3>17:1 4>17:1 5>17:1 6>17:1 7>17:1 8>17:1 9>17:1 10>17:1 11>17:1 12>17:1 13>17:1 14>17:1 15>17:1 16>17:1 "), "two that fit, and then few enough to think");
        check(Costs.balances(Arrays.asList(cost(1, 1, 1, 2, 3)), new ArrayList<>()).toString().equals("{1=1, 2=0, 3=-1}"), "one cent for three");
        Random luck = new Random(1); // always the same luck
        int all = 0;
        for (int round = 0; round < 1500; round++) {
            int people = 2 + luck.nextInt(round % 30 == 0 ? 24 : 8);
            List<Costs.Cost> costs = new ArrayList<>();
            for (int n = 1 + luck.nextInt(10); n > 0; n--) {
                List<Integer> who = new ArrayList<>();
                for (int p = 1; p <= people; p++) if (luck.nextInt(3) > 0) who.add(p);
                if (who.isEmpty()) who.add(1);
                costs.add(new Costs.Cost(1 + luck.nextInt(people), 1 + luck.nextInt(round % 2 == 0 ? 6 : 1_000_00), who));
            }
            List<Costs.Purse> purses = new ArrayList<>();
            if (people > 3 && luck.nextBoolean()) purses.add(new Costs.Purse(2, luck.nextBoolean(), Arrays.asList(3, 4)));
            Map<Integer, Long> is = Costs.balances(costs, purses);
            all = 31 * all + (is + said(Costs.settle(is))).hashCode();
        }
        check(all == -1876921433, "fifteen hundred groups, to the cent and in the same order: " + all);
    }

    static void run() {
        written();
        frozen();
        // Ana (1) paid the dinner of three, and Ben (2) the bus.
        Map<Integer, Long> b = Costs.balances(Arrays.asList(cost(1, 90_00, 1, 2, 3), cost(2, 30_00, 1, 2, 3)), new ArrayList<>());
        check(b.get(1) == 50_00 && b.get(2) == -10_00 && b.get(3) == -40_00, "who is owed and who owes");
        check(Costs.settle(b).size() == 2, "two payments for three people");

        for (long cents : new long[]{0, -5, Costs.MOST + 1}) try {
            cost(1, cents, 1, 2);
            check(false, "nobody can share " + cents);
        } catch (IllegalArgumentException e) {
            // As it should.
        }
        check(cost(1, Costs.MOST, 1).cents == Costs.MOST, "but as much as that");

        // Ten euros between three.
        b = Costs.balances(Arrays.asList(cost(1, 10_00, 1, 2, 3)), new ArrayList<>());
        check(b.get(1) + b.get(2) + b.get(3) == 0 && b.get(1) >= 6_66 && b.get(1) <= 6_67 && Math.abs(b.get(2) + 3_33) <= 1, "no cent is lost");
        List<Costs.Cost> many = new ArrayList<>();
        for (int n = 0; n < 300; n++) many.add(cost(1, 1_00, 1, 2, 3));
        b = Costs.balances(many, new ArrayList<>());
        check(b.get(2) == -100_00 && b.get(3) == -100_00, "nor does it add up after hundreds of them");

        // A father (4) with three children (5, 6, 7), and two friends (1, 2). Friend 1 pays 120 for all six.
        List<Costs.Cost> trip = Arrays.asList(cost(1, 120_00, 1, 2, 4, 5, 6, 7));
        b = Costs.balances(trip, Arrays.asList(new Costs.Purse(4, true, Arrays.asList(5, 6, 7))));
        check(b.get(4) == -40_00 && b.get(1) == 80_00 && !b.containsKey(5), "a family that counts as one");
        b = Costs.balances(trip, Arrays.asList(new Costs.Purse(4, false, Arrays.asList(5, 6, 7))));
        check(b.get(4) == -80_00 && b.get(1) == 100_00 && b.get(2) == -20_00, "or each of them, and the father pays for all");
        b = Costs.balances(Arrays.asList(cost(6, 12_00, 1, 2, 5)), Arrays.asList(new Costs.Purse(4, true, Arrays.asList(5, 6, 7))));
        check(b.get(4) == 8_00 && !b.containsKey(6), "what a child pays comes out of the same purse");
        b = Costs.balances(Arrays.asList(cost(5, 12_00, 6, 7)), Arrays.asList(new Costs.Purse(4, false, Arrays.asList(5, 6, 7))));
        check(b.get(4) == 0 && Costs.settle(b).isEmpty(), "inside one purse nobody owes anything");
        try {
            Costs.balances(trip, Arrays.asList(new Costs.Purse(4, true, Arrays.asList(5)), new Costs.Purse(1, true, Arrays.asList(5))));
            check(false, "nobody is in two purses");
        } catch (IllegalArgumentException e) {
            // As it should.
        }

        // Two pairs that do not need each other: the biggest first would take three payments.
        b = new TreeMap<>();
        b.put(1, 50L);
        b.put(2, 30L);
        b.put(3, -30L);
        b.put(4, -50L);
        check(Costs.settle(b).size() == 2, "separate accounts stay separate");
        b.clear();
        b.put(1, 60L);
        b.put(2, 50L);
        b.put(3, -40L);
        b.put(4, -20L);
        b.put(5, -25L);
        b.put(6, -25L);
        check(Costs.settle(b).size() == 4, "also when it takes some thinking");

        long seed = System.nanoTime();
        System.out.println("costs: seed " + seed);
        Random luck = new Random(seed);
        for (int round = 0; round < 400; round++) {
            int people = 2 + luck.nextInt(round % 40 == 0 ? 22 : 5);
            List<Costs.Cost> costs = new ArrayList<>();
            for (int n = 1 + luck.nextInt(12); n > 0; n--) {
                List<Integer> who = new ArrayList<>();
                for (int p = 1; p <= people; p++) if (luck.nextInt(3) > 0) who.add(p);
                if (who.isEmpty()) who.add(1);
                costs.add(new Costs.Cost(1 + luck.nextInt(people), 1 + luck.nextInt(round % 2 == 0 ? 6 : 1_000_00), who));
            }
            List<Costs.Purse> purses = new ArrayList<>();
            if (people > 3 && luck.nextBoolean()) purses.add(new Costs.Purse(2, luck.nextBoolean(), Arrays.asList(3, 4)));
            Map<Integer, Long> all = Costs.balances(costs, purses);
            long sum = 0;
            int uneven = 0;
            for (long v : all.values()) {
                sum += v;
                if (v != 0) uneven++;
            }
            check(sum == 0, "it adds up");
            for (Map.Entry<Integer, Long> e : all.entrySet()) check(Math.abs(e.getValue() - exact(e.getKey(), costs, purses)) < 1.0001, "nobody is a whole cent away from their part");
            List<Costs.Payment> pay = Costs.settle(all);
            Map<Integer, Long> after = new TreeMap<>(all);
            for (Costs.Payment p : pay) {
                check(p.cents > 0 && p.from != p.to && all.get(p.from) < 0 && all.get(p.to) > 0, "only who owes pays, and only to who is owed");
                after.merge(p.from, p.cents, Long::sum);
                after.merge(p.to, -p.cents, Long::sum);
            }
            for (long v : after.values()) check(v == 0, "everybody is even");
            check(pay.size() <= Math.max(0, uneven - 1), "never more than one payment less than people");
            if (uneven <= 6) check(pay.size() == fewest(all.values().stream().mapToLong(x -> x).filter(x -> x != 0).toArray(), 0), "and never more than needed");
            java.util.Collections.shuffle(costs, luck);
            check(Costs.balances(costs, purses).equals(all), "in any order, on every phone the same");
        }
    }

    /** The slow and obvious way, to compare with. */
    private static double exact(int who, List<Costs.Cost> costs, List<Costs.Purse> purses) {
        double sum = 0;
        for (Costs.Cost c : costs) {
            Map<Integer, Integer> part = new TreeMap<>();
            for (int p : c.who) part.merge(keeper(p, purses), 1, (a, b) -> purses.get(0).one ? 1 : a + b);
            int all = 0;
            for (int n : part.values()) all += n;
            if (keeper(c.payer, purses) == who) sum += c.cents;
            sum -= (double) c.cents * part.getOrDefault(who, 0) / all;
        }
        return sum;
    }

    private static int keeper(int p, List<Costs.Purse> purses) {
        return !purses.isEmpty() && purses.get(0).who.contains(p) ? purses.get(0).keeper : p;
    }

    /** Tries every way to pay: the first one who is not even settles with each of the others. */
    private static int fewest(long[] left, int from) {
        while (from < left.length && left[from] == 0) from++;
        if (from == left.length) return 0;
        int best = Integer.MAX_VALUE;
        for (int i = from + 1; i < left.length; i++) {
            if (left[i] == 0 || left[i] > 0 == left[from] > 0) continue;
            left[i] += left[from];
            best = Math.min(best, 1 + fewest(left, from + 1));
            left[i] -= left[from];
        }
        return best;
    }
}
