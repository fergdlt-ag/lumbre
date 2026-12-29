package app.lumbre;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup.LayoutParams;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Several tribes on one phone: the row over the fire, what we hear of each, coming into one more and leaving one. */
final class TribePages {
    private static final int ROW = 88;

    private final MainActivity a;
    private LinearLayout row;
    private FireView fire;
    private List<Integer> order = new ArrayList<>(); // as it was when the fire came to the screen: nothing moves under a finger
    private String drawn = "";
    private boolean passing;   // the one that we are about to light is for a trip
    private TribeMap map;

    TribePages(MainActivity a) {
        this.a = a;
    }

    /** Another screen takes our place. */
    void leave() {
        passing = false;
        map = null;
        row = null;
        fire = null;
        drawn = "";
    }

    /** Is the row there? */
    boolean shown() {
        return row != null;
    }

    private static List<Camp> all() {
        return Radio.on == null ? new ArrayList<>() : Radio.on.camps;
    }

    static boolean many() {
        return all().size() > 1;
    }

    /** Whoever has only one tribe never sees this. */
    void row(FrameLayout root, FireView fire) {
        if (!many()) return;
        this.fire = fire;
        fire.onPinch = this::map;
        List<Camp> now = new ArrayList<>(all());
        now.sort((x, y) -> rank(x) - rank(y)); // the pinned ones, those with news, and the rest as they came
        order.clear();
        for (Camp c : now) order.add(c.id);
        row = new LinearLayout(a);
        HorizontalScrollView along = new HorizontalScrollView(a);
        along.setHorizontalScrollBarEnabled(false);
        along.addView(row);
        FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, a.dp(ROW), Gravity.TOP);
        place.setMargins(a.dp(8), 0, a.dp(56), 0); // the button in the corner needs its place
        root.addView(along, place);
        along.setOnApplyWindowInsetsListener((v, i) -> {
            v.setTranslationY(a.dp(8) + i.getSystemWindowInsetTop());
            fire.head = a.dp(ROW + 8) + i.getSystemWindowInsetTop();
            fire.invalidate();
            return i;
        });
    }

    private static int rank(Camp c) {
        return c.pinned() ? 0 : c.hearth.fresh(true) > 0 ? 1 : 2;
    }

    void refresh() {
        Radio r = Radio.on;
        if (map != null && r != null) for (int i = 0; i < map.getChildCount(); i++) mark((Face) map.getChildAt(i), r);
        if (row == null || r == null) return;
        Map<Long, Object[]> alone = new TreeMap<>(); // who has something only for us, in a tribe that is not on the screen
        StringBuilder now = new StringBuilder();
        for (Camp c : r.camps) {
            now.append(c.id).append(c.name()).append(c == r.here).append(java.util.Arrays.toString(animals(c)));
            if (c != r.here) for (Tribe.Person p : c.hearth.others()) {
                int n = c.hearth.fresh(p.id);
                if (n > 0) alone.put(p.device, new Object[]{c, p});
            }
        }
        for (Object[] one : alone.values()) now.append(((Tribe.Person) one[1]).name).append(((Tribe.Person) one[1]).animal);
        if (!drawn.contentEquals(now)) {
            drawn = now.toString();
            row.removeAllViews();
            row.addView(mark("\u26f0", R.string.tribe_map, v -> map()));
            for (int id : order) {
                Camp c = r.camp(id);
                if (c == null) continue;
                Face f = new Face(a, c.name(), animals(c), c == r.here, v -> to(c));
                f.setOnLongClickListener(v -> {
                    settings(c);
                    return true;
                });
                f.setTag(c);
                row.addView(f);
            }
            for (Object[] one : alone.values()) {
                Camp c = (Camp) one[0];
                Tribe.Person p = (Tribe.Person) one[1];
                Face f = new Face(a, c.called(p.id), new int[]{p.animal}, false, v -> a.messages(c, p.id));
                f.setTag(new Object[]{c, p.id});
                row.addView(f);
            }
            row.addView(mark("+", R.string.add_tribe, v -> add()));
        }
        for (int i = 0; i < row.getChildCount(); i++) {
            Object tag = row.getChildAt(i).getTag();
            if (tag instanceof Camp) {
                mark((Face) row.getChildAt(i), r);
            } else if (tag instanceof Object[]) {
                Object[] one = (Object[]) tag;
                ((Face) row.getChildAt(i)).show(((Camp) one[0]).hearth.fresh((int) one[1]));
            }
        }
    }

    /** What waits there, whether we hear it, and whether somebody speaks. */
    private static void mark(Face f, Radio r) {
        Camp c = (Camp) f.getTag();
        Ear air = r.air();
        f.show(c.hearth.fresh(true));
        f.mark(r.listening && c.audible(), air != null && air.camp == c && !r.ours(air));
    }

    private View mark(String sign, int says, View.OnClickListener tap) {
        TextView t = a.words(says, 26, false);
        t.setText(sign);
        t.setGravity(Gravity.CENTER);
        t.setContentDescription(a.getString(says));
        t.setOnClickListener(tap);
        t.setLayoutParams(new LinearLayout.LayoutParams(a.dp(48), a.dp(66)));
        return t;
    }

    // ---------------------------------------------------------------- from further away

    /** All of them at once. To look at it changes nothing of what we hear. */
    void map() {
        if (!many()) return;
        a.leaveAll();
        List<Camp> all = new ArrayList<>(all());
        map = new TribeMap(a, i -> to(all.get(i)));
        SharedPreferences p = Vault.prefs(a);
        long since = p.getLong("talk.since", 0);
        float most = 1;
        float[] weights = new float[all.size()];
        List<Face> faces = new ArrayList<>();
        for (int i = 0; i < weights.length; i++) if (since > 0) most = Math.max(most, weights[i] = p.getInt("talk." + all.get(i).id, 0));
        for (int i = 0; i < weights.length; i++) {
            weights[i] /= most;
            Camp c = all.get(i);
            Face f = new Face(a, c.name(), animals(c), c == Radio.on.here, v -> to(c));
            f.setOnLongClickListener(v -> {
                settings(c);
                return true;
            });
            f.setTag(c);
            faces.add(f);
        }
        map.show(faces, weights);
        FrameLayout root = new FrameLayout(a);
        root.addView(map, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        LinearLayout over = new LinearLayout(a);
        over.setOrientation(LinearLayout.VERTICAL);
        over.setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(12));
        over.addView(new View(a), new LinearLayout.LayoutParams(0, 0, 1));
        TextView count = a.words(R.string.talk_count, 15, false);
        if (since > 0) count.setText(a.getString(R.string.talk_since, java.text.DateFormat.getDateInstance().format(new java.util.Date(since))));
        count.setMinHeight(a.dp(48));
        count.setGravity(Gravity.CENTER);
        count.setOnClickListener(v -> new AlertDialog.Builder(a).setMessage(since > 0 ? R.string.talk_stop : R.string.talk_help)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(since > 0 ? R.string.talk_erase : R.string.talk_begin, (d, w) -> {
                    if (since > 0) count(false);
                    else a.prove();
                }).show());
        over.addView(count);
        root.addView(over, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        a.overlayArrow(root);
        a.show(root, over);
        refresh();
    }

    boolean mapped() {
        return map != null;
    }

    /** Begins at nothing, and leaves nothing behind. It never leaves this phone. */
    void count(boolean yes) {
        SharedPreferences p = Vault.prefs(a);
        SharedPreferences.Editor e = p.edit();
        for (String k : p.getAll().keySet()) if (k.startsWith("talk.")) e.remove(k);
        if (yes) e.putLong("talk.since", System.currentTimeMillis());
        e.commit();
        map();
    }

    /** We have said something here. */
    void said() {
        SharedPreferences p = Vault.prefs(a);
        if (Radio.on == null || p.getLong("talk.since", 0) == 0) return;
        String k = "talk." + Radio.on.here.id;
        p.edit().putInt(k, p.getInt(k, 0) + 1).apply();
    }

    /** Two of its people. Nobody yet: a fire. */
    private static int[] animals(Camp c) {
        List<Tribe.Person> p = c.hearth.others();
        int[] all = new int[Math.min(2, p.size())];
        for (int i = 0; i < all.length; i++) all[i] = p.get(i).animal;
        return all;
    }

    void to(Camp c) {
        if (Radio.on == null) return;
        Radio.on.go(c);
        a.home();
    }

    /** What is heard now, in plain words. */
    String hears() {
        Radio r = Radio.on;
        List<String> names = new ArrayList<>();
        if (r != null && r.listening) for (Camp c : r.camps) if (c.audible()) names.add(c.name());
        return names.isEmpty() ? a.getString(R.string.resting) : a.getString(names.size() == 1 ? R.string.hear_only : R.string.hear_many, String.join(", ", names));
    }

    // ---------------------------------------------------------------- one tribe

    void settings(Camp c) {
        String[] says = {a.getString(R.string.ears_here), a.getString(R.string.ears_always), a.getString(R.string.ears_rest)};
        Map<String, Runnable> items = new LinkedHashMap<>();
        items.put(a.getString(R.string.ears_when) + "\n" + says[c.mode()], () -> new AlertDialog.Builder(a).setTitle(a.getString(R.string.ears_title, c.name()))
                .setSingleChoiceItems(says, c.mode(), (d, i) -> {
                    d.dismiss();
                    c.hear(i);
                }).setNegativeButton(android.R.string.cancel, null).show());
        items.put(a.getString(c.pinned() ? R.string.unpin : R.string.pin), () -> {
            c.pin(!c.pinned());
            a.home();
        });
        items.put(a.getString(R.string.plugins), () -> {
            if (Radio.on == null) return;
            Radio.on.go(c);
            if (Radio.on.here == c) a.plugins.page();
        });
        items.put(a.getString(R.string.tribe_name), () -> rename(c));
        items.put(a.getString(R.string.take), () -> a.take.ask(c, 0));
        items.put(a.getString(R.string.leave), () -> new AlertDialog.Builder(a).setMessage(a.getString(R.string.leave_one, c.name()))
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.leave, (x, y) -> drop(c)).show());
        a.menu(c.name() + (c.hearth.passing ? "\n" + a.getString(R.string.is_passing) : ""), items);
    }

    private void rename(Camp c) {
        EditText f = a.field(a.getString(R.string.tribe_name), c.name());
        new AlertDialog.Builder(a).setTitle(R.string.tribe_name).setView(f).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    if (!Packet.fit(f.getText().toString()).isEmpty()) c.call(Packet.fit(f.getText().toString()));
                    a.home();
                }).show();
    }

    /** One tribe leaves this phone. With the last one everything goes. */
    void drop(Camp c) {
        if (c != null && Radio.on != null && Radio.on.leave(c)) a.home();
        else a.startOver();
    }

    // ---------------------------------------------------------------- one more

    void add() {
        Map<String, Runnable> items = new LinkedHashMap<>();
        items.put(a.getString(R.string.join), a::scan);
        items.put(a.getString(R.string.light), () -> a.who(null));
        items.put(a.getString(R.string.light_passing), () -> {
            a.who(null);
            passing = true;
        });
        a.menu(a.getString(R.string.add_tribe), items);
    }

    /** While coming into one more: what we call it, and also the first, if it never needed a name. */
    EditText[] names(LinearLayout page) {
        EditText[] f = new EditText[2];
        if (all().isEmpty()) return f;
        page.addView(a.words(R.string.add_help, 16, false), a.wide(20));
        f[0] = a.field(a.getString(R.string.tribe_name), "");
        page.addView(f[0], a.wide(12));
        if (all().size() == 1 && all().get(0).nameless()) {
            f[1] = a.field(a.getString(R.string.tribe_first), "");
            page.addView(f[1], a.wide(12));
        }
        return f;
    }

    /** False if one of them is missing. */
    boolean named(EditText[] all) {
        for (EditText f : all) if (f != null && Packet.fit(f.getText().toString()).isEmpty()) {
            f.setError(a.getString(R.string.need_name));
            f.requestFocus();
            return false;
        }
        return true;
    }

    /** A place for it on this phone. We come in as somebody new, with keys of our own: nothing said in one tribe means anything in another. */
    void enter(Keys invitation, String relay, EditText[] names) {
        boolean more = Vault.any(a);
        if (!more) Vault.sweep(a);
        int id = Vault.fresh(a);
        Disk disk = Vault.disk(a, id);
        if (invitation == null && passing) disk.save("passing", new byte[]{1});
        Peers me = new Peers(disk.load("peers"));
        byte[] fresh = me.changes();
        if (fresh != null) disk.save("peers", fresh);
        SharedPreferences.Editor e = Vault.prefs(a).edit().putInt("here", id);
        if (more) e.putInt("camp.ears." + id, Camp.REST); // it begins at rest, like everything here
        if (names[0] != null) e.putString("camp." + id, Packet.fit(names[0].getText().toString()));
        if (names[1] != null) e.putString("camp." + all().get(0).id, Packet.fit(names[1].getText().toString()));
        e.commit();
        Vault.save(a, id, invitation != null ? invitation : Keys.create(relay, Keys.today(), me.me)); // whoever lights the fire is its first admin
    }

    /** A QR of a tribe that is already on this phone? Whoever shows it is one of its people. */
    static boolean inside(Keys k) {
        for (Camp c : all()) if (c.hearth.tribe.byDevice(k.inviter) != null) return true;
        return false;
    }
}
