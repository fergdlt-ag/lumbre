package app.lumbre;

import java.nio.ByteBuffer;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The shopping list. Each product is a task that never goes away: ticked means that there is enough at home. So the list remembers by itself
 * what we buy, everybody has the same memory, and it guesses from when we bought it before. Nothing of this leaves the tribe.
 */
final class Shop {
    static final int OTHER = 10;     // sections go from 1 to this one, in the order in which one walks through the shop
    static final int KEEP = 10;      // so many times that something was bought are remembered

    /** What people call the same thing, perhaps written twice by two of them at once. */
    static final class Product {
        final String key;
        final List<Task> all = new ArrayList<>(); // the first one gives its name
        String name = "", amount = "";
        boolean needed;
        int section = OTHER;
        int[] days = {};             // when it was bought, the oldest first, counted from 1970

        Product(String key) {
            this.key = key;
        }

        int last() {
            return days.length == 0 ? 0 : days[days.length - 1];
        }

        /** Every so many days, in the middle of all the times. 0: too early to say. */
        int every() {
            if (days.length < 3) return 0;
            int[] gaps = new int[days.length - 1];
            for (int i = 0; i < gaps.length; i++) gaps[i] = days[i + 1] - days[i];
            Arrays.sort(gaps);
            return gaps[gaps.length / 2];
        }

        /** It must be running out. But what nobody has bought for long is not missed. */
        boolean due(int today) {
            int every = every(), since = today - last();
            return !needed && every > 0 && since >= Math.max(1, every - every / 5) && since <= every * 3 + 14;
        }
    }

    private Shop() { }

    /** "Limones " and "limón" are the same. */
    static String key(String name) {
        StringBuilder s = new StringBuilder();
        for (String word : Normalizer.normalize(name, Normalizer.Form.NFD).toLowerCase(Locale.ROOT).split("\\s+")) {
            StringBuilder w = new StringBuilder();
            for (int i = 0; i < word.length(); i++) if (Character.isLetterOrDigit(word.charAt(i))) w.append(word.charAt(i));
            if (w.length() > 3 && w.charAt(w.length() - 1) == 's') w.setLength(w.length() - 1);
            if (w.length() > 3 && w.charAt(w.length() - 1) == 'e' && "lnrd".indexOf(w.charAt(w.length() - 2)) >= 0) w.setLength(w.length() - 1); // limones, apples
            if (w.length() > 0) s.append(s.length() > 0 ? " " : "").append(w);
        }
        return s.toString();
    }

    /** "2 kg de tomates, leche x3" is two things: each one with its name and how much. */
    static List<String[]> read(String typed) {
        List<String[]> out = new ArrayList<>();
        int from = 0;
        for (int i = 0; i <= typed.length(); i++) {
            boolean end = i == typed.length();
            if (!end && typed.charAt(i) != ',' && typed.charAt(i) != '\n' && typed.charAt(i) != ';') continue;
            if (!end && typed.charAt(i) == ',' && i > 0 && i + 1 < typed.length() && digit(typed.charAt(i - 1)) && digit(typed.charAt(i + 1))) continue; // 1,5 kg
            String[] one = one(typed.substring(from, i).trim());
            if (!key(one[0]).isEmpty()) out.add(one);
            from = i + 1;
        }
        return out;
    }

    static final String CART = "\uD83D\uDED2 "; // how a message begins that went to the list
    private static final List<String> ASK = Arrays.asList("bring", "buy", "compra", "comprar");

    /** "bring: milk, bread" or "/bring milk" in a message goes to the list. How long the word is that says so, or 0. */
    static int asks(String typed) {
        int from = 0;
        while (from < typed.length() && typed.charAt(from) == ' ') from++;
        boolean slash = from < typed.length() && typed.charAt(from) == '/';
        int end = slash ? from + 1 : from;
        while (end < typed.length() && Character.isLetter(typed.charAt(end))) end++;
        if (!ASK.contains(typed.substring(slash ? from + 1 : from, end).toLowerCase(Locale.ROOT))) return 0;
        if (end < typed.length() && typed.charAt(end) == ':') return end + 1;
        return slash && (end == typed.length() || " [\n".indexOf(typed.charAt(end)) >= 0) ? end : 0;
    }

    /** What stands after that word, also between brackets. */
    static String asked(String typed) {
        String s = typed.substring(asks(typed)).trim();
        if (s.startsWith("[")) s = s.substring(1);
        if (s.endsWith("]")) s = s.substring(0, s.length() - 1);
        return s.trim();
    }

    private static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    private static final List<String> UNITS = Arrays.asList("kg", "g", "l", "ml", "cl", "kilo", "kilos", "litro", "litros", "litre", "litres", "x");

    private static String[] one(String s) {
        String[] w = s.split("\\s+");
        if (w.length < 2) return new String[]{s, ""};
        String end = w[w.length - 1];
        if (end.length() > 1 && end.length() < 5 && end.charAt(0) == 'x' && number(end.substring(1))) return new String[]{join(w, 0, w.length - 1), end.substring(1)};
        int k = 0;
        String much = "";
        if (number(w[0])) {
            much = w[k++];
            if (w.length > 2 && UNITS.contains(w[1].toLowerCase(Locale.ROOT))) much += w[k++].equalsIgnoreCase("x") ? "" : " " + w[k - 1];
        } else if (digit(w[0].charAt(0))) { // 500g
            int d = 0;
            while (d < w[0].length() && (digit(w[0].charAt(d)) || w[0].charAt(d) == '.' || w[0].charAt(d) == ',')) d++;
            if (UNITS.contains(w[0].substring(d).toLowerCase(Locale.ROOT))) much = w[k++].replace("x", "");
        }
        if (k > 0 && w.length > k + 1 && (w[k].equalsIgnoreCase("de") || w[k].equalsIgnoreCase("of"))) k++;
        return new String[]{join(w, k, w.length), much};
    }

