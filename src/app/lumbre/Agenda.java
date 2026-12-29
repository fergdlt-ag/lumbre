package app.lumbre;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Everything one has, of all tribes and people together. What was written in several places is shown once.
 * Only here, on this screen: no tribe gets to know that there is another one.
 */
final class Agenda {
    /** One line: the same thing, in every place where it stands. */
    static final class Row {
        final List<Task> all = new ArrayList<>();
        final List<Integer> tribes = new ArrayList<>(); // of each of them

        Row(Task t, int tribe) {
            add(t, tribe);
        }

        private void add(Task t, int tribe) {
            all.add(t);
            tribes.add(tribe);
        }

        Task first() {
            return all.get(0);
        }

        boolean done() {
            for (Task t : all) if (!t.done()) return false;
            return true;
        }

        /** The same words at the same time. Without a day we cannot know: to call somebody may be another thing here and there. Twice in one place is meant so. */
        private boolean same(Task t, int tribe) {
            Task f = first();
            if (t.day() == 0 || t.day() != f.day() || t.hour() != f.hour() || t.event() != f.event() || !key(t).equals(key(f))) return false;
            for (int i = 0; i < all.size(); i++) if (tribes.get(i) == tribe && all.get(i).circle() == t.circle()) return false;
            return true;
        }
    }

    private static String key(Task t) {
        return t.text().trim().replaceAll(" +", " ").toLowerCase(Locale.ROOT);
    }

    /** What there is in each tribe, in one list: first what has a day, in order. Without what is to be bought, and without what only costs. */
    static List<Row> of(List<List<Task>> tribes) {
        java.util.Map<String, List<Row>> known = new java.util.HashMap<>();
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < tribes.size(); i++) for (Task t : tribes.get(i)) {
            if (t.text().isEmpty() || t.shop()) continue;
            List<Row> like = known.computeIfAbsent(t.day() + key(t), x -> new ArrayList<>());
            Row row = null;
            for (Row r : like) if (row == null && r.same(t, i)) row = r;
            if (row != null) row.add(t, i);
            else {
                like.add(row = new Row(t, i));
                out.add(row);
            }
        }
        out.sort((a, b) -> Tasks.sooner(a.first(), b.first()));
        return out;
    }
}
