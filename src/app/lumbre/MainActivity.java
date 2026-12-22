package app.lumbre;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup.LayoutParams;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Five screens: who are you, the fire, the invitation, the scanner, the messages. */
public final class MainActivity extends Activity {
    /** A public test relay, so the app works on first launch. Any MQTT server can replace it. */
    static final String RELAY = "broker.hivemq.com:8883";
    private static final int FILL = LayoutParams.MATCH_PARENT, WRAP = LayoutParams.WRAP_CONTENT;
    private static final int DEEP = 0xFF17405A, INK = 0xFF2B2230, FLAME = 0xFFF99A2E;

    private SharedPreferences prefs;
    private FireView fire;
    private ScanView scan;
    private Button replay, first, more;
    private RoundButton speaker, mic;
    private long who;                       // the open conversation: 0 for everybody
    private LinearLayout chat;
    private ScrollView chatScroll;
    private String drawn = "";
    private boolean inviting;
    private int animal, familySize;
    private String relay = RELAY;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = Vault.prefs(this);
        animal = prefs.getInt("animal", 0);
        if (Vault.load(this) == null) welcome();
        else home();
        if (b == null) obey(getIntent());
    }

    /** Follows the notification that was tapped. */
    private void obey(Intent i) {
        String a = String.valueOf(i.getAction());
        if (Vault.load(this) == null) return;
        if (a.startsWith("notes ")) messages(Long.parseLong(a.substring(6)));
        else if (a.equals("review") && Radio.on != null && Radio.on.guardian()) review();
        else if (a.equals("listen") && Radio.on != null) Radio.on.listen(true);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        obey(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Radio.screen = true;
        Radio.watcher = this::refresh;
        if (Vault.load(this) != null) {
            if (Radio.on == null) Radio.start(this); // at rest: it stays silent until you choose to listen
            else Radio.on.visible(true);
        }
        refresh();
    }

    @Override
    protected void onPause() {
        Radio.screen = false;
        Radio.watcher = null;
        if (Radio.on != null) {
            Radio.on.talk(false, 0);
            Radio.on.visible(false);
        }
        if (scan != null) welcome();
        super.onPause();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (scan != null) welcome();
        else if (inviting || chat != null) home();
        else super.onBackPressed();
    }

    // ---------------------------------------------------------------- 1. who are you

    private void welcome() {
        closeScan();
        fire = null;
        chat = null;
        speaker = mic = null;
        LinearLayout page = page();
        page.addView(words(R.string.app_name, 40, true));
        page.addView(words(R.string.pick, 17, false));

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(4);
        String[] names = getResources().getStringArray(R.array.animals);
        ImageView[] cells = new ImageView[Animal.COUNT];
        for (int i = 0; i < Animal.COUNT; i++) {
            int kind = i;
            ImageView v = cells[i] = new ImageView(this);
            v.setImageBitmap(portrait(i));
            v.setContentDescription(names[i]);
            v.setOnClickListener(x -> {
                animal = kind;
                for (int k = 0; k < cells.length; k++) choose(cells[k], k == kind);
            });
            choose(v, i == animal);
            GridLayout.LayoutParams g = new GridLayout.LayoutParams();
            g.width = g.height = dp(68);
            g.setMargins(dp(3), dp(3), dp(3), dp(3));
            grid.addView(v, g);
        }
        LinearLayout.LayoutParams center = new LinearLayout.LayoutParams(WRAP, WRAP);
        center.gravity = Gravity.CENTER_HORIZONTAL;
        center.setMargins(0, dp(20), 0, dp(16));
        page.addView(grid, center);

        EditText name = field(getString(R.string.your_name), prefs.getString("name", ""));
        page.addView(name, wide(8));
        page.addView(button(R.string.light, true, v -> {
            if (!introduce(name)) return;
            Peers mine = new Peers(Vault.loadFile(this, "peers")); // whoever lights the fire guards the updates
            byte[] fresh = mine.changes();
            if (fresh != null) Vault.saveFile(this, "peers", fresh);
            enter(Keys.create(relay, Keys.today(), mine.me));
        }), wide(16));
        page.addView(button(R.string.join, false, v -> {
            if (!introduce(name)) return;
            if (allowed(Manifest.permission.CAMERA)) scanner();
            else requestPermissions(new String[]{Manifest.permission.CAMERA}, 2);
        }), wide(8));
        page.addView(button(R.string.own_relay, false, v -> askRelay()), wide(8));
    }

    private boolean introduce(EditText name) {
        String n = Packet.fit(name.getText().toString());
        if (n.isEmpty()) {
            name.setError(getString(R.string.need_name));
            name.requestFocus();
            return false;
        }
        prefs.edit().putString("name", n).putInt("animal", animal).commit();
        return true;
    }

    private void askRelay() {
        EditText f = field("host:port", relay);
        f.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this).setTitle(R.string.own_relay).setMessage(R.string.relay_help).setView(f)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String r = f.getText().toString().trim();
                    if (r.matches(Keys.RELAY)) relay = r;
                    else toast(R.string.relay_bad);
                }).show();
    }

    private void enter(Keys k) {
        Vault.save(this, k);
        home();
        Radio.start(this);
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1);
        else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
    }

    // ---------------------------------------------------------------- 2. the fire

    private void home() {
        closeScan();
        leaveInvite();
        chat = null;
        who = 0;
        fire = new FireView(this);
        fire.foot = dp(196);
        fire.onPick = id -> {
            if (id != 0) messages(id);
        };
        LinearLayout row = new LinearLayout(this);
        LinearLayout.LayoutParams third = new LinearLayout.LayoutParams(0, dp(46), 1);
        third.setMargins(dp(4), 0, dp(4), 0);
        row.addView(first = quiet(R.string.invite, v -> {
            if (Radio.on == null || Radio.on.family().isEmpty()) invite();
            else pick();
        }), third);
        row.addView(replay = quiet(R.string.replay, v -> {
            if (Radio.on != null) Radio.on.replay();
        }), third);
        row.addView(more = quiet(R.string.more, v -> more()), third);
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.VERTICAL);
        foot.setPadding(dp(8), 0, dp(8), dp(4));
        foot.addView(row);
        foot.addView(controls());

        FrameLayout root = new FrameLayout(this);
        root.addView(fire, new FrameLayout.LayoutParams(FILL, FILL));
        root.addView(foot, new FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM));
        show(root, foot);
        refresh();
    }

    /** The bottom of the screen: a small loudspeaker to listen, a big red button to talk. */
    private LinearLayout controls() {
        speaker = new RoundButton(this, false);
        speaker.onChange = yes -> {
            if (Radio.on == null) Radio.start(this);
            else Radio.on.listen(yes);
        };
        mic = new RoundButton(this, true);
        mic.onChange = hold -> {
            if (Radio.on == null) return;
            if (hold && !allowed(Manifest.permission.RECORD_AUDIO)) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 3);
                return;
            }
            if (hold && who != 0 && !Radio.on.ready(who)) toast(R.string.not_ready);
            else Radio.on.talk(hold, who);
        };
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        FrameLayout left = new FrameLayout(this);
        left.addView(speaker, new FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER));
        LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(0, dp(128), 1);
        bar.addView(left, side);
        bar.addView(mic, new LinearLayout.LayoutParams(dp(128), dp(128)));
        bar.addView(new View(this), side); // keeps the red button in the middle
        return bar;
    }

    /** Which conversation? */
    private void pick() {
        Radio r = Radio.on;
        if (r == null) return;
        java.util.List<Radio.Member> all = r.family();
        String[] names = new String[all.size() + 1];
        for (int i = 0; i < names.length; i++) {
            int n = r.unread(i == 0 ? 0 : all.get(i - 1).id);
            names[i] = (i == 0 ? getString(R.string.everybody) : all.get(i - 1).name) + (n > 0 ? "  (" + n + ")" : "");
        }
        new AlertDialog.Builder(this).setItems(names, (d, i) -> messages(i == 0 ? 0 : all.get(i - 1).id)).show();
    }

    /** Paints what the radio knows. Called whenever anything changes. */
    private void refresh() {
        Radio r = Radio.on;
        if (inviting && r != null && r.family().size() > familySize) {
            java.util.List<Radio.Member> all = r.family();
            Toast.makeText(this, getString(R.string.joined, all.get(all.size() - 1).name), Toast.LENGTH_LONG).show();
            home();
            return;
        }
        if (speaker != null) {
            boolean ears = r != null && r.listening, talk = r != null && r.recording;
            speaker.show(ears, getString(ears ? R.string.rest : R.string.listen));
            mic.show(talk, getString(talk ? R.string.talking : R.string.hold));
        }
        if (chat != null) drawNotes();
        if (fire == null) return;
        int unread = r == null ? 0 : r.unread();
        if (r == null || r.family().isEmpty()) first.setText(R.string.invite);
        else first.setText(getString(R.string.messages) + (unread > 0 ? " (" + unread + ")" : ""));
        fire.seats.clear();
        seat(0, prefs.getString("name", ""), animal, r != null, false, 0);
        String title, detail;
        if (r == null) {
            title = getString(R.string.off);
            detail = getString(R.string.off_help);
        } else {
            Ear ear = r.speaking != null ? r.speaking : r.air();
            Radio.Member who = ear == null ? null : r.member(ear.member);
            for (Radio.Member m : r.family()) seat(m.id, m.name, m.animal, m.awake(), m == who, r.unread(m.id));
            boolean alone = r.family().isEmpty(), missed = who != null && r.speaking == null;
            title = r.recording ? getString(R.string.talking)
                    : who != null ? getString(ear.to == 0 ? R.string.speaks : R.string.speaks_private, who.name)
                    : getString(alone ? R.string.alone : r.listening ? R.string.listening : R.string.resting);
            detail = getString(r.recording ? R.string.release : alone ? R.string.alone_help : missed ? R.string.tap_speaker
                    : !r.linked ? r.near() ? R.string.near : R.string.unlinked : r.listening ? R.string.linked : R.string.resting_help);
            int close = r.blueCount();
            if (!r.recording && !missed && close > 0) detail = getString(r.linked ? R.string.blue_linked : R.string.blue_only, close);
            else if (!r.recording && !missed && !alone && !r.linked && r.blueOn()) detail = getString(R.string.blue_looking);
        }
        fire.talking = r != null && r.recording;
        fire.listening = r != null && r.listening;
        boolean can = r != null && r.last != null && r.speaking == null && !r.recording;
        replay.setEnabled(can);
        replay.setAlpha(can ? 1 : .45f);
        more.setText(getString(R.string.more) + (r != null && r.pending(version()) != null ? " \u2022" : ""));
        fire.show(title, detail);
    }

    private void seat(long id, String name, int kind, boolean awake, boolean speaking, int unread) {
        FireView.Seat s = new FireView.Seat();
        s.id = id;
        s.unread = unread;
        s.name = name;
        s.animal = kind;
        s.awake = awake;
        s.speaking = speaking;
        fire.seats.add(s);
    }

    private void more() {
        boolean blue = prefs.getBoolean("blue", false);
        Radio r = Radio.on;
        java.util.Map<String, Runnable> items = new java.util.LinkedHashMap<>();
        Approval ready = r == null ? null : r.pending(version());
        if (ready != null) items.put(getString(R.string.up_now, ready.version), () -> update(ready));
        items.put(getString(R.string.invite), this::invite);
        items.put(getString(blue ? R.string.blue_off : R.string.blue_on), () -> bluetooth(!blue));
        items.put(getString(R.string.rename), this::rename);
        items.put(getString(R.string.sleep_ok), () -> startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))));
        if (r != null && r.guardian()) items.put(getString(R.string.guard), this::review);
        items.put(getString(R.string.stop), () -> {
            if (Radio.on != null) Radio.on.stop();
            finish();
        });
        items.put(getString(R.string.leave), () -> new AlertDialog.Builder(this).setMessage(R.string.leave_sure)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.leave, (x, y) -> {
                    if (Radio.on != null) Radio.on.stop();
                    Vault.clear(this);
                    welcome();
                }).show());
        String[] names = items.keySet().toArray(new String[0]);
        new AlertDialog.Builder(this).setItems(names, (d, i) -> items.get(names[i]).run()).show();
    }

    // ---------------------------------------------------------------- updates

    @SuppressWarnings("deprecation")
    private int version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    private interface Slow {
        Runnable run() throws java.io.IOException;
    }

    /** Does something slow away from the screen, then shows the outcome if we are still here. */
    private void away(Slow job) {
        toast(R.string.up_wait);
        new Thread(() -> {
            Runnable then;
            try {
                then = job.run();
            } catch (java.io.IOException | RuntimeException e) {
                android.util.Log.w("lumbre", "update", e);
                then = () -> toast(R.string.up_failed);
            }
            Runnable last = then;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed() && last != null) last.run();
            });
        }, "update").start();
    }

    private boolean mayInstall() {
        if (getPackageManager().canRequestPackageInstalls()) return true;
        toast(R.string.up_allow);
        startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
        return false;
    }

    /** A member's update: the exact file the guardian approved, or nothing. */
    private void update(Approval a) {
        if (mayInstall()) away(() -> {
            byte[] apk = Update.download(a.version);
            if (!Update.hash(apk).equals(a.hash)) return () -> tell(R.string.up_wrong);
            Update.install(this, apk);
            return null;
        });
    }

    private void tell(int text) {
        new AlertDialog.Builder(this).setMessage(text).setPositiveButton(android.R.string.ok, null).show();
    }

    /** The guardian's desk: what changed, try it here first, then approve it for the family. */
    private void review() {
        away(() -> {
            Update u = Update.look();
            Approval mine = Update.installed(this);
            return () -> review(u, mine);
        });
    }

    private void review(Update u, Approval mine) {
        String trusted = prefs.getString("trusted", ""), newest = u.changes.isEmpty() ? "" : u.changes.get(0).id;
        StringBuilder s = new StringBuilder(getString(R.string.guard_here, mine.version, Approval.code(mine.hash)));
        if (u.latest > mine.version) s.append('\n').append(getString(R.string.guard_latest, u.latest));
        s.append("\n\n");
        boolean strange = false, any = false;
        for (Update.Change c : u.changes) {
            if (c.id.equals(trusted)) break;
            any = true;
            strange |= c.strange;
            s.append(c.strange ? "\u26a0 " : "\u2022 ").append(c.who).append(": ").append(c.what).append('\n');
        }
        s.append(getString(any ? R.string.guard_ask : R.string.guard_none));
        boolean approved = mine.toString().equals(prefs.getString("approved", ""));
        AlertDialog.Builder d = new AlertDialog.Builder(this).setTitle(strange ? R.string.guard_strange : R.string.guard)
                .setMessage(s).setNegativeButton(R.string.guard_close, null);
        if (strange) d.setNeutralButton(R.string.guard_ours, (x, y) -> { // only after an unknown change: no installing until it is explained
            prefs.edit().putString("trusted", newest).apply();
            review(u, mine);
        });
        else if (u.latest > mine.version) d.setPositiveButton(R.string.guard_try, (x, y) -> tryFirst(u.latest));
        else if (!approved && u.latest == mine.version) d.setPositiveButton(R.string.guard_approve, (x, y) -> away(() -> {
            boolean same = Update.hash(Update.download(mine.version)).equals(mine.hash);
            return () -> {
                if (!same) tell(R.string.up_wrong);
                else if (Radio.on != null) {
                    prefs.edit().putString("trusted", newest).apply();
                    Radio.on.approve(mine);
                    toast(R.string.guard_done);
                }
            };
        }));
        d.show();
    }

    /** The guardian compares the code with the one given outside GitHub, before anything is installed. */
    private void tryFirst(int version) {
        if (mayInstall()) away(() -> {
            byte[] apk = Update.download(version);
            String code = Approval.code(Update.hash(apk));
            return () -> new AlertDialog.Builder(this).setTitle(code).setMessage(R.string.guard_code)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.guard_try, (x, y) -> away(() -> {
                        Update.install(this, apk);
                        return null;
                    })).show();
        });
    }

    /** Bluetooth mode: for planes, mountains and blackouts. */
    private void bluetooth(boolean yes) {
        if (yes && Build.VERSION.SDK_INT < 29) {
            toast(R.string.blue_old);
            return;
        }
        String[] needs = Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION}; // older Androids file Bluetooth search under location
        if (yes) for (String n : needs) if (!allowed(n)) {
            requestPermissions(needs, 4);
            return;
        }
        prefs.edit().putBoolean("blue", yes).commit();
        android.bluetooth.BluetoothAdapter a = getSystemService(android.bluetooth.BluetoothManager.class).getAdapter();
        if (yes && a != null && !a.isEnabled()) startActivity(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE));
        if (Radio.on != null) Radio.on.openBlue();
        if (yes) toast(R.string.blue_help);
    }

    private void rename() {
        EditText f = field(getString(R.string.your_name), prefs.getString("name", ""));
        new AlertDialog.Builder(this).setTitle(R.string.rename).setView(f)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    if (introduce(f) && Radio.on != null) Radio.on.renamed();
                }).show();
    }

    // ---------------------------------------------------------------- 5. the messages

    private void messages(long person) {
        who = person;
        closeScan();
        leaveInvite();
        fire = null;
        drawn = "";
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(DEEP);
        root.setPadding(dp(12), dp(12), dp(12), dp(12));
        TextView head = words(R.string.everybody, 24, true);
        Radio.Member m = Radio.on == null ? null : Radio.on.member(who);
        if (m != null) head.setText(m.name);
        root.addView(head, wide(4));
        if (who != 0) {
            Button check = quiet(R.string.only_two, v -> compare());
            check.setTextSize(14);
            check.setBackground(round(0, 26));
            root.addView(check);
        }

        chat = new LinearLayout(this);
        chat.setOrientation(LinearLayout.VERTICAL);
        chatScroll = new ScrollView(this);
        chatScroll.addView(chat, new FrameLayout.LayoutParams(FILL, WRAP));
        root.addView(chatScroll, new LinearLayout.LayoutParams(FILL, 0, 1));

        LinearLayout quick = new LinearLayout(this); // one tap, for when there is no time to type
        for (int text : new int[]{R.string.im_ok, R.string.where, R.string.help}) {
            Button b = quiet(text, v -> post(getString(text)));
            LinearLayout.LayoutParams third = new LinearLayout.LayoutParams(0, dp(52), 1);
            third.setMargins(dp(3), dp(8), dp(3), dp(8));
            quick.addView(b, third);
        }
        root.addView(quick);

        EditText write = field(getString(R.string.write), "");
        write.setSingleLine(false);
        write.setMaxLines(4);
        write.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER);
        line.addView(write, new LinearLayout.LayoutParams(0, WRAP, 1));
        LinearLayout.LayoutParams end = new LinearLayout.LayoutParams(WRAP, WRAP);
        end.setMargins(dp(8), 0, 0, 0);
        line.addView(button(R.string.send, true, v -> {
            if (post(write.getText().toString())) write.setText("");
        }), end);
        root.addView(line);
        root.addView(controls());
        show(root, root);
        refresh();
    }

    /** Two people read the numbers to each other. If they match, nobody stands between their phones. */
    private void compare() {
        String code = Radio.on == null ? null : Radio.on.code(who);
        if (code == null) toast(R.string.not_ready);
        else new AlertDialog.Builder(this).setTitle(code).setMessage(R.string.compare).setPositiveButton(android.R.string.ok, null).show();
    }

    private boolean post(String text) {
        if (Radio.on == null || text.trim().isEmpty()) return false;
        if (who != 0 && !Radio.on.ready(who)) {
            toast(R.string.not_ready);
            return false;
        }
        Radio.on.write(text, who);
        return true;
    }

    private void drawNotes() {
        Radio r = Radio.on;
        if (r == null) return;
        r.read(who);
        getSystemService(android.app.NotificationManager.class).cancel(2);
        java.util.List<Note> all = r.notes(who);
        StringBuilder now = new StringBuilder(all.size() + " " + r.ready(who));
        for (Note n : all) now.append(' ').append(n.id).append(n.reached.size());
        if (drawn.contentEquals(now)) return; // nothing new to draw
        drawn = now.toString();
        chat.removeAllViews();
        if (all.isEmpty()) chat.addView(words(who == 0 ? R.string.no_notes : R.string.no_private, 17, false), wide(40));
        java.text.DateFormat clock = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT);
        for (Note n : all) {
            boolean mine = r.mine(n);
            StringBuilder under = new StringBuilder(mine ? "" : n.name + "  ").append(clock.format(new java.util.Date(n.time)));
            if (mine) {
                StringBuilder who = new StringBuilder();
                for (Radio.Member m : r.family()) if ((n.to == 0 || n.to == m.id) && n.reached.contains(m.id)) who.append(who.length() > 0 ? ", " : "").append(m.name);
                under.append("  ").append(who.length() > 0 ? getString(R.string.reached, who) : getString(R.string.waiting));
            }
            TextView text = new TextView(this), small = new TextView(this);
            String says = r.text(n);
            Approval good = n.to == 0 ? null : Approval.parse(says);
            text.setText(says == null ? getString(R.string.sealed) : good != null ? getString(R.string.up_good, good.version) : says);
            text.setTextSize(18);
            text.setTextColor(mine ? INK : FireView.CREAM);
            small.setText(under);
            small.setTextSize(13);
            small.setTextColor(mine ? 0xCC2B2230 : 0xCCFFF1D6);
            LinearLayout bubble = new LinearLayout(this);
            bubble.setOrientation(LinearLayout.VERTICAL);
            bubble.setPadding(dp(16), dp(10), dp(16), dp(10));
            bubble.setBackground(round(mine ? 0xFFFFD08A : 0xFF2F5A6E, 18));
            bubble.addView(text);
            bubble.addView(small);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.BOTTOM | (mine ? Gravity.END : Gravity.START));
            row.setPadding(dp(mine ? 48 : 0), 0, dp(mine ? 0 : 48), 0);
            if (!mine) {
                ImageView face = new ImageView(this);
                face.setImageBitmap(portrait(n.animal));
                row.addView(face, new LinearLayout.LayoutParams(dp(44), dp(44)));
            }
            row.addView(bubble);
            chat.addView(row, wide(8));
        }
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    // ---------------------------------------------------------------- 3. the invitation

    private void invite() {
        if (Radio.on == null) return;
        fire = null;
        speaker = mic = null;
        inviting = true;
        familySize = Radio.on.family().size();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        boolean[][] m = Qr.draw(Radio.on.invitation());
        int n = Qr.N + 8; // with the white border scanners need
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            boolean dark = x > 3 && y > 3 && x < n - 4 && y < n - 4 && m[y - 4][x - 4];
            b.setPixel(x, y, dark ? 0xFF000000 : 0xFFFFFFFF);
        }
        BitmapDrawable sharp = new BitmapDrawable(getResources(), b);
        sharp.setFilterBitmap(false);
        ImageView v = new ImageView(this);
        v.setImageDrawable(sharp);
        v.setContentDescription(getString(R.string.invite_title));
        int side = Math.min(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels) - dp(56);
        LinearLayout.LayoutParams square = new LinearLayout.LayoutParams(side, side);
        square.gravity = Gravity.CENTER_HORIZONTAL;
        square.setMargins(0, dp(24), 0, dp(24));

        LinearLayout page = page();
        page.addView(words(R.string.invite_title, 28, true));
        page.addView(v, square);
        page.addView(words(R.string.invite_help, 17, false));
        page.addView(button(R.string.done, true, x -> home()), wide(24));
    }

    private void leaveInvite() {
        inviting = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // ---------------------------------------------------------------- 4. the scanner

    private void scanner() {
        scan = new ScanView(this, k -> {
            getWindow().getDecorView().performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            enter(k);
        });
        TextView hint = words(R.string.scan_help, 18, false);
        hint.setBackgroundColor(0xCC17405A);
        hint.setPadding(dp(24), dp(20), dp(24), dp(20));
        FrameLayout root = new FrameLayout(this);
        root.addView(scan, new FrameLayout.LayoutParams(FILL, FILL));
        root.addView(hint, new FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM));
        show(root, hint);
    }

    private void closeScan() {
        if (scan != null) scan.close();
        scan = null;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] granted) {
        if (code == 2 && allowed(Manifest.permission.CAMERA)) scanner();
        else if (code == 4) {
            boolean all = granted.length > 0;
            for (int g : granted) all &= g == PackageManager.PERMISSION_GRANTED;
            if (all) bluetooth(true);
            else toast(R.string.blue_denied);
        } else if (code == 3 && !allowed(Manifest.permission.RECORD_AUDIO)) toast(R.string.need_mic);
        else if (code == 1 && !getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()))
            new AlertDialog.Builder(this).setMessage(R.string.battery_help)
                    .setNegativeButton(R.string.later, null)
                    .setPositiveButton(R.string.sleep_ok, (d, w) -> startActivity(new Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())))).show();
    }

    // ---------------------------------------------------------------- small helpers

    private boolean allowed(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private void toast(int text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** Shows a full-bleed screen and keeps "inner" clear of the status bar, buttons and keyboard. */
    @SuppressWarnings("deprecation")
    private void show(View root, View inner) {
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        int l = inner.getPaddingLeft(), t = inner.getPaddingTop(), r = inner.getPaddingRight(), b = inner.getPaddingBottom();
        boolean bottomOnly = root != inner && !(root instanceof ScrollView);
        root.setOnApplyWindowInsetsListener((v, i) -> {
            inner.setPadding(l, t + (bottomOnly ? 0 : i.getSystemWindowInsetTop()), r, b + i.getSystemWindowInsetBottom());
            return i;
        });
        setContentView(root);
        root.requestApplyInsets();
    }

    private LinearLayout page() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(28), dp(32), dp(28), dp(28));
        ScrollView root = new ScrollView(this);
        root.setBackgroundColor(DEEP);
        root.setFillViewport(true);
        root.addView(page, new FrameLayout.LayoutParams(FILL, WRAP));
        show(root, page);
        return page;
    }

    private TextView words(int text, int size, boolean title) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(FireView.CREAM);
        v.setGravity(Gravity.CENTER);
        if (title) v.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        else v.setLineSpacing(0, 1.15f);
        return v;
    }

    private Button button(int text, boolean main, View.OnClickListener tap) {
        Button b = new Button(this, null, 0, 0);
        b.setText(text);
        b.setTextSize(17);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setClickable(true);
        b.setFocusable(true);
        b.setMinHeight(dp(56));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextColor(main ? INK : FireView.CREAM);
        b.setBackground(round(main ? FLAME : 0x26FFF1D6, 28));
        b.setOnClickListener(tap);
        return b;
    }

    private Button quiet(int text, View.OnClickListener tap) {
        Button b = button(text, false, tap);
        b.setTextSize(15);
        b.setBackground(round(0x80203733, 26));
        return b;
    }

    private EditText field(String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine();
        e.setTextSize(19);
        e.setTextColor(INK);
        e.setHintTextColor(0x992B2230);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        e.setPadding(dp(20), dp(14), dp(20), dp(14));
        e.setBackground(round(FireView.CREAM, 16));
        return e;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private void choose(ImageView v, boolean yes) {
        v.setBackground(round(yes ? 0x59F99A2E : 0, 20));
        v.setSelected(yes);
    }

    private Bitmap portrait(int kind) {
        int s = dp(68);
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        float r = s * (kind == 2 ? .25f : .31f);
        Animal.draw(new Canvas(b), new Paint(Paint.ANTI_ALIAS_FLAG), s / 2f, s * (kind == 2 ? .66f : .56f), r, kind, true, 0);
        return b;
    }

    private LinearLayout.LayoutParams wide(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(FILL, WRAP);
        p.setMargins(0, dp(top), 0, 0);
        return p;
    }
}
