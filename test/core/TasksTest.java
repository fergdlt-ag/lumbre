package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import static app.lumbre.CoreTest.check;
import static app.lumbre.TribeTest.Phone;
import static app.lumbre.TribeTest.pass;
import static app.lumbre.TribeTest.to;

/** Lists that several people change at once, and who pays whom afterwards. */
final class TasksTest {
    /** All that a phone says about a conversation. It has to be the same on every one. */
    private static String all(Phone p, long circle) {
        StringBuilder s = new StringBuilder();
        for (Task t : p.h.tasks.of(circle)) {
            s.append(t.id);
            for (Task.Field f : t.fields) s.append(f == null ? "-" : Arrays.toString(f.value) + f.by + "@" + f.time).append(' ');
            s.append('\n');
        }
        return s.toString() + money(p, circle);
    }

    private static String money(Phone p, long circle) {
        StringBuilder s = new StringBuilder();
        for (Tasks.Account a : p.h.tasks.accounts(circle)) s.append(a.balances).append(a.payments.size());
        return s.toString();
    }

    /** The latest of the accounts. */
    private static Tasks.Account last(Phone p) {
        List<Tasks.Account> all = p.h.tasks.accounts(0);
        return all.get(all.size() - 1);
    }

    private static Task add(Phone p, String text, Set<Integer> to) {
        Task t = p.h.tasks.add(to);
        p.h.tasks.write(t, Task.TEXT, Tasks.text(text));
        return t;
    }

    private static Task get(Phone p, Task t) {
        for (Task o : p.h.tasks.of(t.circle())) if (o.id == t.id) return o;
        return null;
    }

