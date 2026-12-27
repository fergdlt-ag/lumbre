package app.lumbre;

import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The things at home, and the plugins that bring them. */
final class PluginPages {
    private final MainActivity a;
    private LinearLayout things;
    private String drawn = "";
    private Plugin waiting; // for Android to allow it

    PluginPages(MainActivity a) {
        this.a = a;
    }

    void leave() {
        things = null;
        drawn = "";
    }

    boolean isOpen() {
        return things != null;
    }

    void page() {
        if (Radio.on == null) return;
        a.leaveAll();
        LinearLayout page = a.page();
        page.addView(a.backArrow());
        page.addView(a.words(R.string.plugins, 30, true));
        page.addView(a.words(R.string.plugins_help, 16, false), a.wide(12));
        things = new LinearLayout(a);
        things.setOrientation(LinearLayout.VERTICAL);
        page.addView(things, a.wide(20));
        for (Plugin p : Plugin.ALL) {
            page.addView(a.words(p.name, 22, true), a.wide(28));
            page.addView(a.words(p.about, 16, false), a.wide(6));
            page.addView(a.button(R.string.plugin_add, false, v -> add(p)), a.wide(12));
        }
        ScrollView scroll = new ScrollView(a);
        scroll.addView(page);
        a.show(scroll, scroll);
        refresh();
    }

    void refresh() {
        Radio r = Radio.on;
        if (things == null || r == null) return;
        List<Thing> all = r.hearth.things.list();
        StringBuilder now = new StringBuilder();
        for (Thing t : all) now.append(t.id).append(t.name).append(t.time).append(r.now() - t.time > 3 * Plugin.HOUR);
        if (drawn.contentEquals(now)) return;
        drawn = now.toString();
        things.removeAllViews();
        for (Thing t : all) things.addView(card(r, t), a.wide(10));
    }

    private View card(Radio r, Thing t) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(18), a.dp(14), a.dp(18), a.dp(14));
        box.setBackground(a.round(t.alarm() ? 0xFFB3261E : 0xFF2F5A6E, 20));
        TextView name = a.words(R.string.plugins, 20, true);
        name.setText(t.name);
        box.addView(name);
        for (Map.Entry<Integer, Integer> e : t.says.entrySet()) {
            TextView one = a.words(R.string.plugins, 17, false);
            one.setText(say(e.getKey(), e.getValue()));
            box.addView(one);
        }
        if (t.alarm()) box.addView(a.words(R.string.radon_help, 16, false));
        TextView small = a.words(R.string.plugins, 14, false);
        String when = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(t.time));
        small.setText(t.says.isEmpty() ? a.getString(R.string.thing_waits) : a.getString(r.now() - t.time > 3 * Plugin.HOUR ? R.string.thing_old : R.string.thing_from, t.host == r.hearth.me ? a.getString(R.string.me) : r.called(t.host), when));
        box.addView(small);
        if (t.host == r.hearth.me) box.setOnClickListener(v -> mine(t));
        return box;
    }

    private String say(int what, int v) {
        int[] names = {R.string.says_temperature, R.string.says_humidity, R.string.says_radon, R.string.says_radon_long, R.string.says_co2, R.string.says_voc, R.string.says_pressure};
        boolean fine = what == Thing.TEMPERATURE;
        return a.getString(names[what - 1], fine ? String.format(java.util.Locale.getDefault(), "%.1f", v / 100.0) : "" + Math.round(v / 100.0));
    }

    private void mine(Thing t) {
        Map<String, Runnable> items = new LinkedHashMap<>();
        items.put(a.getString(R.string.thing_name), () -> name(t.name, s -> {
            if (Radio.on != null) Radio.on.hearth.things.say(t.id, s, null);
        }));
        items.put(a.getString(R.string.thing_now), () -> {
            if (Radio.on != null) Plugin.now(Radio.on);
        });
        items.put(a.getString(R.string.throw_away), () -> {
            Radio r = Radio.on;
            if (r == null) return;
            for (Plugin p : Plugin.ALL) for (long serial : p.mine(r.here)) if (p.id(r.here, serial) == t.id) p.mine(r.here, serial, false);
            r.hearth.things.remove(t.id);
        });
        a.menu(t.name, items);
    }

    private void name(String was, java.util.function.Consumer<String> then) {
        EditText f = a.field(a.getString(R.string.thing_name), was);
        f.setSingleLine();
        new AlertDialog.Builder(a).setTitle(R.string.thing_name).setView(f).setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, (d, w) -> {
            if (!f.getText().toString().trim().isEmpty()) then.accept(f.getText().toString().trim());
        }).show();
    }

    /** After Android has asked. */
    void allowed() {
        if (waiting != null && may(waiting)) add(waiting);
        else a.toast(R.string.blue_denied);
        waiting = null;
    }

    private boolean may(Plugin p) {
        for (String n : p.needs()) if (a.checkSelfPermission(n) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    private void add(Plugin p) {
        Radio r = Radio.on;
        if (r == null) return;
        if (!may(p)) {
            waiting = p;
            a.requestPermissions(p.needs(), 11);
            return;
        }
        android.bluetooth.BluetoothAdapter blue = a.getSystemService(android.bluetooth.BluetoothManager.class).getAdapter();
        if (blue == null || !blue.isEnabled()) {
            if (blue != null) a.startActivityForResult(new android.content.Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE), 3);
            return;
        }
        Camp camp = r.here;
        AlertDialog looking = new AlertDialog.Builder(a).setMessage(R.string.plugin_looking).setNegativeButton(android.R.string.cancel, null).show();
        p.find(a.getApplicationContext(), found -> {
            if (a.isFinishing() || a.isDestroyed() || !looking.isShowing()) return;
            looking.dismiss();
            List<Plugin.Found> all = new ArrayList<>(found);
            all.removeIf(f -> p.mine(camp).contains(f.serial));
            if (all.isEmpty()) {
                new AlertDialog.Builder(a).setMessage(R.string.plugin_none).setPositiveButton(android.R.string.ok, null).show();
                return;
            }
            String[] names = new String[all.size()];
            for (int i = 0; i < names.length; i++) names[i] = all.get(i).serial + (all.get(i).busy ? "\n" + a.getString(R.string.plugin_busy) : "");
            new AlertDialog.Builder(a).setTitle(R.string.plugin_which).setItems(names, (d, i) -> {
                if (all.get(i).busy) new AlertDialog.Builder(a).setMessage(R.string.plugin_busy_help).setPositiveButton(android.R.string.ok, null).show();
                else name("", s -> {
                    p.mine(camp, all.get(i).serial, true);
                    camp.hearth.things.say(p.id(camp, all.get(i).serial), s, null);
                    if (Radio.on != null) Plugin.now(Radio.on);
                });
            }).show();
        });
    }
}
