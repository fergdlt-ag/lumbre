package app.lumbre;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static app.lumbre.CoreTest.check;

/** The animals grow with what two people say to each other, and only with that. */
final class BondTest {
    private static final long DAY = Keys.DAY, NOW = 20_000 * DAY + DAY / 2;
    private static final int ME = 1, ANA = 2, BEN = 3;

    private static Item said(int kind, int by, double ago, int... to) {
        Item i = new Item();
        i.kind = kind;
        i.author = by;
        i.time = NOW - (long) (ago * DAY);
        i.list = to;
        i.length = 50;
        return i;
    }

    private static Bond ana(int me, List<Item> all) {
        Bond b = Bond.of(me, all, NOW).get(me == ME ? ANA : ME);
        return b == null ? new Bond() : b;
    }

    /** Both speak once a day, every so many days. */
    private static List<Item> talks(int days, double every, double since) {
        List<Item> all = new ArrayList<>();
        for (int n = 0; n < days; n++) for (int by : new int[]{ME, ANA}) all.add(said(Item.VOICE, by, since + n * every, ME, ANA));
        return all;
    }

    static void run() {
        check(ana(ME, Collections.emptyList()).size == Bond.SMALL && ana(ME, Collections.emptyList()).hunger == Bond.FED, "somebody new has a small animal, and it is not hungry yet");
        check(ana(ME, talks(4, 1, 0)).size == Bond.SMALL && ana(ME, talks(5, 1, 0)).size == Bond.MEDIUM, "it grows in some days");
        check(ana(ME, talks(24, 1, 0)).size == Bond.MEDIUM && ana(ME, talks(25, 1, 0)).size == Bond.LARGE, "and is large in some weeks");
        check(ana(ME, talks(25, 1, 300)).size == Bond.LARGE && ana(ME, talks(25, 1, 300)).hunger == Bond.STARVING, "it does not shrink, however hungry");
        List<Item> all = talks(12, 1, 1.5);
        check(ana(ANA, all).size == ana(ME, all).size && ana(ANA, all).hunger == ana(ME, all).hunger, "both see the same");

        List<Item> spam = new ArrayList<>();
        for (int n = 0; n < 1000; n++) for (int by : new int[]{ME, ANA}) spam.add(said(Item.TEXT, by, .001, ME, ANA));
        check(ana(ME, spam).size == Bond.SMALL, "a thousand messages in a day are no more than a good talk");
        List<Item> alone = new ArrayList<>();
        for (int n = 0; n < 100; n++) alone.add(said(Item.VOICE, ANA, n, ME, ANA));
        check(ana(ME, alone).size == Bond.SMALL, "one alone does not make it grow");

        check(ana(ME, talks(8, 1, 1.5)).hunger == Bond.FED && ana(ME, talks(8, 1, 3)).hunger == Bond.HUNGRY && ana(ME, talks(8, 1, 7)).hunger == Bond.STARVING, "who talks every day misses it soon");
        check(ana(ME, talks(8, 14, 20)).hunger == Bond.FED && ana(ME, talks(8, 14, 30)).hunger == Bond.HUNGRY && ana(ME, talks(8, 14, 75)).hunger == Bond.STARVING, "and who talks every two weeks does not");
        all = talks(8, 1, 7);
        all.add(said(Item.TEXT, ANA, 0, ME, ANA));
        check(ana(ME, all).hunger == Bond.FED, "one word, and it has eaten");

        all = new ArrayList<>();
        for (int n = 0; n < 60; n++) all.add(said(Item.VOICE, BEN, n, ME, ANA, BEN));
        check(!Bond.of(ME, all, NOW).containsKey(ANA), "what Ben says does not feed Ana's");
        all = talks(30, 1, -40);
        for (Item i : talks(30, 1, 0)) {
            i.kind = Item.DELETED;
            all.add(i);
        }
        Item slip = said(Item.VOICE, ANA, 0, ME, ANA);
        slip.length = 2;
        all.add(slip);
        check(!Bond.of(ME, all, NOW).containsKey(ANA), "nor what is deleted, what a wrong clock says, or a button touched by mistake");
        List<Item> few = talks(4, 1, 0), many = new ArrayList<>();
        for (int n = 0; n < 8; n++) for (int by : new int[]{ME, ANA}) many.add(said(Item.VOICE, by, n, ME, ANA, BEN));
        check(ana(ME, few).size == Bond.SMALL && ana(ME, many).size == Bond.SMALL, "to several it feeds half");
    }
}