    static void run() throws Exception {
        TribeTest.air.clear();
        TribeTest.plans.clear();
        Phone ana = new Phone("Ana", null, 0), ben = TribeTest.join(ana, "Ben", 1, 0), eva = TribeTest.join(ana, "Eva", 2, 0);
        pass(600_000);
        Task bread = add(ana, "pan", Hearth.nobody());
        ana.h.tasks.write(bread, Task.WHO, Task.number(ben.h.me));
        ana.h.tasks.write(bread, Task.DAY, Task.number(2027_01_31));
        pass(600_000);
        check(get(ben, bread) != null && get(ben, bread).text().equals("pan") && get(ben, bread).day() == 2027_01_31 && ben.h.tasks.mine(ben.h.tasks.of(0)) == 1, "Ben sees what there is to do, and that it is for him");
        check(ben.news.contains("asked pan") && !eva.news.contains("asked pan"), "and he is told, and nobody else");
        CoreTest.without("SUN", () -> ben.h.tasks.hear(28, ben.h.tribe.get(ana.h.me), java.nio.ByteBuffer.allocate(Note.INSIDE - 1))); // "what I have, in short"

        // The three of them write in the same task without hearing each other.
        for (Phone p : new Phone[]{ana, ben, eva}) p.can = Collections.emptySet();
        ana.h.tasks.write(bread, Task.TEXT, Tasks.text("pan y leche"));
        pass(5000);
        eva.h.tasks.write(get(eva, bread), Task.TEXT, Tasks.text("pan integral"));
        ben.h.tasks.write(get(ben, bread), Task.DONE, Task.flag(true));
        ben.h.tasks.write(get(ben, bread), Task.COST, Task.cost(3_50, ben.h.me, to(ana, ben, eva)));
        for (Phone p : new Phone[]{ana, ben, eva}) p.can = null;
        pass(600_000);
        check(all(ana, 0).equals(all(ben, 0)) && all(ana, 0).equals(all(eva, 0)), "written apart, it is the same everywhere afterwards");
        check(get(ana, bread).text().equals("pan integral") && get(ana, bread).done() && get(ana, bread).cost().cents == 3_50, "nothing is lost, and of two texts the later one stays");
        Map<Integer, Long> money = last(eva).balances;
        check(money.get(ben.h.me) == 2_33 || money.get(ben.h.me) == 2_34, "Ben gets back what he paid for the others");

        // Only for two.
        Task gift = add(ana, "regalo para Eva", to(ben));
        pass(600_000);
        check(get(ben, gift) != null && eva.h.tasks.of(gift.circle()).isEmpty() && get(ben, gift).circle() == ben.h.circle(to(ana)), "what is planned in private stays there");

        // Two who pay together, written twice at once.
        for (Phone p : new Phone[]{ana, ben}) p.can = Collections.emptySet();
        Task one = ana.h.tasks.add(Hearth.nobody()), two = ben.h.tasks.add(Hearth.nobody());
        ana.h.tasks.write(one, Task.PURSE, Task.purse(ana.h.me, true, to(ana, eva)));
        pass(3000);
        ben.h.tasks.write(two, Task.PURSE, Task.purse(ben.h.me, false, to(ben, eva)));
        for (Phone p : new Phone[]{ana, ben}) p.can = null;
        pass(600_000);
        check(all(ana, 0).equals(all(ben, 0)) && Tasks.purses(ben.h.tasks.of(0), bread.list).size() == 1, "nobody pays with two, and it is the same purse everywhere");
        check(last(ben).balances.get(ben.h.me) == 1_75, "two who pay together count like one");
        List<Costs.Payment> pay = last(ben).payments;
        check(pay.size() == 1 && pay.get(0).from == ana.h.me && pay.get(0).cents == 1_75, "and one of them pays");
        Task paid = ana.h.tasks.add(Hearth.nobody());
        ana.h.tasks.write(paid, Task.PAID, Task.paid(pay.get(0).from, pay.get(0).to, pay.get(0).cents));
        pass(600_000);
        check(last(eva).payments.isEmpty(), "once it is paid, nobody owes anything");

        // Thrown away, and at the same time changed.
        ben.can = Collections.emptySet();
        eva.h.tasks.write(get(eva, bread), Task.DROP, Task.flag(true));
        pass(5000);
        ben.h.tasks.write(get(ben, bread), Task.TEXT, Tasks.text("todavía"));
        ben.can = null;
        pass(600_000);
        check(get(ana, bread) == null && get(ben, bread) == null && get(eva, bread) == null, "what is thrown away does not come back");

        // Somebody new, a restart, and a new phone.
        Phone leo = TribeTest.join(ana, "Leo", 3, 0);
        pass(600_000);
        check(leo.h.tasks.of(0).isEmpty(), "whoever comes later does not see the old lists");
        Task walk = add(leo, "paseo", Hearth.nobody());
        Task old = add(eva, "de Eva", Hearth.nobody());
        pass(600_000);
        check(get(ana, walk) != null && get(leo, old) != null, "but does see the new ones");
        ben.h.tasks.write(add(ben, "gasolina", Hearth.nobody()), Task.COST, Task.cost(30_00, ben.h.me, to(ana, ben, eva, leo)));
        pass(600_000);
        check(money(leo, 0).equals("{" + last(ana).balances.toString().substring(1) + last(ana).payments.size()) && last(leo).balances.get(leo.h.me) == -10_00, "and knows who pays together, so that all see the same sums");
        String before = all(ben, 0);
        ben.restart();
        check(all(ben, 0).equals(before), "it survives a restart");
        String evas = all(eva, 0);
        eva.on = false;
        int number = eva.h.me;
        TribeTest.air.remove(eva);
        Phone eva2 = TribeTest.join(ana, "Eva", 2, number);
        pass(600_000);
        check(get(eva2, walk) == null, "nothing from Leo until he says that it is her");
        for (Phone p : new Phone[]{ben, leo}) p.h.confirm(number, true);
        pass(900_000);
        check(all(eva2, 0).equals(evas) && get(eva2, old).text().equals("de Eva"), "a new phone gets it all back, also what she wrote herself");

        Task gone = new Task(1, true, walk.list);
        gone.write(Task.DROP, new Task.Field(Task.flag(true), 5, 1));
        check(!gone.write(Task.TEXT, new Task.Field(Tasks.text("otra vez"), 9, 1)) && gone.text().isEmpty(), "nothing is kept of what was thrown away");

        // Lies.
        ByteBuffer b = ByteBuffer.allocate(Note.INSIDE - 1).putLong(walk.id).put((byte) 1).put((byte) walk.list.length);
        for (int p : walk.list) b.putInt(p);
        ByteBuffer lie = (ByteBuffer) ByteBuffer.wrap(b.array()).position(b.position());
        lie.put((byte) Task.TEXT).putLong(TribeTest.now).putInt(leo.h.me).put((byte) 3).put("lie".getBytes());
        ben.h.post(ana.h.peers.me, Hearth.inside(23, lie.array()), 0, false);
        lie = (ByteBuffer) ByteBuffer.wrap(b.array().clone()).position(b.position());
        lie.put((byte) Task.TEXT).putLong(TribeTest.now + 3_600_000).putInt(ben.h.me).put((byte) 3).put("lie".getBytes());
        ben.h.post(ana.h.peers.me, Hearth.inside(23, lie.array()), 0, false);
        pass(600_000);
        check(get(ana, walk).text().equals("paseo"), "nobody can write in the name of others, nor from tomorrow");
        Random luck = TribeTest.luck;
        for (int n = 0; n < 3000; n++) {
            byte[] junk = Keys.random(Note.INSIDE - 1);
            if (n % 2 == 0) System.arraycopy(b.array(), 0, junk, 0, b.position());
            synchronized (ana.h) {
                ana.h.tasks.hear(23, ana.h.tribe.get(ben.h.me), ByteBuffer.wrap(junk));
            }
        }
        ana.h.tasks.accounts(0);
        ana.restart();
        ana.h.tasks.of(0);
        check(true, "rubbish does no harm");
        for (int day : new int[]{0, 2027_02_29, 2027_13_01, 2027_00_10, 2027_04_31, 1999_01_01, -5}) check(!Task.day(day), "no such day " + day);
        check(Task.day(2028_02_29), "a leap day");
        chaos(new Phone[]{ben, leo, eva2}, luck);
        lost();
        together();
    }

