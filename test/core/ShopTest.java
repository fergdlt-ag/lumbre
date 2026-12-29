package app.lumbre;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static app.lumbre.CoreTest.check;
import static app.lumbre.TribeTest.Phone;
import static app.lumbre.TribeTest.pass;

/** A list that remembers and guesses, and is the same for everybody. */
final class ShopTest {
    private static final Map<String, Integer> USUAL = Shop.usual(new String[]{"1|tomates, limones", "3|leche, huevos", "5|aceite de oliva, arroz", "8|papel de cocina"});

    private static String read(String s) {
        StringBuilder out = new StringBuilder();
        for (String[] one : Shop.read(s)) out.append(one[0]).append('=').append(one[1]).append('|');
        return out.toString();
    }

    private static List<Shop.Product> list(Phone p) {
        return Shop.products(p.h.tasks.of(0), USUAL);
    }

    private static Shop.Product get(Phone p, String name) {
        for (Shop.Product o : list(p)) if (o.key.equals(Shop.key(name))) return o;
        return null;
    }

    private static String all(Phone p) {
        StringBuilder s = new StringBuilder();
        for (Shop.Product o : list(p)) s.append(o.name).append(o.needed).append(o.amount).append(o.section).append(Arrays.toString(o.days)).append('\n');
        return s.toString();
    }

    private static Shop.Product bought(int... days) {
        Shop.Product p = new Shop.Product("p" + days.length);
        p.days = days;
        return p;
    }

    private static void words() {
        for (String[] same : new String[][]{{"limón", "Limones "}, {"tomate", "TOMATES"}, {"egg", "eggs"}, {"apple", "apples"}, {"gas", "Gas"}, {"Yogur", "yogures"}, {"leche  entera", "Leche entera."}})
            check(Shop.key(same[0]).equals(Shop.key(same[1])), "the same thing: " + same[1]);
        check(!Shop.key("pan").equals(Shop.key("pera")) && Shop.key(" ¿? ").isEmpty(), "and not the same");
        check(read("2 kg de tomates, leche x3").equals("tomates=2 kg|leche=3|"), "how much, before or after");
        check(read("1,5 kg patatas,pan\n12 huevos").equals("patatas=1,5 kg|pan=|huevos=12|"), "a comma may be a number");
        check(read("500g  arroz; 3x agua").equals("arroz=500g|agua=3|"), "as people write");
        check(read("7up").equals("7up=|") && read("2").equals("2=|") && read(" , ;").isEmpty(), "and what is no amount stays");
        for (String s : new String[]{"bring: leche, pan", "/bring [leche, pan]", "  Compra: leche, pan", "/compra leche, pan ", "/BRING: leche, pan", "/bring[leche, pan]"})
            check(Shop.asks(s) > 0 && read(Shop.asked(s)).equals("leche=|pan=|"), "goes to the list: " + s);
        for (String s : new String[]{"bring leche", "bringing: x", "no compra: x", "/bringer x", "", "/", ":", "compra", "http://bring: x"}) check(Shop.asks(s) == 0, "is only a message: " + s);
        check(Shop.asks("/bring") == 6 && Shop.asked("/bring").isEmpty() && Shop.asked("bring: []").isEmpty(), "only the word");
        for (int n = 0; n < 3000; n++) {
            StringBuilder s = new StringBuilder();
            for (int k = TribeTest.luck.nextInt(12); k > 0; k--) s.append(" ,.xk2gé".charAt(TribeTest.luck.nextInt(8)));
            for (String[] one : Shop.read(s.toString())) if (one[0].isEmpty()) throw new AssertionError("'" + s + "'");
        }
        check(true, "whatever is written");
    }