    private static boolean number(String s) {
        if (s.isEmpty() || s.length() > 6 || !digit(s.charAt(0)) || !digit(s.charAt(s.length() - 1))) return false;
        int dots = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == ',' || s.charAt(i) == '.') dots++;
            else if (!digit(s.charAt(i))) return false;
        return dots < 2;
    }

    private static String join(String[] w, int from, int to) {
        return String.join(" ", Arrays.copyOfRange(w, from, to)).trim();
    }

    /** Which section each usual product is in. The names come from the language of the phone: "3|leche, yogures". */
    static Map<String, Integer> usual(String[] lines) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String line : lines) {
            int bar = line.indexOf('|');
            for (String name : line.substring(bar + 1).split(",")) out.put(name.trim(), Integer.parseInt(line.substring(0, bar)));
        }
        return out;
    }

    /** All products of a conversation, as one walks through the shop. */
    static List<Product> products(List<Task> of, Map<String, Integer> usual) {
        Map<String, Integer> where = new TreeMap<>();
        for (Map.Entry<String, Integer> e : usual.entrySet()) where.put(key(e.getKey()), e.getValue());
        Map<String, Product> all = new TreeMap<>();
        List<Task> sorted = new ArrayList<>(of);
        sorted.sort((a, b) -> Long.compare(a.id, b.id)); // two phones choose the same one
        for (Task t : sorted) {
            if (!t.shop()) continue;
            String key = key(t.text());
            if (key.isEmpty()) continue;
            Product p = all.computeIfAbsent(key, Product::new);
            if (p.all.isEmpty()) p.name = t.text();
            p.all.add(t);
            if (!t.done()) {
                p.needed = true;
                if (p.amount.isEmpty()) p.amount = t.amount();
            }
            if (t.section() != 0) p.section = t.section();
            p.days = together(p.days, t.bought());
        }
        for (Product p : all.values()) if (p.section == OTHER && p.all.stream().allMatch(t -> t.section() == 0)) p.section = section(p.key, where);
        List<Product> out = new ArrayList<>(all.values());
        out.sort((a, b) -> a.section != b.section ? Integer.compare(a.section, b.section) : a.key.compareTo(b.key));
        return out;
    }

    /** "leche entera" is where the "leche" is. Several words together say more than one, and the first one more than the rest. */
    private static int section(String key, Map<String, Integer> where) {
        String[] w = key.split(" ");
        for (int size = w.length; size > 0; size--) for (int from = 0; from + size <= w.length; from++) {
            Integer s = where.get(join(w, from, from + size));
            if (s != null) return s;
        }
        return OTHER;
    }

    private static int[] together(int[] a, int[] b) {
        java.util.TreeSet<Integer> all = new java.util.TreeSet<>();
        for (int d : a) all.add(d);
        for (int d : b) all.add(d);
        while (all.size() > KEEP) all.pollFirst();
        int[] out = new int[all.size()];
        int n = 0;
        for (int d : all) out[n++] = d;
        return out;
    }

    /** Before writing anything: what must be running out, and then what we buy most. */
    static List<Product> guess(List<Product> all, int today, int most) {
        List<Product> out = new ArrayList<>();
        for (Product p : all) if (!p.needed && p.last() != today) out.add(p);
        out.sort((a, b) -> a.due(today) != b.due(today) ? a.due(today) ? -1 : 1
                : a.days.length != b.days.length ? b.days.length - a.days.length
                : a.last() != b.last() ? b.last() - a.last() : a.key.compareTo(b.key));
        return out.subList(0, Math.min(most, out.size()));
    }

    /** While writing: what we have bought before, and then what people usually buy. */
    static List<String> complete(List<Product> all, Map<String, Integer> usual, String typed, int most) {
        List<String[]> parts = read(typed);
        List<String> out = new ArrayList<>();
        if (parts.isEmpty() || typed.trim().endsWith(",")) return out;
        String start = Normalizer.normalize(parts.get(parts.size() - 1)[0], Normalizer.Form.NFD).toLowerCase(Locale.ROOT).replaceAll("\\p{M}", "");
        Map<String, String> names = new LinkedHashMap<>();
        List<Product> known = new ArrayList<>(all);
        known.sort((a, b) -> b.days.length - a.days.length);
        for (Product p : known) names.put(p.key, p.name);
        for (String name : usual.keySet()) names.putIfAbsent(key(name), name);
        for (boolean first : new boolean[]{true, false}) for (String name : names.values()) { // those that begin like that, then those with a word that does
            String plain = Normalizer.normalize(name, Normalizer.Form.NFD).toLowerCase(Locale.ROOT).replaceAll("\\p{M}", "");
            if (out.size() < most && (first ? plain.startsWith(start) : !plain.startsWith(start) && plain.contains(" " + start))) out.add(name);
        }
        return out;
    }

    // ---------------------------------------------------------------- how it is kept in a task

    static byte[] days(int[] days) {
        ByteBuffer b = ByteBuffer.allocate(4 * days.length);
        for (int d : days) b.putInt(d);
        return b.array();
    }

    static int[] bought(int[] days, int today) {
        return days.length > 0 && days[days.length - 1] >= today ? days : together(days, new int[]{today});
    }

    static int[] notToday(int[] days, int today) {
        return days.length > 0 && days[days.length - 1] == today ? Arrays.copyOf(days, days.length - 1) : days;
    }
}