    private static Task made(Phone p, Set<Integer> to, String text, int day, int hour, boolean event) {
        Task t = add(p, text, to);
        p.h.tasks.write(t, Task.DAY, Task.number(day));
        p.h.tasks.write(t, Task.HOUR, Task.hour(hour));
        if (event) p.h.tasks.write(t, Task.EVENT, Task.flag(true));
        return t;
    }

    /** Everything on one page, and nothing twice. */
    private static void together() throws Exception {
        TribeTest.air.clear();
        TribeTest.plans.clear();
        Phone ana = new Phone("Ana", null, 0), ben = TribeTest.join(ana, "Ben", 1, 0), hike = new Phone("Ana", null, 0);
        pass(600_000);
        Task lunch = made(ana, Hearth.nobody(), "Comida en casa", 2027_01_02, 14 * 60, true);
        made(ana, to(ben), "comida  en casa", 2027_01_02, 14 * 60, true);
        made(hike, Hearth.nobody(), "comida en casa ", 2027_01_02, 14 * 60, true);
        made(hike, Hearth.nobody(), "Comida en casa", 2027_01_02, 15 * 60, true); // at another hour
        made(hike, Hearth.nobody(), "Comida en casa", 2027_01_02, 14 * 60, false); // to be done
        made(hike, Hearth.nobody(), "Pasear", 2027_01_02, -1, true);
        made(hike, Hearth.nobody(), "Pasear", 2027_01_02, -1, true); // twice in one place
        made(ana, Hearth.nobody(), "Cena", 2027_01_02, 20 * 60, true);
        made(hike, Hearth.nobody(), "Cena", 2027_01_02, 21 * 60, true);
        add(ana, "llamar", Hearth.nobody());
        add(hike, "llamar", Hearth.nobody());
        ana.h.tasks.need(Hearth.nobody(), "pan");
        List<Agenda.Row> all = Agenda.of(Arrays.asList(ana.h.tasks.everything(), hike.h.tasks.everything()));
        StringBuilder s = new StringBuilder();
        for (Agenda.Row r : all) s.append(r.first().text().trim()).append(r.first().hour()).append('x').append(r.all.size()).append(r.tribes).append(' ');
        check(s.toString().equals("Pasear-1x1[1] Pasear-1x1[1] Comida en casa840x3[0, 0, 1] Comida en casa840x1[1] Comida en casa900x1[1] Cena1200x1[0] Cena1260x1[1] llamar-1x1[0] llamar-1x1[1] ")
                || s.toString().equals("Pasear-1x1[1] Pasear-1x1[1] comida  en casa840x3[0, 0, 1] Comida en casa840x1[1] Comida en casa900x1[1] Cena1200x1[0] Cena1260x1[1] llamar-1x1[0] llamar-1x1[1] "), "one line for what is the same, in order: " + s);
        Agenda.Row row = null;
        for (Agenda.Row r : Agenda.of(Arrays.asList(java.util.Collections.singletonList(lunch), java.util.Collections.singletonList(lunch.copy())))) row = r;
        check(row.all.size() == 2 && !row.done(), "in two tribes, once");
        row.all.get(0).write(Task.DONE, new Task.Field(Task.flag(true), TribeTest.now, 1));
        check(row.all.get(0) == lunch && !row.done(), "done only when it is done everywhere");

        // Somebody comes later.
        pass(600_000);
        check(!ana.h.tasks.narrow(get(ana, lunch)), "everybody sees it");
        Phone leo = TribeTest.join(ana, "Leo", 3, 0);
        pass(600_000);
        check(leo.h.tasks.of(0).isEmpty() && ana.h.tasks.narrow(get(ana, lunch)), "Leo does not see it");
        check(!ben.h.tasks.narrow(get(ben, lunch)), "and that is not for Ben to decide");
        ben.h.tasks.widen(get(ben, lunch));
        pass(600_000);
        check(leo.h.tasks.of(0).isEmpty(), "whatever his phone tries");
        ana.h.tasks.widen(get(ana, lunch));
        pass(600_000);
        List<Task> leos = leo.h.tasks.of(0);
        check(leos.size() == 1 && leos.get(0).event() && leos.get(0).day() == 2027_01_02 && leos.get(0).hour() == 14 * 60 && leos.get(0).text().equals("Comida en casa"), "Ana wants him to come");
        check(get(ana, lunch) == null && get(ben, lunch) == null && ben.h.tasks.of(0).stream().filter(t -> t.text().equals("Comida en casa")).count() == 1, "and it stands there once");
    }