    private static void guesses() {
        check(bought(100, 107, 114, 121).every() == 7 && bought(100, 107).every() == 0, "every week, once it has been seen three times");
        check(!bought(100, 107, 114).due(118) && bought(100, 107, 114).due(120) && bought(100, 107, 114).due(125), "it is running out");
        check(!bought(100, 107, 114).due(300), "nobody misses it any more");
        check(bought(100, 107, 114, 150, 157).every() == 7, "one long holiday changes nothing");
        Shop.Product often = bought(1, 2, 3, 4, 150), week = bought(186, 193, 200), here = bought(207);
        check(Shop.guess(Arrays.asList(often, here, week), 207, 5).equals(Arrays.asList(week, often)), "first what runs out, then what we buy most, and not what was bought today");
        List<Shop.Product> had = new ArrayList<>();
        Shop.Product oat = new Shop.Product(Shop.key("Leche de avena"));
        oat.name = "Leche de avena";
        had.add(oat);
        check(Shop.complete(had, USUAL, "lé", 5).equals(Arrays.asList("Leche de avena", "leche")), "what we have bought goes before what others buy");
        check(Shop.complete(had, USUAL, "pan, 2 kg to", 5).equals(Collections.singletonList("tomates")), "the last of several");
        check(Shop.complete(had, USUAL, "oliva", 5).equals(Collections.singletonList("aceite de oliva")) && Shop.complete(had, USUAL, "pan, ", 5).isEmpty(), "also in the middle");
    }

    static void run() throws Exception {
        words();
        guesses();
        TribeTest.air.clear();
        TribeTest.plans.clear();
        Phone ana = new Phone("Ana", null, 0), ben = TribeTest.join(ana, "Ben", 1, 0);
        pass(300_000);
        for (Phone p : new Phone[]{ana, ben}) p.can = Collections.emptySet();
        ana.h.tasks.need(Hearth.nobody(), "2 leche, papel de cocina");
        ben.h.tasks.need(Hearth.nobody(), "Leches, taladro, arroz integral");
        for (Phone p : new Phone[]{ana, ben}) p.can = null;
        pass(600_000);
        check(all(ana).equals(all(ben)) && list(ana).size() == 4, "written twice without coverage, it is there once");
        check(get(ben, "leche").amount.equals("2") && get(ben, "arroz integral").section == 5 && get(ben, "taladro").section == Shop.OTHER, "how much, and where it is");
        int today = 20_000;
        for (int day = 0; day < 4; day++, today += 7) {
            (day % 2 == 0 ? ana : ben).h.tasks.bought(get(day % 2 == 0 ? ana : ben, "leche"), true, today);
            pass(600_000);
            check(!get(ana, "leche").needed && !get(ben, "leche").needed, "bought by one, bought for all");
            if (day < 3) ben.h.tasks.need(Hearth.nobody(), "leche");
            pass(600_000);
        }
        check(get(ana, "leche").every() == 7 && get(ana, "leche").amount.isEmpty() && Shop.guess(list(ana), today, 3).get(0).name.toLowerCase().startsWith("leche"), "it knows that it is time for milk");
        ana.h.tasks.bought(get(ana, "taladro"), true, today);
        ana.h.tasks.bought(get(ana, "taladro"), false, today);
        check(get(ana, "taladro").needed && get(ana, "taladro").days.length == 0, "ticked by mistake");
        Phone eva = TribeTest.join(ana, "Eva", 2, 0);
        pass(600_000);
        check(list(eva).isEmpty(), "Eva does not know what was bought before she came");
        ana.h.tasks.need(Hearth.nobody(), "leche");
        pass(900_000);
        check(get(eva, "leche") != null && get(eva, "leche").needed && get(eva, "leche").every() == 7 && list(ana).stream().filter(p -> p.key.equals("leche")).findFirst().get().all.size() == 1, "but as soon as it is needed again, she does");
        check(ana.h.tasks.mine(ana.h.tasks.of(0)) == 0, "and it is nobody's task");
        Task t = get(ana, "leche").all.get(0);
        for (byte[] bad : new byte[][]{{1, 2, 3}, Shop.days(new int[]{5, 5}), Shop.days(new int[]{-1}), Shop.days(new int[]{1 << 30}), new byte[4 * Shop.KEEP + 4]}) check(!t.sane(Task.BOUGHT, bad), "no such days");
        check(!t.sane(Task.SHOP, new byte[]{Shop.OTHER + 1}) && !t.sane(Task.SHOP, new byte[]{-1}) && !t.sane(Task.AMOUNT, new byte[Task.MUCH + 1]), "nor sections, nor amounts");
    }
}
