package app.lumbre;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static app.lumbre.CoreTest.check;

/** What there is on the mountain, how far and which way. */
final class SpotTest {
    static void run() {
        check(Spot.kind("Montaña", "Peñalara") == Spot.PEAK && Spot.kind("Alpiner Gipfel", "Eiger") == Spot.PEAK, "peaks");
        check(Spot.kind("Paso de montaña", "Collado Alto") == Spot.PASS && Spot.kind("Pass", "Grosse Scheidegg") == Spot.PASS, "passes are not peaks");
        check(Spot.kind("Hidrónimo puntual", "Fuente del Cura") == Spot.WATER && Spot.kind("Hidrónimo puntual", "Font de Ferro") == Spot.WATER
                && Spot.kind("Hidrónimo puntual", "Lizarriturri") == Spot.WATER && Spot.kind("Hidrónimo puntual", "Pozo Negro") == -1 && Spot.kind("Hidrónimo puntual", "Cascada del Purgatorio") == -1, "water, but not a well");
        check(Spot.kind("Edificación", "Refugio Zabala") == Spot.HUT && Spot.kind("Edificación", "Refugi de Colomina") == Spot.HUT && Spot.kind("Gebaeude", "Schreckhornhütte SAC") == Spot.HUT
                && Spot.kind("Gebaeude", "Cabane du Trient") == Spot.HUT, "huts, in every language");
        check(Spot.kind("Edificación", "Casa de la Horca") == -1 && Spot.kind("Paraje", "El Refugio") == -1 && Spot.kind("", "") == -1, "a house is no hut, nor is a field with that name");

        int[] here = {40_850_000, -3_950_000};
        check(Math.abs(Spot.metres(here, new int[]{40_860_000, -3_950_000}) - 1112) < 2 && Math.abs(Spot.metres(here, new int[]{40_850_000, -3_940_000}) - 841) < 2, "how far");
        check(Spot.way(here, new int[]{40_860_000, -3_950_000}) < .01 && Math.abs(Spot.way(here, new int[]{40_850_000, -3_940_000}) - 90) < .01
                && Math.abs(Spot.way(here, new int[]{40_840_000, -3_950_000}) - 180) < .01 && Math.abs(Spot.way(here, new int[]{40_850_000, -3_960_000}) - 270) < .01, "which way");

        List<Spot> all = new ArrayList<>();
        Spot.add(all, new Spot(Spot.WATER, "Fuente Fría", 40_852_500, -3_950_000));
        Spot.add(all, new Spot(Spot.WATER, "fuente fria", 40_853_000, -3_950_000));
        Spot.add(all, new Spot(Spot.PEAK, "Peñalara", 40_851_000, -3_950_000));
        Spot.add(all, new Spot(Spot.PEAK, "", 40_851_000, -3_950_000));
        Spot.add(all, new Spot(-1, "nothing", 40_851_000, -3_950_000));
        Spot.add(all, new Spot(Spot.HUT, "far", 40_950_000, -3_950_000));
        check(all.size() == 3, "each once, and with a name");
        List<Spot> near = Spot.near(all, here, Spot.CLOSE);
        check(near.size() == 2 && near.get(0).kind == Spot.PEAK, "what is close, the nearest first");
        List<Spot> one = Spot.near(all, all.get(1).at(), 1);
        check(one.size() == 1 && one.removeIf(s -> true) && one.isEmpty(), "whoever asks may take out what was said already, also the only one");
        check(Spot.millionths(-3.9500004) == -3_950_000 && Spot.millionths(40.8500006) == 40_850_001 && Spot.millionths(Double.NaN) == 0
                && !Route.real(Spot.millionths(1e300), 0), "a gazetteer may write nonsense, and nothing breaks");
        List<Spot> again = Spot.unpack(Spot.pack(all));
        check(again.size() == 3 && again.get(1).name.equals("Peñalara") && again.get(2).id().equals(all.get(2).id()) && Spot.unpack(new byte[0]).isEmpty(), "kept and read again");

        List<Long> cells = Spot.cells(Collections.singletonList(here), 0, 9);
        double[] b = Spot.box(cells.get(0));
        check(cells.size() == 1 && b[0] < -3.95 && b[2] > -3.95 && b[1] < 40.85 && b[3] > 40.85 && b[2] - b[0] < .2, "the square where we are");
        check(Spot.cells(Arrays.asList(new int[]{43_000_000, -8_000_000}, new int[]{36_000_000, 0}), 30_000, 9).size() == 9, "never a whole country");
        check(Spot.cells(Collections.singletonList(here), 1500, 9).contains(cells.get(0)), "and what is next to it");
    }
}