    /** As if an envelope had never arrived. */
    private static void lose(Phone p, Task t) throws Exception {
        java.lang.reflect.Field all = Tasks.class.getDeclaredField("tasks");
        all.setAccessible(true);
        synchronized (p.h) {
            check(((Map<?, ?>) all.get(p.h.tasks)).remove(t.id) != null, "it had it");
        }
    }

    /** What is lost comes back, also when whoever wrote it is not there. */
    private static void lost() throws Exception {
        TribeTest.air.clear();
        TribeTest.plans.clear();
        Phone ana = new Phone("Ana", null, 0), ben = TribeTest.join(ana, "Ben", 1, 0), eva = TribeTest.join(ana, "Eva", 2, 0);
        pass(600_000);
        Task party = add(ana, "cumpleaños", Hearth.nobody()), secret = add(ana, "regalo", to(ben));
        ana.h.tasks.write(party, Task.EVENT, Task.flag(true));
        ana.h.tasks.write(party, Task.DAY, Task.number(2027_01_31));
        ana.h.tasks.write(party, Task.HOUR, Task.hour(17 * 60 + 30));
        pass(3 * 3_600_000L);
        check(get(eva, party).event() && get(eva, party).hour() == 17 * 60 + 30 && get(eva, party).day() == 2027_01_31, "an event with its hour");
        check(get(ana, secret).hour() == -1 && !get(ana, secret).event(), "and a task without");
        lose(ben, party);
        pass(Keys.DAY + 3_600_000L);
        check(all(ben, 0).equals(all(ana, 0)) && get(ben, party).lent() == 0, "whoever wrote it notices that it is missing, and says it again");

        ana.on = false;
        lose(eva, party);
        pass(Keys.DAY + 3_600_000L);
        check(all(eva, 0).equals(all(ben, 0)) && get(eva, party).text().equals("cumpleaños"), "without Ana, Ben gives it");
        check(get(eva, party).lent() == ben.h.me && get(ben, party).lent() == 0, "and it says that it is from Ben");
        check(eva.h.tasks.of(ana.h.circle(to(ben))).isEmpty() && eva.h.tasks.of(secret.circle()).isEmpty(), "what was not for Eva is not given to her");
        for (Phone p : new Phone[]{ana, ben}) for (Task.Field f : get(p, secret).fields) check(f == null || !f.told.contains(eva.h.me), "nor even sent");
        eva.restart();
        check(get(eva, party).lent() == ben.h.me, "also after a restart");
        ana.on = true;
        pass(Keys.DAY + 3_600_000L);
        check(get(eva, party).lent() == 0 && all(eva, 0).equals(all(ana, 0)), "until Ana says it herself");

        // Lent, but not everything.
        ByteBuffer b = ByteBuffer.allocate(Note.INSIDE - 1).putLong(party.id).put((byte) 1).put((byte) party.list.length);
        for (int p : party.list) b.putInt(p);
        int at = b.position();
        for (int by : new int[]{ana.h.me, 12345}) {
            ((ByteBuffer) b.position(at)).put((byte) Task.TEXT).putLong(TribeTest.now).putInt(by).put((byte) 3).put("lie".getBytes());
            ben.h.post(ana.h.peers.me, Hearth.inside(29, b.array().clone()), 0, false);
        }
        pass(600_000);
        check(get(ana, party).text().equals("cumpleaños"), "nobody tells us what we wrote ourselves, nor what a stranger did");
        for (Phone p : new Phone[]{ana, ben, eva}) p.said.clear();
        long notes = 0;
        pass(4 * Keys.DAY);
        for (Phone p : new Phone[]{ana, ben, eva}) notes += p.said.getOrDefault(Packet.NOTE, 0);
        check(notes > 0 && notes < 3 * 2 * 4 * 3, "when nothing is missing it costs an envelope a day: " + notes);
        for (int minutes : new int[]{-5, 24 * 60}) check(!party.sane(Task.HOUR, ByteBuffer.allocate(2).putShort((short) minutes).array()), "no such hour");
        check(!party.sane(Task.EVENT, new byte[]{0}) && party.sane(Task.EVENT, new byte[0]), "an event, or not");
    }

    /** Whatever they do, in whatever order it arrives, in the end all of them see the same, and the money adds up. */
    private static void chaos(Phone[] all, Random luck) {
        long circle = all[0].h.circle(to(all));
        for (int step = 0; step < 120; step++) {
            Phone p = all[luck.nextInt(all.length)];
            p.can = luck.nextInt(3) == 0 ? Collections.emptySet() : null;
            List<Task> have = p.h.tasks.of(circle);
            Task t = have.isEmpty() || luck.nextInt(3) == 0 ? p.h.tasks.add(to(all)) : have.get(luck.nextInt(have.size()));
            List<Integer> who = new ArrayList<>();
            for (int one : t.list) who.add(one);
            int a = who.get(luck.nextInt(who.size())), c = who.get(luck.nextInt(who.size()));
            Set<Integer> some = new TreeSet<>(Arrays.asList(a, c));
            int what = luck.nextInt(12);
            if (what < 3) p.h.tasks.write(t, Task.TEXT, Tasks.text("t" + step));
            else if (what < 5) p.h.tasks.write(t, Task.WHO, Task.number(a));
            else if (what < 6) p.h.tasks.write(t, Task.DONE, Task.flag(luck.nextBoolean()));
            else if (what < 9) p.h.tasks.write(t, Task.COST, Task.cost(1 + luck.nextInt(10_000), a, some));
            else if (what < 10 && a != c) p.h.tasks.write(t, Task.PURSE, Task.purse(a, luck.nextBoolean(), some));
            else if (what < 11 && a != c) p.h.tasks.write(t, Task.PAID, Task.paid(a, c, 1 + luck.nextInt(500)));
            else if (luck.nextInt(3) == 0) p.h.tasks.write(t, Task.DROP, Task.flag(true));
            pass(luck.nextInt(8000));
        }
        for (Phone p : all) p.can = null;
        pass(600_000);
        for (Phone p : all) check(all(p, circle).equals(all(all[0], circle)) && !p.h.tasks.of(circle).isEmpty(), "after 120 changes in any order, the same on every phone");
        for (Tasks.Account a : all[0].h.tasks.accounts(circle)) {
            for (Costs.Payment p : a.payments) {
                a.balances.merge(p.from, p.cents, Long::sum);
                a.balances.merge(p.to, -p.cents, Long::sum);
            }
            check(a.balances.values().stream().allMatch(x -> x == 0), "and everybody ends up even");
        }
    }
}
