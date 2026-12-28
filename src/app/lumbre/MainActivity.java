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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The screens: welcome, who are you, the fire, the invitation, the scanner, the messages. */
public final class MainActivity extends Activity {
    /** A public test relay, so the app works on first launch. Any MQTT server can replace it. */
    static final String RELAY = Server.OURS[Server.OURS.length - 1];
    static final int FILL = LayoutParams.MATCH_PARENT, WRAP = LayoutParams.WRAP_CONTENT;
    static final int DEEP = 0xFF17405A, INK = 0xFF2B2230, FLAME = 0xFFF99A2E;

    final OutingPages outings = new OutingPages(this);
    SharedPreferences prefs;
    private FireView fire;
    private ScanView scan;
    private Long pendingChat;
    boolean returnChat, restoreChat;
    private FireView backdrop;
    private RoundButton.Badge badge;
    private Button first, warning;
    private RoundButton speaker, mic, more;
    private TextView hears, says, note;       // the words under the ear and the microphone, and above the conversation
    private View inbox;
    private LinearLayout faces;
    private String around = "";              // the faces that are drawn
    private int along;                        // how far that row was moved
    private EditText write;
    private Runnable swap = () -> { };        // microphone or "send", whichever makes sense now
    private int camp; // the tribe of the open conversation
    private int pendingCamp = -1;
    final TribePages tribes = new TribePages(this);
    private final PlanPages plans = new PlanPages(this);
    final PluginPages plugins = new PluginPages(this);
    private boolean pendingThings; // and the page of the things at home
    private boolean pendingPlans; // the drawer, once the conversation is there
    private final Map<String, String> drafts = new java.util.HashMap<>(); // begun and not sent, one for each conversation
    private LinearLayout chat;
    private ScrollView chatScroll;
    private String drawn = "";
    final Set<Integer> chosen = new TreeSet<>(); // who hears us; nobody named means everybody
    private final Set<Integer> asked = new TreeSet<>();
    long circle;                    // the open conversation
    private String search = "";
    private int shown;
    boolean inviting, naming, viewing;
    private CameraView camera;
    private android.media.MediaPlayer player;
    private int animal, entries;
    private String relay = RELAY;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC); // the volume keys are for the voices, also while nobody speaks
        prefs = Vault.prefs(this);
        animal = prefs.getInt("animal", 0);
        if (b == null) film().delete();
        if (b != null && b.getIntArray("chosen") != null) for (int p : b.getIntArray("chosen")) chosen.add(p);
        if (!Vault.any(this)) welcome();
        else {
            home();
            if (b != null) {
                restoreChat = b.getBoolean("chat");
                if (b.containsKey("pending")) pendingChat = b.getLong("pending");
            } else {
                String action = getIntent().getAction();
                if (!prefs.getBoolean("off", false) && (action == null || Intent.ACTION_MAIN.equals(action) || "open".equals(action)) && Vault.camps(this).size() < 2) // with several, the fire: there they all are
                    pendingChat = 0L;
                obey(getIntent());
            }
        }
    }

    /** If Android closes us while the gallery is open, a photo for one person must not end up with everybody. */
    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        int[] all = new int[chosen.size()];
        int n = 0;
        for (int p : chosen) all[n++] = p;
        b.putIntArray("chosen", all);
        b.putBoolean("chat", chat != null || viewing && returnChat || restoreChat);
        if (pendingChat != null) b.putLong("pending", pendingChat);
    }

    /** Only our own notifications know this word, so no other app can give us orders. */
    static String pass(android.content.Context c) {
        SharedPreferences p = Vault.prefs(c);
        String s = p.getString("pass", "");
        if (s.isEmpty()) p.edit().putString("pass", s = Voices.name(Keys.random(16))).commit();
        return s;
    }

    /** Follows the notification that was tapped. */
    private void obey(Intent i) {
        String a = String.valueOf(i.getAction());
        if (!Vault.any(this) || !pass(this).equals(i.getStringExtra("pass"))) return;
        int at = a.indexOf('@');
        pendingCamp = at < 0 ? -1 : Integer.parseInt(a.substring(at + 1));
        if (at >= 0) a = a.substring(0, at);
        if (a.equals("outing")) getWindow().getDecorView().post(outings::outing);
        else if (a.equals("things")) {
            pendingThings = true;
            refresh();
        } else if (a.equals("open")) refresh();
        else if (a.startsWith("notes ") || a.startsWith("plans ")) {
            pendingPlans = a.startsWith("plans ");
            pendingChat = Long.parseLong(a.substring(6));
            restoreChat = false;
            refresh();
        }
        else if (a.equals("review") && Radio.on != null && Radio.on.hearth.admin()) review();
        else if (a.equals("update")) {
            Approval ready = pending();
            if (ready != null) update(ready);
        } else if (a.equals("listen") && Radio.on != null) Radio.on.listen(pendingCamp < 0 ? Radio.on.here : Radio.on.camp(pendingCamp));
        else if (a.equals("reach") && Radio.on != null) {
            if (Radio.on.mode() == Reach.ASK) offer();
            else reach(Radio.on.mode());
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        obey(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        outings.resume();
        Radio.screen = true;
        Radio.watcher = this::refresh;
        if (Vault.any(this)) {
            if (Radio.on == null) Radio.start(this); // at rest: it stays silent until you choose to listen
            else Radio.on.visible(true);
        }
        refresh();
    }

    @Override
    protected void onPause() {
        outings.pause();
        keys.forget();
        byKeys = false;
        Radio.screen = false;
        Radio.reading = "";
        Radio.watcher = null;
        if (Radio.on != null) {
            Radio.on.talk(false, chosen);
            Radio.on.visible(false);
        }
        if (scan != null) welcome();
        if (camera != null || player != null) returnFromMedia(); // let go of the camera and the sound
        super.onPause();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (plans.isOpen()) plans.close();
        else if (scan != null || naming || tribes.mapped() || plugins.isOpen()) begin();
        else if (viewing) {
            film().delete();
            returnFromMedia();
        }
        else if (inviting || chat != null) {
            chosen.clear(); // at the fire we speak to everybody
            home();
        }
        else super.onBackPressed();
    }

    // ---------------------------------------------------------------- 1. welcome, and who are you

    private void returnFromMedia() {
        if (returnChat && Radio.on != null) messages(chosen);
        else home();
    }

    private void begin() {
        if (Vault.any(this)) home();
        else welcome();
    }

    View backArrow() {
        View arrow = new RoundButton.Back(this, v -> onBackPressed());
        arrow.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        return arrow;
    }

    void overlayArrow(FrameLayout root) {
        View arrow = backArrow();
        root.addView(arrow, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.LEFT));
        below(arrow, 8);
    }

    /** Keeps a view in a corner clear of the status bar. */
    private void below(View corner, int aside) {
        corner.setOnApplyWindowInsetsListener((v, i) -> {
            v.setTranslationX(dp(aside) + (aside > 0 ? i.getSystemWindowInsetLeft() : -i.getSystemWindowInsetRight()));
            v.setTranslationY(dp(8) + i.getSystemWindowInsetTop());
            return i;
        });
    }

    void leaveAll() {
        backdrop = null;
        if (write != null) drafts.put(place(), write.getText().toString());
        write = null;
        swap = () -> { };
        hears = says = note = null;
        faces = null;
        Radio.reading = "";
        outings.leave();
        tribes.leave();
        plans.leave();
        plugins.leave();
        ended = null;
        around = "";
        closeScan();
        if (camera != null) camera.close();
        camera = null;
        if (player != null) {
            player.release();
            Loud.end(getApplicationContext());
        }
        player = null;
        viewing = false;
        leaveInvite();
        fire = null;
        chat = null;
        speaker = mic = null;
        naming = false;
    }

    private void welcome() {
        leaveAll();
        chosen.clear();
        LinearLayout page = page();
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.mipmap.icon);
        LinearLayout.LayoutParams big = new LinearLayout.LayoutParams(dp(150), dp(150));
        big.gravity = Gravity.CENTER_HORIZONTAL;
        big.setMargins(0, dp(48), 0, dp(20));
        page.addView(mark, big);
        page.addView(words(R.string.app_name, 40, true));
        page.addView(words(R.string.hello, 21, false), wide(4));
        page.addView(words(R.string.hello_more, 16, false), wide(10));
        page.addView(button(R.string.join, true, v -> scan()), wide(40));
        page.addView(button(R.string.light, false, v -> who(null)), wide(12));
    }

    /** Whoever holds the phone for a moment should not begin to count for its owner. */
    @SuppressWarnings("deprecation")
    void prove() {
        Intent i = getSystemService(android.app.KeyguardManager.class).createConfirmDeviceCredentialIntent(getString(R.string.talk_count), getString(R.string.talk_prove));
        if (i == null) tribes.count(true); // this phone has no lock
        else startActivityForResult(i, 6);
    }

    void scan() {
        if (allowed(Manifest.permission.CAMERA)) scanner();
        else requestPermissions(new String[]{Manifest.permission.CAMERA}, 2);
    }

    /** A name and an animal, and in. With a QR we join a family, without one we start it. */
    void who(Keys invitation) {
        leaveAll();
        naming = true;
        LinearLayout page = page();
        if (Vault.any(this)) page.addView(backArrow());
        page.addView(words(R.string.who, 30, true));
        page.addView(words(R.string.pick, 17, false), wide(4));
        page.addView(animals(), centered());
        EditText name = field(getString(R.string.your_name), prefs.getString("name", ""));
        page.addView(name, wide(8));
        EditText[] names = tribes.names(page);
        page.addView(button(R.string.enter, true, v -> {
            if (tribes.named(names) && introduce(name)) enter(invitation, names);
        }), wide(16));
        if (invitation == null) page.addView(button(R.string.own_relay, false, v -> askRelay()), wide(12));
    }

    private LinearLayout.LayoutParams centered() {
        LinearLayout.LayoutParams center = new LinearLayout.LayoutParams(WRAP, WRAP);
        center.gravity = Gravity.CENTER_HORIZONTAL;
        center.setMargins(0, dp(20), 0, dp(16));
        return center;
    }

    private GridLayout animals() {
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
        return grid;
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

    /** The family goes to another server. Only the one who does it has anything to do. */
    private void move() {
        Radio r = Radio.on;
        if (r == null) return;
        Server s = r.hearth.server();
        EditText f = field("host:port", s.now);
        f.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        String more = s.done ? "" : "\n\n" + getString(R.string.moving, s.before);
        new AlertDialog.Builder(this).setTitle(R.string.move).setMessage(getString(R.string.move_help) + more).setView(f)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String place = f.getText().toString().trim();
                    if (!place.matches(Keys.RELAY)) {
                        toast(R.string.relay_bad);
                        return;
                    }
                    if (place.equals(r.hearth.server().now)) return;
                    toast(R.string.up_wait);
                    r.move(place, ok -> {
                        if (!isFinishing()) tell(ok ? R.string.move_ok : R.string.move_bad);
                    });
                }).show();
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

    private void enter(Keys invitation, EditText[] names) {
        tribes.enter(invitation, relay, names);
        home();
        Radio.start(this);
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1);
        else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
    }

    // ---------------------------------------------------------------- 2. the fire

    void home() {
        leaveAll();
        fire = new FireView(this);
        fire.foot = dp(196);
        fire.onPick = id -> {
            int person = (int) (long) id;
            if (Radio.on == null || person == 0 || person == Radio.on.hearth.me) return;
            if (chosen.isEmpty()) messages(java.util.Collections.singleton(person));
            else choose(person);
        };
        fire.onHold = id -> choose((int) (long) id);
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.VERTICAL);
        foot.setPadding(dp(8), 0, dp(8), dp(4));
        warning = quiet(R.string.missing, v -> missing()); // only there when something is missing
        warning.setBackground(round(0xFFFFD08A, 26));
        warning.setTextColor(INK);
        warning.setVisibility(View.GONE);
        foot.addView(warning, new LinearLayout.LayoutParams(FILL, WRAP));
        first = button(R.string.invite, true, v -> { // only there while we are alone or at the door
            Radio r = Radio.on;
            if (r == null) return;
            if (r.hearth.me == 0) tribes.drop(r.here);
            else invite(0);
        });
        first.setVisibility(View.GONE);
        LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(dp(220), WRAP);
        middle.gravity = Gravity.CENTER;
        foot.addView(first, middle);
        foot.addView(controls());

        FrameLayout root = new FrameLayout(this);
        root.addView(fire, new FrameLayout.LayoutParams(FILL, FILL));
        root.addView(foot, new FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM));
        more = new RoundButton(this, RoundButton.MORE);
        more.onChange = x -> more();
        root.addView(more, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.TOP | Gravity.RIGHT));
        below(more, -8);
        tribes.row(root, fire);
        plans.handle(root, 0, Hearth.nobody());
        show(root, foot);
        refresh();
        arrive();
    }

    /** Several people at once: whoever is chosen here hears us, and nobody else. */
    private void choose(int person) {
        if (Radio.on == null || person == 0 || person == Radio.on.hearth.me) return;
        if (!chosen.remove(person)) chosen.add(person);
        refresh();
    }

    private RoundButton microphone() {
        RoundButton m = new RoundButton(this, RoundButton.TALK);
        m.onChange = this::hold;
        return m;
    }

    TextView small(int text) {
        TextView t = words(text, 14, false);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); // the button above says it
        return t;
    }

    /** The bottom of the campfire: an ear to listen, a big button to talk, and the messages. */
    private LinearLayout controls() {
        speaker = new RoundButton(this, RoundButton.EARS);
        speaker.onChange = yes -> {
            if (Radio.on == null) Radio.start(this);
            else if (yes) Radio.on.listen(Radio.on.here);
            else Radio.on.listen(false);
        };
        mic = microphone();
        RoundButton letters = new RoundButton(this, RoundButton.CHAT);
        letters.show(false, getString(R.string.messages));
        letters.onChange = x -> messages(chosen);
        FrameLayout corner = new FrameLayout(this);
        corner.addView(letters, new FrameLayout.LayoutParams(dp(84), dp(84), Gravity.CENTER));
        corner.addView(badge = new RoundButton.Badge(this), new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP | Gravity.RIGHT));
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(0, WRAP, 1), centre = new LinearLayout.LayoutParams(0, WRAP, 1.5f);
        bar.addView(under(speaker, 84, hears = small(R.string.resting)), side);
        bar.addView(under(mic, 136, says = small(R.string.hold)), centre);
        bar.addView(inbox = under(corner, 84, small(R.string.messages)), side);
        return bar;
    }

    private LinearLayout under(View button, int size, TextView words) {
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setGravity(Gravity.CENTER_HORIZONTAL);
        all.addView(button, new LinearLayout.LayoutParams(dp(size), dp(size)));
        words.setMinLines(2);
        words.setMaxLines(2);
        words.setAutoSizeTextTypeUniformWithConfiguration(11, 18, 1, android.util.TypedValue.COMPLEX_UNIT_DIP);
        all.addView(words, new LinearLayout.LayoutParams(FILL, dp(46)));
        return all;
    }

    String names(Iterable<Integer> people) {
        StringBuilder s = new StringBuilder();
        for (int p : people) if (Radio.on != null && p != Radio.on.hearth.me) s.append(s.length() > 0 ? ", " : "").append(Radio.on.called(p));
        return s.toString();
    }

    private static Set<Integer> set(int[] list) {
        Set<Integer> s = new TreeSet<>();
        for (int p : list) s.add(p);
        return s;
    }

    private Set<Integer> partners(Item i) {
        Set<Integer> s = i.family ? new TreeSet<>() : set(i.list);
        s.remove(Radio.on.hearth.me);
        return s;
    }

    /** A small picture says it faster than words. */
    private static final Object[] ICONS = {R.string.camera, "📷", R.string.outing, "⛰\uFE0F", R.string.im_ok, "👍", R.string.where, "📍", R.string.help, "🆘", R.string.search, "🔍",
            R.string.up_now, "🎁", R.string.replay, "🔁", R.string.invite, "➕", R.string.family, "👪", R.string.reach, "📡", R.string.rename, "✏\uFE0F", R.string.loud, "🔊",
            R.string.sound, "🎧", R.string.signs, "❓", R.string.sleep_ok, "🔋", R.string.guard, "🚀", R.string.stop, "🌙", R.string.leave, "🚪", R.string.move, "🚚",
            R.string.messages, "💬", R.string.together, "🤝", R.string.check, "🔐", R.string.new_phone, "📱", R.string.admin_on, "⭐", R.string.admin_off, "👤", R.string.expel, "🚫",
            R.string.later, "⏰", R.string.add_tribe, "🔥", R.string.this_tribe, "⛺", R.string.plugins, "🔌", R.string.thing_name, "✏\uFE0F", R.string.thing_now, "🔄", R.string.ears_when, "👂", R.string.pin, "📌", R.string.unpin, "📌", R.string.tribe_name, "✏\uFE0F",
            R.string.join, "🔳", R.string.light, "🔥", R.string.light_passing, "🎒"};

    private String icon(String name) {
        for (int i = 0; i < ICONS.length; i += 2) if (name.startsWith(getString((Integer) ICONS[i]).split("%")[0])) return (String) ICONS[i + 1];
        return "👤";
    }

    void menu(int title, Map<String, Runnable> items) {
        menu(title == 0 ? null : getString(title), items);
    }

    void menu(String title, Map<String, Runnable> items) {
        String[] names = items.keySet().toArray(new String[0]);
        android.widget.ArrayAdapter<String> rows = new android.widget.ArrayAdapter<String>(this, 0, names) {
            @Override
            public View getView(int i, View old, android.view.ViewGroup parent) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(56));
                row.setPadding(dp(20), dp(6), dp(20), dp(6));
                TextView icon = new TextView(MainActivity.this), text = new TextView(MainActivity.this);
                icon.setText(icon(names[i]));
                icon.setTextSize(24);
                icon.setGravity(Gravity.CENTER);
                icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                text.setText(names[i]);
                text.setTextSize(17);
                text.setTextColor(((TextView) View.inflate(parent.getContext(), android.R.layout.simple_list_item_1, null)).getTextColors());
                icon.setTextColor(text.getTextColors());
                row.addView(icon, new LinearLayout.LayoutParams(dp(36), WRAP));
                LinearLayout.LayoutParams rest = new LinearLayout.LayoutParams(0, WRAP, 1);
                rest.setMargins(dp(16), 0, 0, 0);
                row.addView(text, rest);
                return row;
            }
        };
        AlertDialog.Builder d = new AlertDialog.Builder(this).setAdapter(rows, (x, i) -> items.get(names[i]).run());
        if (title != null) d.setTitle(title);
        d.show();
    }

    private void open(long circle) {
        if (circle == 0) messages(Hearth.nobody());
        else {
            for (Item i : Radio.on.hearth.circles()) if (i.circle() == circle) {
                messages(partners(i));
                return;
            }
            Set<Integer> who = Radio.on.hearth.tasks.people(circle);
            if (!who.isEmpty()) messages(who);
        }
    }

    /** Forgets everything on this phone, and begins again. */
    void startOver() {
        if (Radio.on != null) {
            for (Camp c : Radio.on.camps) c.hearth.forgotten = true;
            Radio.on.stop();
        }
        Vault.clear(this);
        welcome();
    }

    /** Paints what the radio knows. Called whenever anything changes. */
    private void refresh() {
        Radio r = Radio.on;
        if (r != null && pendingCamp >= 0) {
            Camp to = r.camp(pendingCamp);
            pendingCamp = -1;
            if (to != null && to != r.here) {
                r.go(to);
                home();
                return;
            }
        }
        if (r != null && pendingThings && r.hearth.me != 0) {
            pendingThings = false;
            plugins.page();
            return;
        }
        if (r != null && TribePages.many() && fire != null && !tribes.shown()) { // the second one has come
            home();
            return;
        }
        Hearth h = r == null ? null : r.hearth;
        if (h != null && h.closed) {
            over(r);
            return;
        }
        outings.refresh();
        tribes.refresh();
        plans.refresh();
        plugins.refresh();
        if (h != null && (pendingChat != null || restoreChat)) {
            Long target = pendingChat;
            pendingChat = null;
            restoreChat = false;
            if (h.me != 0 && !h.others().isEmpty()) {
                if (target == null) messages(chosen);
                else open(target);
                if (pendingPlans && chat != null) plans.open();
                pendingPlans = false;
                if (chat != null) return;
            }
        }
        if (h != null && (inviting || fire != null || chat != null)) knock(h);
        if (h != null && fire != null) door(h);
        if (h != null) met(h);
        if (inviting && r != null && r.entries > entries) {
            Toast.makeText(this, getString(R.string.joined, r.entered), Toast.LENGTH_LONG).show();
            home();
            return;
        }
        if (speaker != null) {
            boolean ears = r != null && r.listening && r.here.audible();
            speaker.show(ears, getString(ears ? R.string.rest : R.string.listen));
            hears.setText(TribePages.many() ? tribes.hears() : getString(ears ? R.string.listening : R.string.resting));
        }
        if (mic != null) {
            boolean talk = r != null && r.recording;
            String to = chosen.isEmpty() ? TribePages.many() ? getString(R.string.hold_tribe, r.here.name()) : getString(R.string.hold) : getString(R.string.hold_to, names(chosen));
            mic.show(talk, talk ? getString(R.string.talking) : to);
            swap.run();
            Ear voice = r == null ? null : r.speaking;
            Item now = voice == null || r.ours(voice) ? null : voice.item;
            says.setText(talk ? getString(R.string.release) : chat != null && now != null
                    ? getString(now.family ? R.string.speaks : R.string.speaks_private, r.called(voice)) : to);
        }
        if (chat != null) {
            if (h == null || h.me == 0 || h.others().isEmpty() || chosen.stream().anyMatch(id -> h.tribe.get(id) == null || h.tribe.get(id).gone)) {
                home();
                return;
            }
            backdrop.listening = r.listening && r.here.audible();
            backdrop.invalidate();
            drawChat();
            drawFaces(h);
            boolean cut = !r.linked && !r.near();
            note.setVisibility(cut || !chosen.isEmpty() ? View.VISIBLE : View.GONE);
            Tribe.Person alone = chosen.size() == 1 ? h.tribe.get(chosen.iterator().next()) : null;
            boolean apart = alone != null && (h.unproven(alone.id) || h.misses(alone.id)); // something waits until we meet
            note.setText((chosen.isEmpty() ? "" : !unproven(chosen).isEmpty() ? getString(R.string.held_note, names(unproven(chosen)))
                    : getString(apart ? R.string.back_note : R.string.only_you, names(chosen))) + (apart ? "\n" + getString(R.string.together_now) : "") + (cut ? (chosen.isEmpty() ? "" : "\n") + (r.blueCount() > 0 ? getString(R.string.blue_only, r.blueCount()) : getString(r.blocked() ? R.string.blue_enable : r.blueOn() ? R.string.blue_looking : R.string.unlinked)) : ""));
            note.setOnClickListener(apart ? v -> meet(h, alone) : cut && r.blocked() ? v -> reach(r.mode() == Reach.ASK ? ONCE : r.mode()) : null);
            if (h.doubts().isEmpty()) {
                asked.clear(); // a later phone change needs its own question
                if (!guards(h)) updates(h);
            } else ask(h);
        }
        if (h != null && Radio.screen && (chat != null || fire != null) && !r.recording && r.offer(false)) offer();
        if (fire == null) return;
        fire.seats.clear();
        if (r == null || h.me == 0) badge.show(0);
        boolean door = h != null && h.me == 0, company = h != null && !door && !h.others().isEmpty();
        first.setVisibility(h == null || company ? View.GONE : View.VISIBLE);
        inbox.setVisibility(company ? View.VISIBLE : View.INVISIBLE);
        String title, detail;
        if (r == null) {
            seat(0, prefs.getString("name", ""), animal, false, false);
            title = getString(R.string.off);
            detail = getString(R.string.off_help);
        } else if (h.me == 0) { // at the door
            seat(0, prefs.getString("name", ""), animal, true, false);
            first.setText(R.string.again);
            title = getString(h.lockedOut() ? R.string.locked_out : R.string.entering);
            detail = getString(h.lockedOut() ? R.string.locked_help : r.linked || r.near() ? R.string.entering_help : R.string.unlinked);
            String code = h.lockedOut() ? null : h.doorCode();
            if (code != null) detail = getString(R.string.entering_code, code);
        } else {
            sign(seat(h.me, h.name, h.animal, true, false), new int[2], r.listening && r.here.audible(), (r.blueCount() > 0 ? Roads.BLUE : 0) | (r.near() ? Roads.WIFI : 0) | (r.linked ? Roads.NET : 0), null);
            List<Tribe.Person> others = h.others();
            Set<Integer> here = new TreeSet<>();
            for (Tribe.Person p : others) here.add(p.id);
            chosen.retainAll(here);
            Ear now = r.speaking != null ? r.speaking : r.air != null && r.air.live() ? r.air : null;
            boolean elsewhere = now != null && now.camp != null && now.camp != r.here;
            int who = now == null || elsewhere || r.ours(now) ? 0 : now.item.author;
            for (Tribe.Person p : others) {
                boolean awake = p.awake(r.now());
                FireView.Seat s = seat(p.id, r.called(p.id), p.animal, awake, p.id == who);
                s.unproven = h.unproven(p.id);
                Bond b = prefs.getBoolean("grow", true) ? h.bond(p.id) : null;
                if (b != null) s.size = b.size;
                sign(s, h.waiting(p.id), awake && p.ears, awake ? r.roads(p.device) : 0, b);
            }
            int fresh = h.fresh();
            boolean alone = others.isEmpty(), missed = who != 0 && r.speaking == null;
            first.setText(R.string.invite);
            badge.show(alone ? 0 : fresh);
            title = r.recording ? getString(R.string.talking) : who != 0 ? getString(now.item.family ? R.string.speaks : R.string.speaks_private, r.called(who))
                    : !chosen.isEmpty() ? getString(R.string.only_for, names(chosen))
                    : alone ? getString(R.string.alone) : TribePages.many() ? r.here.name() : getString(R.string.hello);
            detail = getString(r.recording ? R.string.release : alone ? R.string.alone_help : missed ? R.string.tap_speaker
                    : !r.linked ? r.near() ? R.string.near : R.string.unlinked : h.returning() ? R.string.coming_back
                    : !chosen.isEmpty() ? R.string.only_help : R.string.tap_face);
            if (!unproven(chosen).isEmpty()) detail = getString(R.string.held_note, names(unproven(chosen)));
            else if (!r.recording && !missed && chosen.size() == 1) detail = heard(h.tribe.get(chosen.iterator().next()));
            if (!r.recording && !missed && Math.abs(r.now() - Keys.wrongClock) < 15 * 60_000) detail = getString(R.string.wrong_clock);
            if (elsewhere && !r.recording && !r.ours(now)) detail = getString(r.speaking == now ? now.item.family ? R.string.speaks : R.string.speaks_private : R.string.speaks_there, r.called(now));
            int close = r.blueCount();
            if (!r.recording && !missed && !r.linked && close > 0) detail = getString(R.string.blue_only, close);
            else if (!r.recording && !missed && !alone && !r.linked && r.blueOn()) detail = getString(R.string.blue_looking);
        }
        fire.talking = r != null && r.recording;
        fire.listening = r != null && r.listening && r.here.audible();
        more.show(pending() != null, getString(R.string.more));
        int lost = h == null ? 0 : h.missing();
        warning.setVisibility(lost > 0 ? View.VISIBLE : View.GONE);
        warning.setText("\u26a0  " + getString(R.string.missing, lost));
        fire.show(title, detail);
        if (h != null && h.me != 0) ask(h);
    }

    /** Says plainly what is missing and why, and offers one more try. */
    private void missing() {
        new AlertDialog.Builder(this).setTitle(R.string.missing_title).setMessage(R.string.missing_help)
                .setNegativeButton(R.string.guard_close, null)
                .setPositiveButton(R.string.retry, (d, w) -> {
                    if (Radio.on == null) return;
                    Radio.on.visible(true); // looks for a connection first
                    Radio.on.later(Radio.on.hearth::retry, 1500);
                }).show();
    }

    /** This phone no longer speaks for anybody. */
    private Hearth ended; // the one that this screen says goodbye to

    private void over(Radio r) {
        Tribe.Person p = r.hearth.tribe.get(r.hearth.me);
        if (ended == r.hearth) return;
        if (!TribePages.many()) r.stop();
        leaveAll();
        ended = r.hearth;
        LinearLayout page = page();
        if (TribePages.many()) {
            TextView name = words(R.string.my_tribe, 28, true);
            name.setText(r.here.name());
            page.addView(name);
        }
        page.addView(words(p != null && p.gone ? R.string.expelled : R.string.replaced, 22, true), wide(80));
        page.addView(words(R.string.over_help, 17, false), wide(16));
        page.addView(button(TribePages.many() ? R.string.leave : R.string.over_clear, true, v -> tribes.drop(Radio.on == null ? null : Radio.on.here)), wide(32));
    }

    private AlertDialog knocked; // the question about somebody who has scanned our QR
    private String knockedAs;    // and what we knew of them when we asked

    /** Somebody has scanned one of our QRs. Whoever has a photo of it could be asking: the admin says who it is. */
    private void knock(Hearth h) {
        List<Tribe.Person> all = h.knocking();
        Tribe.Person p = all.isEmpty() ? null : all.get(0);
        boolean sure = p != null && h.sure(p.device);
        String as = p == null ? "" : p.device + " " + sure;
        if (knocked != null && knocked.isShowing()) {
            if (as.equals(knockedAs)) return;
            knocked.dismiss();
        }
        if (p == null) return;
        knockedAs = as;
        Tribe.Person was = h.tribe.get(p.id);
        String code = h.peers.code(p.device);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setCancelable(false)
                .setTitle(getString(was != null && !was.gone ? R.string.knock_back : R.string.knock, p.name))
                .setMessage(!sure ? getString(R.string.knock_far, p.name) : (Radio.on.near(p.device) ? "" : getString(R.string.knock_passing, p.name) + "\n\n") + getString(R.string.knock_help, code == null ? "…" : code))
                .setNegativeButton(R.string.keep_out, (d, w) -> h.letIn(p.device, false));
        if (sure) b.setPositiveButton(R.string.let_in, (d, w) -> h.letIn(p.device, true));
        else b.setNeutralButton(R.string.use_blue, null); // see "stay"
        stay(knocked = b.show());
    }

    /** This button does something, and leaves the question where it was. */
    private void stay(AlertDialog d) {
        Button blue = d.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (blue != null) blue.setOnClickListener(v -> reach(MEET));
    }

    private AlertDialog door; // we are at the door, and too far

    private void door(Hearth h) {
        boolean far = h.far();
        if (door != null && door.isShowing()) {
            if (far) return;
            door.dismiss();
        }
        if (far) stay(door = new AlertDialog.Builder(this).setCancelable(false).setTitle(R.string.door).setMessage(R.string.door_far).setNeutralButton(R.string.use_blue, null).show());
    }

    private AlertDialog meeting; // two phones look for each other
    private Tribe.Person met;

    /** Face to face with somebody: with that, a phone in their place can be told to be theirs, and what we two share goes back. */
    private void meet(Hearth h, Tribe.Person p) {
        met = p;
        stay(meeting = new AlertDialog.Builder(this).setTitle(R.string.together)
                .setMessage(getString(h.unproven(p.id) ? R.string.together_them : R.string.together_us, p.name))
                .setNegativeButton(R.string.later, null).setNeutralButton(R.string.use_blue, null).show());
        met(h);
    }

    private void met(Hearth h) {
        if (meeting == null || !meeting.isShowing()) return;
        Tribe.Person p = h.tribe.get(met.id); // perhaps on yet another phone by now
        if (p == null || p.gone) meeting.dismiss();
        if (p == null || p.gone || !Radio.on.near(p.device)) return;
        meeting.dismiss();
        asked.add(p.id);
        if (h.unproven(p.id)) isIt(h, p);
        else tell(R.string.together_ok);
    }

    private void isIt(Hearth h, Tribe.Person p) {
        new AlertDialog.Builder(this).setTitle(getString(h.namesake(p) ? R.string.namesake : R.string.moved, p.name)).setMessage(getString(R.string.is_it, p.name))
                .setPositiveButton(R.string.it_is, (d, w) -> {
                    if (!h.confirm(p.id, true)) meet(h, p); // we have gone apart meanwhile
                })
                .setNegativeButton(R.string.not_sure, null)
                .setNeutralButton(R.string.it_is_not, (d, w) -> h.confirm(p.id, false)).show();
    }

    /** Of these people, those we have not said to be themselves. Nothing private goes to them. */
    private Set<Integer> unproven(Iterable<Integer> people) {
        Set<Integer> s = new TreeSet<>();
        for (int p : people) if (Radio.on.hearth.unproven(p)) s.add(p);
        return s;
    }

    private long warnless; // the outing about which we have said that this phone cannot warn

    /** Notifications are off, and somebody is out there. True if this has the screen now. */
    private boolean guards(Hearth h) {
        if (Radio.on == null || Radio.on.canWarn()) return false;
        for (Item i : h.outings.late(true)) if (i.author != h.me) { // the warning itself: here is the only place left to say it
            tell(getString(R.string.late, Radio.on.called(i.author)), outings.standing(h.outings.walk(i)), () -> outings.map(i));
            return true;
        }
        Item out = h.outings.away();
        if (out == null || warnless == out.id) return false;
        warnless = out.id;
        new AlertDialog.Builder(this).setTitle(getString(R.string.is_out, Radio.on.called(out.author))).setMessage(R.string.warnless)
                .setNegativeButton(R.string.later, null).setPositiveButton(R.string.warn_on, (d, w) ->
                        startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()))).show();
        return true;
    }

    void tell(String title, String text, Runnable then) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton(android.R.string.ok, (d, w) -> then.run()).show();
    }

    /** Android has not put the new version in place. It often says nothing, so we do. */
    private void notInstalled(Hearth h, int version) {
        String why = prefs.getString("why", "");
        prefs.edit().remove("trying").remove("why").apply();
        AlertDialog.Builder d = new AlertDialog.Builder(this).setTitle(getString(R.string.up_not, version)).setMessage(getString(R.string.up_not_help, Update.version(this))
                + ("samsung".equalsIgnoreCase(Build.MANUFACTURER) ? "\n\n" + getString(R.string.up_samsung) : "") + (why.isEmpty() || why.equals("null") ? "" : "\n\n" + why))
                .setNegativeButton(R.string.later, null).setPositiveButton(R.string.up_again, (x, y) -> {
                    Approval next = pending();
                    if (next != null) update(next);
                    else if (h.admin()) tryFirst(version);
                });
        if (h.admin()) d.setNeutralButton(R.string.up_browser, (x, y) -> // Android compares the signature there too
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + Update.REPO + "/releases/download/v1." + version + "/Lumbre.apk"))));
        d.show();
    }

    /** What is waiting about a new version. True if it has the screen now. */
    private boolean updates(Hearth h) {
        if (prefs.getBoolean("resume", false) && getPackageManager().canRequestPackageInstalls()) { // back from Android's settings
            prefs.edit().remove("resume").apply();
            Approval next = pending();
            int version = prefs.getInt("resume.version", 0);
            if (next != null) update(next);
            else if (h.admin() && version > Update.version(this)) tryFirst(version); // where we were
            else if (h.admin()) review();
            return true;
        }
        int trying = prefs.getInt("trying", 0);
        if (trying > Update.version(this) && !Update.asking) {
            notInstalled(h, trying);
            return true;
        }
        if (!h.admin() && trying == Update.version(this)) prefs.edit().remove("trying").apply();
        if (h.admin() && trying == Update.version(this)) { // it has just been installed, and it works
            prefs.edit().remove("trying").apply();
            review();
            return true;
        }
        Approval ready = pending();
        long now = System.currentTimeMillis();
        if (ready != null && Math.abs(now - prefs.getLong("offered", 0)) > Keys.DAY) {
            prefs.edit().putLong("offered", now).apply();
            new AlertDialog.Builder(this).setTitle(getString(R.string.up_now, ready.version)).setMessage(R.string.up_ready)
                    .setNegativeButton(R.string.later, null).setPositiveButton(R.string.up_yes, (x, y) -> update(ready)).show();
            return true;
        }
        return false;
    }

    /** The few questions that need a person. One at a time, and never twice in a row. */
    private void ask(Hearth h) {
        boolean talked = h.talked(); // first the family hears each other, and then there is time for the rest
        if (talked && !prefs.getBoolean("told", false)) {
            prefs.edit().putBoolean("told", true).apply();
            tell(R.string.memory_help);
            return;
        }
        if (guards(h) || updates(h)) return;
        Set<Integer> open = new TreeSet<>();
        for (Tribe.Person p : h.doubts()) open.add(p.id);
        asked.retainAll(open); // whoever changes phones once more is a new question
        for (Tribe.Person p : h.doubts()) if (Radio.on.near(p.device) && asked.add(p.id)) { // now that we are together
            isIt(h, p);
            return;
        }
        int admins = 0;
        for (Tribe.Person p : h.others()) if (p.admin) admins++;
        if (talked && h.admin() && admins == 0 && !h.others().isEmpty() && !prefs.getBoolean("second", false)) {
            prefs.edit().putBoolean("second", true).apply();
            Map<String, Runnable> items = new LinkedHashMap<>();
            for (Tribe.Person p : h.others()) items.put(p.name, () -> h.appoint(p.id, true));
            items.put(getString(R.string.later), () -> { });
            menu(R.string.second, items);
            return;
        }
    }

    // ---------------------------------------------------------------- the family

    private void family() {
        Hearth h = Radio.on.hearth;
        Map<String, Runnable> items = new LinkedHashMap<>();
        for (Tribe.Person p : h.others()) items.put(Radio.on.called(p.id) + (p.admin ? "  \u2605" : "") + "\n" + heard(p), () -> person(p));
        if (h.admin()) {
            items.put(getString(R.string.invite), () -> invite(0));
            items.put(getString(R.string.move), this::move);
        }
        menu(R.string.family, items);
    }

    /** The last sign of life from their phone. It is not a promise that they are there now. */
    private String heard(Tribe.Person p) {
        return p.heard == 0 ? getString(R.string.not_heard) : getString(R.string.heard, android.text.format.DateUtils.getRelativeTimeSpanString(p.heard,
                System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS, android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE));
    }

    private void person(Tribe.Person p) {
        Hearth h = Radio.on.hearth;
        Map<String, Runnable> items = new LinkedHashMap<>();
        items.put(getString(R.string.messages), () -> messages(java.util.Collections.singleton(p.id)));
        if (h.unproven(p.id) || h.misses(p.id)) items.put(getString(R.string.together), () -> meet(h, p));
        items.put(getString(R.string.check), () -> {
            String code = h.peers.code(p.device);
            if (code == null) toast(R.string.not_ready);
            else new AlertDialog.Builder(this).setTitle(code).setMessage(R.string.compare).setPositiveButton(android.R.string.ok, null).show();
        });
        if (h.admin()) {
            items.put(getString(R.string.new_phone), () -> invite(p.id));
            items.put(getString(p.admin ? R.string.admin_off : R.string.admin_on), () -> h.appoint(p.id, !p.admin));
            items.put(getString(R.string.expel), () -> new AlertDialog.Builder(this).setMessage(getString(R.string.expel_sure, p.name))
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.expel, (d, w) -> h.expel(p.id)).show());
        }
        menu(0, items);
    }

    private FireView.Seat seat(long id, String name, int kind, boolean awake, boolean speaking) {
        FireView.Seat s = new FireView.Seat();
        s.id = id;
        s.name = name;
        s.animal = kind;
        s.awake = awake;
        s.speaking = speaking;
        s.chosen = chosen.contains((int) id);
        fire.seats.add(s);
        return s;
    }

    /** The signs above a face: what waits for us from them, whether they listen, and how they can be reached. */
    private void sign(FireView.Seat s, int[] waiting, boolean ears, int roads, Bond b) {
        int hunger = b == null ? Bond.FED : b.hunger;
        int[] all = {waiting[0], waiting[1], ears ? 1 : 0, roads & Roads.BLUE, roads & Roads.WIFI, roads & Roads.NET, hunger == Bond.HUNGRY ? 1 : 0, hunger == Bond.STARVING ? 1 : 0};
        String[] says = getResources().getStringArray(R.array.signs);
        StringBuilder words = new StringBuilder(s.name);
        for (int k = 0; k < Symbol.ALL; k++) if ((s.signs[k] = all[k]) > 0) words.append(", ").append(says[k]).append(k <= Symbol.NOTE ? " " + all[k] : "");
        if (b != null) words.append(", ").append(getResources().getStringArray(R.array.sizes)[b.size]);
        s.says = words.toString();
    }

    /** Whoever taps play wants to hear something. */
    private void audible() {
        if (Loud.get(this) == 0) loud();
    }

    private AlertDialog knob;
    private android.widget.SeekBar level;

    /** The volume of Lumbre, which is not that of the phone. */
    private void loud() {
        if (knob != null) return;
        level = new android.widget.SeekBar(this);
        level.setMax(Loud.MOST);
        level.setProgress(Loud.get(this));
        level.setPadding(dp(28), dp(22), dp(28), dp(22));
        level.setContentDescription(getString(R.string.loud));
        level.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(android.widget.SeekBar s, int v, boolean finger) {
                Loud.set(MainActivity.this, v);
                hide(4000);
            }

            @Override
            public void onStartTrackingTouch(android.widget.SeekBar s) { }

            @Override
            public void onStopTrackingTouch(android.widget.SeekBar s) {
                if (Radio.on != null) Radio.on.taste();
            }
        });
        knob = new AlertDialog.Builder(this).setTitle(Loud.outside(this) ? R.string.loud_ears : R.string.loud).setMessage(R.string.keys_help).setView(level).create();
        knob.setOnKeyListener((d, code, e) -> turn(code, e));
        knob.setOnDismissListener(d -> knob = null);
        knob.show();
        hide(6000);
    }

    private final Runnable gone = () -> {
        if (knob != null) knob.dismiss();
    };

    private void hide(long ms) {
        level.removeCallbacks(gone);
        level.postDelayed(gone, ms);
    }

    private final Chord keys = new Chord();
    private int loudBefore;
    private final Runnable alone = () -> does(keys.late());

    /** While Lumbre is on the screen, the volume keys move its own volume. Both held together talk, if we are listening. */
    private boolean turn(int code, android.view.KeyEvent e) {
        boolean up = code == android.view.KeyEvent.KEYCODE_VOLUME_UP;
        if (!up && code != android.view.KeyEvent.KEYCODE_VOLUME_DOWN || fire == null && chat == null && player == null) return false;
        android.view.View here = getWindow().getDecorView();
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0) {
                here.removeCallbacks(alone);
                here.postDelayed(alone, Chord.WAIT);
            }
            int what = keys.press(up, e.getRepeatCount() > 0);
            if (what == Chord.NOTHING && e.getRepeatCount() == 0) loudBefore = Loud.get(this);
            does(what);
        } else if (e.getAction() == android.view.KeyEvent.ACTION_UP) does(keys.release(up));
        return true;
    }

    private void does(int what) {
        if (what == Chord.LOUDER || what == Chord.SOFTER) {
            Loud.set(this, Loud.get(this) + (what == Chord.LOUDER ? 1 : -1));
            loud();
            level.setProgress(Loud.get(this));
        } else if (what == Chord.TALK) {
            Loud.set(this, loudBefore); // the first finger may have moved it
            if (knob != null) {
                level.setProgress(loudBefore);
                level.removeCallbacks(gone); // it stays while we talk: the keys belong to its window
            }
            Radio r = Radio.on;
            if (r == null || r.hearth.me == 0 || player != null) return;
            if (!r.listening) {
                toast(R.string.keys_listen);
                return;
            }
            byKeys = true;
            getWindow().getDecorView().performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            hold(true);
        } else if (what == Chord.STOP && byKeys) {
            byKeys = false;
            hold(false);
            if (knob != null) hide(1000);
        }
    }

    private boolean byKeys;

    /** The button to talk, or the keys. */
    private void hold(boolean yes) {
        if (Radio.on == null) return;
        if (yes && !allowed(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 3);
            return;
        }
        Radio.on.talk(yes, new TreeSet<>(chosen));
        if (!yes) sent();
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        return turn(e.getKeyCode(), e) || super.dispatchKeyEvent(e);
    }

    private TextView note(int text, int size) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setPadding(0, 0, 0, dp(10));
        return t;
    }

    /** What the small signs above the faces mean. */
    private void signs() {
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setPadding(dp(24), dp(16), dp(24), 0);
        String[] says = getResources().getStringArray(R.array.signs);
        for (int k = 0; k < Symbol.ALL; k++) {
            if (k == Symbol.HUNGRY) { // from here on it is no longer about the phones
                View cut = new View(this);
                cut.setBackgroundColor(0x33000000);
                LinearLayout.LayoutParams thin = new LinearLayout.LayoutParams(FILL, dp(1));
                thin.setMargins(0, dp(16), 0, dp(16));
                all.addView(cut, thin);
                TextView care = note(R.string.care, 20);
                care.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                care.setTextColor(0xFF1F1B24);
                all.addView(care);
                all.addView(note(R.string.care_help, 16));
            }
            Bitmap b = Bitmap.createBitmap(dp(34), dp(34), Bitmap.Config.ARGB_8888);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0xFFFFF1D6);
            Canvas c = new Canvas(b);
            c.drawCircle(dp(17), dp(17), dp(17), p);
            p.setColor(k <= Symbol.NOTE ? 0xFFB3261E : 0xFF3A3640);
            Symbol.draw(c, p, k, dp(17), dp(17), dp(20));
            ImageView sign = new ImageView(this);
            sign.setImageBitmap(b);
            TextView t = new TextView(this);
            t.setText(says[k]);
            t.setTextSize(16);
            t.setPadding(dp(14), dp(8), 0, dp(8));
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.addView(sign);
            line.addView(t);
            all.addView(line);
        }
        android.widget.CheckBox grow = new android.widget.CheckBox(this);
        grow.setText(R.string.grow);
        grow.setTextSize(16);
        grow.setChecked(prefs.getBoolean("grow", true));
        grow.setOnCheckedChangeListener((x, yes) -> {
            prefs.edit().putBoolean("grow", yes).apply();
            if (Radio.on != null) for (Camp one : Radio.on.camps) one.hearth.days.on(yes);
            refresh();
        });
        all.addView(grow);
        all.addView(note(R.string.grow_help, 14));
        ScrollView v = new ScrollView(this);
        v.addView(all);
        new AlertDialog.Builder(this).setTitle(R.string.signs).setView(v).setPositiveButton(android.R.string.ok, null).show();
    }

    /** Tries the loudspeaker, the microphone and the codec, one after the other. */
    private void sound() {
        Radio r = Radio.on;
        if (r == null || r.recording || r.speaking != null) return;
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 9);
            return;
        }
        audible();
        AlertDialog d = new AlertDialog.Builder(this).setTitle(R.string.sound).setMessage(getString(R.string.sound_wait)).setCancelable(false).show();
        android.media.AudioManager a = getSystemService(android.media.AudioManager.class);
        String volume = Build.MODEL + " " + Build.VERSION.RELEASE + " · volume " + Loud.get(this) + "/" + Loud.MOST + ", phone " + a.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) + "/" + a.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
        new Thread(() -> {
            Loud.begin(r);
            String report;
            try {
                report = volume + " · " + Voice.check(() -> runOnUiThread(() -> d.setMessage(getString(R.string.sound_say))));
            } finally {
                Loud.end(r);
            }
            android.util.Log.i("lumbre", report);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                d.dismiss();
                TextView t = new TextView(this);
                t.setText(getString(R.string.sound_done, report));
                t.setTextIsSelectable(true);
                t.setPadding(dp(24), dp(16), dp(24), 0);
                new AlertDialog.Builder(this).setTitle(R.string.sound).setView(t).setPositiveButton(android.R.string.ok, null).show();
            });
        }, "sound").start();
    }

    private void more() {
        Radio r = Radio.on;
        Hearth h = r == null || r.hearth.me == 0 ? null : r.hearth;
        Map<String, Runnable> items = new LinkedHashMap<>();
        Approval ready = pending();
        if (ready != null) items.put(getString(R.string.up_now, ready.version), () -> update(ready));
        if (h != null && h.admin()) items.put(getString(R.string.guard), this::review);
        if (r != null && r.last != null && r.speaking == null && !r.recording) items.put(getString(R.string.replay), () -> {
            audible();
            if (Radio.on != null) Radio.on.replay();
        });
        if (h != null && h.admin()) items.put(getString(R.string.invite), () -> invite(0));
        if (h != null && !h.others().isEmpty()) items.put(getString(R.string.family), this::family);
        if (h != null && TribePages.many()) items.put(getString(R.string.this_tribe), () -> tribes.settings(r.here));
        else if (h != null) items.put(getString(R.string.plugins), plugins::page);
        if (h != null) items.put(getString(R.string.add_tribe), tribes::add);
        items.put(getString(R.string.reach), this::reachMenu);
        if (h != null) items.put(getString(R.string.rename), this::rename);
        items.put(getString(R.string.loud), this::loud);
        if (h != null) items.put(getString(R.string.sound), this::sound);
        if (h != null) items.put(getString(R.string.signs), this::signs);
        items.put(getString(R.string.sleep_ok), this::asleep);
        items.put(getString(R.string.stop), () -> {
            if (Radio.on != null) Radio.on.stop();
            finish();
        });
        if (!TribePages.many()) items.put(getString(R.string.leave), () -> new AlertDialog.Builder(this).setMessage(R.string.leave_sure)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.leave, (x, y) -> startOver()).show());
        menu(0, items);
    }

    // ---------------------------------------------------------------- updates

    /** The approved version, if it is newer than ours. */
    private Approval pending() {
        Approval a = null; // from an admin of any of our tribes
        if (Radio.on != null) for (Camp c : Radio.on.camps) {
            Approval b = c.hearth.approved();
            if (b != null && (a == null || b.version > a.version)) a = b;
        }
        return a != null && a.version > Update.version(this) ? a : null;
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

    private boolean mayInstall(int version) {
        if (getPackageManager().canRequestPackageInstalls()) return true;
        prefs.edit().putBoolean("resume", true).putInt("resume.version", version).commit(); // Android closes Lumbre when this is allowed: see ask
        toast(R.string.up_allow);
        startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
        return false;
    }

    /** A member's update: the exact file an admin approved, or nothing. */
    private void update(Approval a) {
        if (mayInstall(a.version)) away(() -> {
            byte[] apk = Update.download(a.version);
            if (!Update.hash(apk).equals(a.hash)) return () -> tell(R.string.up_wrong);
            prefs.edit().putInt("trying", a.version).remove("why").commit();
            Update.install(this, apk);
            return null;
        });
    }

    void tell(int text) {
        new AlertDialog.Builder(this).setMessage(text).setPositiveButton(android.R.string.ok, null).show();
    }

    /** The admin's desk: what changed, try it here first, then approve it for the family. */
    private void review() {
        away(() -> {
            Update u = Update.look();
            Approval mine = Update.installed(this);
            return () -> review(u, mine);
        });
    }

    private void review(Update u, Approval mine) {
        String trusted = prefs.getString("trusted", ""), newest = u.changes.isEmpty() ? "" : u.changes.get(0).id, published = u.knows(u.commit) ? u.commit : newest;
        StringBuilder s = new StringBuilder(getString(R.string.guard_here, mine.version, Approval.code(mine.hash)));
        if (u.latest > mine.version) s.append('\n').append(getString(R.string.guard_latest, u.latest));
        if (Radio.on != null) for (Tribe.Person p : Radio.on.hearth.others()) {
            int has = Radio.on.hearth.version(p.id);
            s.append('\n').append(has >= mine.version ? "\u2713 " : "\u25cb ").append(p.name).append(": ").append(has == 0 ? getString(R.string.guard_unknown) : "1." + has);
        }
        s.append("\n\n");
        boolean strange = !trusted.isEmpty() && !u.knows(trusted), any = false;
        if (strange) s.append(getString(R.string.guard_gap)).append("\n\n");
        boolean out = !u.knows(u.commit); // GitHub tells first what is written and not published yet
        StringBuilder soon = new StringBuilder();
        for (Update.Change c : u.changes) {
            if (c.id.equals(trusted)) break;
            out |= c.id.equals(u.commit);
            any |= out;
            strange |= c.strange;
            (out ? s : soon).append(c.strange ? "\u26a0 " : "\u2022 ").append(c.who).append(": ").append(c.what).append('\n');
        }
        if (any) s.append(getString(R.string.guard_ask));
        else if (soon.length() == 0) s.append(getString(R.string.guard_none));
        if (soon.length() > 0) s.append(any ? "\n\n" : "").append(getString(R.string.guard_soon)).append("\n\n").append(soon);
        boolean approved = Radio.on != null && mine.same(Radio.on.hearth.approved());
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
                    prefs.edit().putString("trusted", published).apply(); // what comes later is to be looked at later
                    for (Camp c : Radio.on.camps) if (c.hearth.admin()) c.hearth.approve(mine);
                    toast(R.string.guard_done);
                }
            };
        }));
        else if (soon.length() > 0) d.setPositiveButton(R.string.guard_github, (x, y) -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + Update.REPO + "/actions/workflows/build.yml"))));
        d.show();
    }

    /** The admin compares the code with the one given outside GitHub, before anything is installed. */
    private void tryFirst(int version) {
        if (mayInstall(version)) away(() -> {
            byte[] apk = Update.download(version);
            String code = Approval.code(Update.hash(apk));
            return () -> new AlertDialog.Builder(this).setTitle(code).setMessage(R.string.guard_code)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.guard_try, (x, y) -> away(() -> {
                        prefs.edit().putInt("trying", version).remove("why").commit(); // then it asks about the others by itself
                        Update.install(this, apk);
                        return null;
                    })).show();
        });
    }

    private static final int ONCE = -1, MEET = -2;
    private int wish = Reach.ASK; // what was being chosen when Android asked for permission

    /** What to do without coverage: planes, mountains and blackouts. */
    private void reach(int how) {
        boolean blue = how != Reach.ASK && how != Reach.NEVER;
        if (blue && Build.VERSION.SDK_INT < 29) {
            toast(R.string.blue_old);
            return;
        }
        wish = how;
        String[] needs = Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION}; // older Androids file Bluetooth search under location
        if (blue) for (String n : needs) if (!allowed(n)) {
            requestPermissions(needs, 4);
            return;
        }
        if (how != ONCE && how != MEET) prefs.edit().putInt("reach", how).commit();
        android.bluetooth.BluetoothAdapter a = getSystemService(android.bluetooth.BluetoothManager.class).getAdapter();
        boolean now = how != Reach.AUTO || Radio.on == null || !Radio.on.linked; // with coverage there is no hurry
        if (blue && now && a != null && !a.isEnabled()) startActivityForResult(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE), 3);
        if (Radio.on == null) return;
        if (how == ONCE) Radio.on.only();
        else if (how == MEET) Radio.on.meet();
        else Radio.on.openBlue();
        refresh();
    }

    private AlertDialog offer;

    /** There is no coverage. The person decides once, and does not have to remember anything. */
    private void offer() {
        if (offer != null && offer.isShowing()) return;
        offer = new AlertDialog.Builder(this).setTitle(R.string.no_cover).setMessage(R.string.reach_ask)
                .setPositiveButton(R.string.reach_always, (d, w) -> reach(Reach.AUTO))
                .setNeutralButton(R.string.reach_once, (d, w) -> reach(ONCE))
                .setNegativeButton(R.string.reach_no, null).show();
    }

    private void reachMenu() {
        String[] ways = getResources().getStringArray(R.array.reach);
        int now = Radio.on == null ? prefs.getInt("reach", Reach.ASK) : Radio.on.mode();
        new AlertDialog.Builder(this).setTitle(R.string.reach).setSingleChoiceItems(ways, now, (d, i) -> {
            d.dismiss();
            reach(i);
        }).show();
    }

    /** After sending anything: did it have a way out? */
    void sent() {
        if (Radio.on == null) return;
        Radio.on.wrote();
        tribes.said();
        if (Radio.on.offer(true)) offer();
    }

    private void rename() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        box.setBackgroundColor(DEEP);
        EditText f = field(getString(R.string.your_name), prefs.getString("name", ""));
        AlertDialog.Builder rename = new AlertDialog.Builder(this);
        RoundButton.Back arrow = new RoundButton.Back(this, v -> { });
        box.addView(arrow, new LinearLayout.LayoutParams(dp(48), dp(48)));
        box.addView(animals(), centered());
        box.addView(f, wide(0));
        box.addView(new View(this), wide(16));
        AlertDialog dialog = rename.setView(box)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    if (!introduce(f) || Radio.on == null) return;
                    for (Camp c : Radio.on.camps) {
                        c.hearth.name = prefs.getString("name", "");
                        c.hearth.animal = animal;
                        Radio.on.later(c.hearth::hello, 0);
                    }
                    refresh();
                }).show();
        arrow.setOnClickListener(v -> dialog.cancel());
    }

    // ---------------------------------------------------------------- 5. the messages

    void messages(Set<Integer> with) {
        if (Radio.on == null) return;
        Set<Integer> people = new TreeSet<>(with);
        leaveAll();
        camp = Radio.on.here.id;
        chosen.clear();
        chosen.addAll(people);
        circle = Radio.on.hearth.circle(people);
        search = "";
        shown = 60;
        drawn = "";
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(people.isEmpty() ? 0xB310202C : 0xCC341C3E); // another light, so that nobody mistakes one for the other
        root.setPadding(dp(8), dp(8), dp(8), dp(4));
        find = field(getString(R.string.search), "");
        find.setVisibility(View.GONE);
        find.addTextChangedListener(watch(words -> {
            search = words;
            drawChat();
        }));
        LinearLayout top = new LinearLayout(this);
        View arrow = backArrow();
        LinearLayout.LayoutParams start = new LinearLayout.LayoutParams(dp(48), dp(48));
        start.setMargins(0, dp(9), dp(4), 0);
        top.addView(arrow, start);
        faces = new LinearLayout(this);
        android.widget.HorizontalScrollView row = new android.widget.HorizontalScrollView(this);
        row.setHorizontalScrollBarEnabled(false);
        row.addView(faces);
        row.setOnScrollChangeListener((v, x, y, a, b) -> along = x);
        top.addView(row, new LinearLayout.LayoutParams(0, WRAP, 1));
        root.addView(top);
        root.addView(outings.strip(), wide(4));
        note = words(R.string.unlinked, 15, false);
        note.setPadding(dp(8), dp(4), dp(8), 0);
        root.addView(note);
        root.addView(find, wide(8));

        chat = new LinearLayout(this);
        chat.setOrientation(LinearLayout.VERTICAL);
        chatScroll = new ScrollView(this);
        chatScroll.setFillViewport(true);
        chat.setGravity(Gravity.BOTTOM);
        chatScroll.addView(chat, new FrameLayout.LayoutParams(FILL, WRAP));
        root.addView(chatScroll, new LinearLayout.LayoutParams(FILL, 0, 1));

        write = field(people.isEmpty() ? getString(R.string.write) : getString(R.string.write_to, names(people)), "");
        write.setSingleLine(false);
        write.setMaxLines(4);
        write.setTextColor(FireView.CREAM);
        write.setHintTextColor(0xFFDCCFBE);
        write.setBackground(round(people.isEmpty() ? 0xFF1B3341 : 0xFF2A1933, 26));
        write.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        RoundButton plus = new RoundButton(this, RoundButton.PLUS), send = new RoundButton(this, RoundButton.SEND);
        plus.show(false, getString(R.string.plus));
        plus.onChange = x -> plus();
        send.show(false, getString(R.string.send));
        EditText line = write;
        send.onChange = x -> {
            if (post(line.getText().toString())) line.setText("");
        };
        mic = microphone();
        FrameLayout big = new FrameLayout(this); // the microphone, until there is something to send
        big.addView(mic, new FrameLayout.LayoutParams(FILL, FILL));
        big.addView(send, new FrameLayout.LayoutParams(FILL, FILL));
        RoundButton voice = mic;
        swap = () -> {
            boolean empty = voice.on || line.getText().toString().trim().isEmpty(); // never from under a finger
            voice.setVisibility(empty ? View.VISIBLE : View.INVISIBLE);
            send.setVisibility(empty ? View.INVISIBLE : View.VISIBLE);
        };
        line.addTextChangedListener(watch(words -> {
            light(line.getText(), Shop.asks(words));
            send.show(false, getString(Shop.asks(words) > 0 ? R.string.to_list : R.string.send));
            swap.run();
        }));
        line.setText(drafts.getOrDefault(place(), ""));
        swap.run();
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(plus, new LinearLayout.LayoutParams(dp(60), dp(60)));
        bar.addView(line, new LinearLayout.LayoutParams(0, WRAP, 1));
        bar.addView(big, new LinearLayout.LayoutParams(dp(100), dp(100)));
        root.addView(bar);
        says = small(R.string.hold);
        says.setGravity(Gravity.END);
        says.setPadding(dp(8), 0, dp(8), dp(4));
        root.addView(says);
        FrameLayout layers = new FrameLayout(this);
        backdrop = new FireView(this);
        backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        layers.addView(backdrop, new FrameLayout.LayoutParams(FILL, FILL));
        layers.addView(root, new FrameLayout.LayoutParams(FILL, FILL));
        plans.handle(layers, circle, people);
        FireView fireBehind = backdrop;
        bar.addOnLayoutChangeListener((v, l, t, right, bottom, a, b, c, d) -> {
            fireBehind.foot = Math.min(layers.getHeight() / 2, dp(196));
            fireBehind.invalidate();
        });
        show(layers, root);
        refresh();
    }

    /** The word that sends it to the shopping list lights up, so that it is clear where it goes. */
    private static void light(android.text.Editable words, int end) {
        for (Object o : words.getSpans(0, words.length(), Lit.class)) words.removeSpan(o);
        if (end > 0) words.setSpan(new Lit(), 0, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static final class Lit extends android.text.style.BackgroundColorSpan {
        Lit() {
            super(FLAME);
        }

        @Override
        public void updateDrawState(android.text.TextPaint p) {
            super.updateDrawState(p);
            p.setColor(INK);
            p.setFakeBoldText(true);
        }
    }

    private EditText find;

    static android.text.TextWatcher watch(java.util.function.Consumer<String> heard) {
        return new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) { }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                heard.accept(e.toString());
            }
        };
    }

    /** A private conversation in another tribe. */
    void messages(Camp c, int person) {
        if (Radio.on == null) return;
        Radio.on.go(c);
        if (Radio.on.here == c) messages(java.util.Collections.singleton(person));
    }

    private String place() {
        return camp + " " + circle;
    }

    /** Everything that is not words or voice. */
    private void plus() {
        Map<String, Runnable> items = new LinkedHashMap<>();
        items.put(getString(R.string.camera), this::camera);
        items.put(getString(R.string.outing), outings::outing);
        for (int text : new int[]{R.string.im_ok, R.string.where, R.string.help}) items.put(getString(text), () -> post(getString(text)));
        items.put(getString(R.string.search), () -> {
            boolean open = find.getVisibility() == View.VISIBLE;
            find.setText("");
            find.setVisibility(open ? View.GONE : View.VISIBLE);
            if (!open) find.requestFocus();
        });
        menu(0, items);
    }

    /** The conversations: everybody, each person, and the groups that somebody has begun. Always in the same order. */
    private void drawFaces(Hearth h) {
        Map<Set<Integer>, String> all = new LinkedHashMap<>();
        all.put(new TreeSet<>(), TribePages.many() ? Radio.on.here.name() : getString(R.string.everybody));
        for (Tribe.Person p : h.others()) all.put(new TreeSet<>(java.util.Collections.singleton(p.id)), Radio.on.called(p.id));
        List<Set<Integer>> groups = new java.util.ArrayList<>();
        for (Item i : h.circles()) if (!i.family && partners(i).size() > 1 && all.keySet().stream().flatMap(Set::stream).collect(java.util.stream.Collectors.toSet()).containsAll(partners(i))) groups.add(partners(i));
        if (chosen.size() > 1 && !groups.contains(chosen)) groups.add(new TreeSet<>(chosen));
        groups.sort((a, b) -> a.toString().compareTo(b.toString()));
        for (Set<Integer> g : groups) all.put(g, names(g));
        StringBuilder now = new StringBuilder();
        for (Map.Entry<Set<Integer>, String> e : all.entrySet()) {
            now.append(e);
            for (int id : e.getKey()) now.append(h.tribe.get(id).animal);
        }
        if (!around.contentEquals(now)) {
            around = now.toString();
            faces.removeAllViews();
            for (Map.Entry<Set<Integer>, String> e : all.entrySet()) {
                int[] animals = new int[e.getKey().size()];
                int n = 0;
                for (int id : e.getKey()) animals[n++] = h.tribe.get(id).animal;
                boolean here = e.getKey().equals(chosen);
                Face f = new Face(this, e.getValue(), animals, here, v -> {
                    if (!here) messages(e.getKey());
                });
                f.setTag(h.circle(e.getKey()));
                faces.addView(f);
                if (here) faces.post(() -> { // where it was, unless the open one would be out of sight
                    if (!(f.getParent() instanceof View) || !(f.getParent().getParent() instanceof View)) return;
                    View row = (View) f.getParent().getParent();
                    row.scrollTo(Math.max(f.getRight() - row.getWidth(), Math.min(along, f.getLeft())), 0);
                });
            }
        }
        for (int i = 0; i < faces.getChildCount(); i++) ((Face) faces.getChildAt(i)).show(h.fresh((long) faces.getChildAt(i).getTag()));
    }

    // ---------------------------------------------------------------- 6. photos and videos

    String recipients() {
        return getString(R.string.only_for, chosen.isEmpty() ? getString(R.string.everybody) : names(chosen));
    }

    /** Tap for a photo, hold for a video. Nothing is sent before the person has seen it. */
    private void camera() {
        returnChat = chat != null;
        if (Radio.on == null || Radio.on.hearth.me == 0) return;
        if (!allowed(Manifest.permission.CAMERA) || !allowed(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, 5);
            return;
        }
        Set<Integer> to = new TreeSet<>(chosen);
        leaveAll();
        chosen.addAll(to);
        viewing = true;
        camera = new CameraView(this);
        CameraView cam = camera;
        java.io.File film = film();
        TextView hint = words(R.string.camera_help, 16, false);
        hint.setText(recipients() + "\n" + getString(R.string.camera_help));
        RoundButton shutter = new RoundButton(this, RoundButton.CAMERA);
        shutter.show(false, getString(R.string.camera));
        shutter.onChange = x -> cam.photo(this::reviewPhoto); // for screen readers
        Runnable finish = () -> {
            shutter.show(false, getString(R.string.camera));
            if (cam.done()) reviewFilm(film);
        };
        cam.onFull = finish;
        android.os.Handler wait = new android.os.Handler(android.os.Looper.getMainLooper());
        boolean[] filming = {false};
        Runnable start = () -> {
            filming[0] = cam.record(film);
            shutter.show(filming[0], getString(R.string.camera));
        };
        shutter.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_DOWN) wait.postDelayed(start, 350);
            else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) {
                wait.removeCallbacks(start);
                if (filming[0]) finish.run();
                else if (a == android.view.MotionEvent.ACTION_UP) cam.photo(this::reviewPhoto);
                filming[0] = false;
            }
            return true;
        });
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(0, dp(52), 1);
        bar.addView(quiet(R.string.gallery, v -> gallery()), side);
        bar.addView(shutter, new LinearLayout.LayoutParams(dp(110), dp(110)));
        bar.addView(quiet(R.string.flip, v -> cam.flip()), side);
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.VERTICAL);
        foot.setPadding(dp(12), dp(12), dp(12), dp(12));
        foot.setBackgroundColor(0xB317405A);
        foot.addView(hint);
        foot.addView(bar);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        root.addView(cam, new FrameLayout.LayoutParams(FILL, FILL));
        root.addView(foot, new FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM));
        overlayArrow(root);
        show(root, foot);
    }

    /** A video on its way in. The only file that is ever open, and only for a moment. */
    private java.io.File film() {
        return new java.io.File(getCacheDir(), "film.mp4");
    }

    private void gallery() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        startActivityForResult(i, 1);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code == 3 && Radio.on != null) Radio.on.openBlue(); // Bluetooth is on, or not
        if (code == 6 && result == RESULT_OK) tribes.count(true);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        if (code == 2) away(() -> { // a photo of the invitation, taken with any camera
            byte[] raw = Pictures.invitation(Pictures.fromGallery(this, u));
            Keys k = Keys.fromBytes(raw);
            return k != null ? () -> scanned(k) : () -> tell(Keys.ours(raw) ? R.string.scan_old : R.string.scan_none);
        });
        if (code == 4) outings.open(u);
        if (code != 1) return;
        String kind = String.valueOf(getContentResolver().getType(u));
        away(() -> {
            if (!kind.startsWith("video/")) {
                Bitmap b = Pictures.fromGallery(this, u);
                return () -> reviewPhoto(b);
            }
            java.io.File film = film();
            try {
                Pictures.clean(this, u, film);
            } catch (java.io.IOException e) {
                film.delete();
                return () -> tell("too big".equals(e.getMessage()) ? R.string.too_big : R.string.bad_film);
            }
            return () -> reviewFilm(film);
        });
    }

    private void reviewPhoto(Bitmap b) {
        if (b == null) return;
        check(b, () -> away(() -> {
            byte[] jpeg = Pictures.jpeg(b);
            return share(Item.PHOTO, new java.io.ByteArrayInputStream(jpeg), jpeg.length, b.getWidth(), b.getHeight());
        }), () -> { });
    }

    private void reviewFilm(java.io.File film) {
        away(() -> {
            Object[] d = Pictures.describe(film.getPath());
            if (d == null || film.length() > Item.MOST) {
                film.delete();
                return () -> tell(d == null ? R.string.bad_film : R.string.too_big);
            }
            return () -> check((Bitmap) d[2], () -> away(() -> {
                try (java.io.InputStream in = new java.io.BufferedInputStream(new java.io.FileInputStream(film), 1 << 16)) {
                    return share(Item.VIDEO, in, (int) film.length(), (Integer) d[0], (Integer) d[1]);
                } finally {
                    film.delete(); // the open copy was only passing through
                }
            }), film::delete);
        });
    }

    private Runnable share(int kind, java.io.InputStream in, int size, int wide, int high) throws java.io.IOException {
        Radio r = Radio.on;
        Item i = r == null ? null : r.hearth.share(kind, in, size, wide, high, new TreeSet<>(sending));
        return i == null ? () -> tell(R.string.no_room) : null;
    }

    private Set<Integer> sending = new TreeSet<>(); // fixed when the person taps "send"

    /** What it looks like and whom it is for, before it goes. */
    private void check(Bitmap b, Runnable send, Runnable drop) {
        Set<Integer> to = new TreeSet<>(chosen);
        leaveAll();
        viewing = true;
        LinearLayout foot = new LinearLayout(this);
        foot.setPadding(dp(12), dp(12), dp(12), dp(12));
        foot.setOrientation(LinearLayout.VERTICAL);
        TextView who = words(R.string.everybody, 20, true);
        who.setText(recipients());
        foot.addView(who);
        foot.addView(button(R.string.send, true, v -> {
            sending = to;
            returnFromMedia();
            send.run();
            sent();
        }), wide(8));
        foot.addView(button(R.string.discard, false, v -> {
            drop.run();
            returnFromMedia();
        }), wide(8));
        full(b, foot);
    }

    private void full(Bitmap b, LinearLayout foot) {
        ImageView v = new ImageView(this);
        v.setImageBitmap(b);
        v.setAdjustViewBounds(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(DEEP);
        root.addView(v, new LinearLayout.LayoutParams(FILL, 0, 1));
        root.addView(foot);
        root.addView(backArrow(), 0);
        show(root, root);
    }

    /** One photo or video, as large as the screen. */
    private void view(Item i) {
        Radio r = Radio.on;
        if (r == null) return;
        Set<Integer> to = new TreeSet<>(chosen);
        away(() -> {
            Bitmap b = Pictures.show(r.hearth, i, 1600);
            return () -> {
                if (b == null) {
                    tell(R.string.bad_film);
                    return;
                }
                leaveAll();
                viewing = true;
                returnChat = true;
                LinearLayout foot = new LinearLayout(this);
                foot.setPadding(dp(12), dp(12), dp(12), dp(12));
                LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, WRAP, 1);
                half.setMargins(dp(4), 0, dp(4), 0);
                foot.addView(button(R.string.save, false, v -> away(() -> {
                    if (Build.VERSION.SDK_INT < 29) return () -> tell(R.string.save_old);
                    Pictures.save(this, r.hearth, i);
                    return () -> toast(R.string.saved);
                })), half);
                foot.addView(button(R.string.done, true, v -> messages(to)), half);
                if (i.kind == Item.PHOTO) full(b, foot);
                else play(r.hearth, i, b, foot);
            };
        });
    }

    private void play(Hearth h, Item i, Bitmap b, LinearLayout foot) {
        android.view.SurfaceView v = new android.view.SurfaceView(this);
        FrameLayout stage = new FrameLayout(this);
        int wide = getResources().getDisplayMetrics().widthPixels, high = Math.min(wide * b.getHeight() / b.getWidth(), getResources().getDisplayMetrics().heightPixels * 7 / 10);
        stage.addView(v, new FrameLayout.LayoutParams(high * b.getWidth() / b.getHeight(), high, Gravity.CENTER));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(DEEP);
        root.addView(stage, new LinearLayout.LayoutParams(FILL, 0, 1));
        root.addView(foot);
        root.addView(backArrow(), 0);
        show(root, root);
        if (player == null) Loud.begin(getApplicationContext());
        android.media.MediaPlayer p = player = new android.media.MediaPlayer();
        stage.setOnClickListener(x -> {
            if (player != p) return;
            if (p.isPlaying()) p.pause();
            else p.start();
        });
        v.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(android.view.SurfaceHolder holder) {
                if (player != p) return;
                try {
                    p.setDisplay(holder);
                    p.setDataSource(Pictures.source(h, i));
                    p.setOnPreparedListener(x -> p.start());
                    p.prepareAsync();
                } catch (RuntimeException e) {
                    toast(R.string.bad_film);
                }
            }

            @Override
            public void surfaceChanged(android.view.SurfaceHolder holder, int f, int w, int hh) { }

            @Override
            public void surfaceDestroyed(android.view.SurfaceHolder holder) { }
        });
    }

    private static String weight(int bytes) {
        return Math.max(1, Math.round(bytes / 1048576f)) + " MB";
    }

    /** The picture inside a bubble, or a line that says how it is doing. */
    private void picture(LinearLayout bubble, TextView text, Hearth h, Item i) {
        if (i.kind == Item.VIDEO && i.time < System.currentTimeMillis() - Voices.KEEP) {
            text.setText(R.string.film_gone);
            return;
        }
        if (!i.whole) {
            int here = h.progress(i);
            text.setText((h.missing(i) ? "\u26a0  " : "") + (here > 0 ? getString(i.kind == Item.PHOTO ? R.string.photo : R.string.video) + "  " + here + " %"
                    : i.kind == Item.PHOTO ? getString(R.string.photo_coming) : getString(R.string.film_tap, weight(i.size))));
            bubble.setOnClickListener(v -> {
                if (h.missing(i)) missing();
                else if (i.kind == Item.VIDEO) h.wish(i);
            });
            return;
        }
        ImageView v = new ImageView(this);
        int wide = dp(220), high = i.wide > 0 ? Math.min(dp(300), wide * i.high / i.wide) : wide;
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setContentDescription(getString(i.kind == Item.PHOTO ? R.string.photo : R.string.video));
        bubble.addView(v, 0, new LinearLayout.LayoutParams(wide, high));
        text.setText(i.kind == Item.VIDEO ? "\u25b6  " + getString(R.string.video) : "");
        if (i.kind == Item.PHOTO) text.setVisibility(View.GONE);
        bubble.setOnClickListener(x -> view(i));
        Bitmap ready = Pictures.SMALL.get(i.id);
        if (ready != null) v.setImageBitmap(ready);
        else painter.execute(() -> {
            Bitmap b = Pictures.show(h, i, 480);
            if (b == null) return;
            Pictures.SMALL.put(i.id, b);
            runOnUiThread(() -> v.setImageBitmap(b));
        });
    }

    private final java.util.concurrent.ExecutorService painter = java.util.concurrent.Executors.newSingleThreadExecutor();

    private boolean post(String text) {
        if (Radio.on != null && Shop.asks(text) > 0) {
            String list = Shop.asked(text);
            if (Shop.read(list).isEmpty()) { // only the word: let us see the list
                plans.shopping();
                return true;
            }
            Radio.on.hearth.tasks.need(new TreeSet<>(chosen), list);
            text = Shop.CART + list;
        }
        boolean ok = Radio.on != null && Radio.on.hearth.write(text, new TreeSet<>(chosen));
        if (ok) sent();
        return ok;
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && chat != null) drawChat();
    }

    private void drawChat() {
        Radio r = Radio.on;
        if (r == null || chat == null) return;
        Hearth h = r.hearth;
        if (Radio.screen && hasWindowFocus() && !getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) {
            h.read(circle);
            Radio.reading = Radio.place(r.here, circle);
            getSystemService(android.app.NotificationManager.class).cancel(Radio.reading, 2);
        }
        outings.drawStrip(h);
        List<Item> all = h.circle(circle, search);
        all.removeIf(i -> i.kind == Item.VOICE && i.length > 0 && i.length < 5); // a button touched by mistake
        StringBuilder now = new StringBuilder(all.size() + " " + shown + " " + search);
        int from = Math.max(0, all.size() - shown);
        for (Item i : all.subList(from, all.size())) now.append(' ').append(i.id).append(' ').append(i.kind).append(' ').append(i.reached.size()).append(' ').append(i.length).append(i.unsure).append(i.guest).append(!mineHeld(h, i)).append(h.missing(i)).append(i.media() ? h.progress(i) : 0).append(i.kind == Item.OUTING ? outings.standing(h.outings.walk(i)) + h.outings.walk(i).guards + h.outings.walk(i).points.size() + (h.outings.walk(i).plan != null) : "");
        if (drawn.contentEquals(now)) return; // nothing new to draw
        drawn = now.toString();
        chat.removeAllViews();
        if (all.isEmpty()) chat.addView(words(!search.isEmpty() ? R.string.not_found : circle == 0 ? R.string.no_notes : R.string.no_private, 17, false), wide(40));
        if (from > 0) chat.addView(quiet(R.string.earlier, v -> {
            shown += 200;
            drawChat();
        }), wide(8));
        java.text.DateFormat clock = android.text.format.DateFormat.getTimeFormat(this);
        String before = "";
        for (Item i : all.subList(from, all.size())) {
            String day = android.text.format.DateUtils.isToday(i.time) ? getString(R.string.today) : android.text.format.DateUtils.formatDateTime(this, i.time,
                    android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY);
            if (!day.equals(before)) chat.addView(words(R.string.today, 14, false), wide(12));
            if (!day.equals(before)) ((TextView) chat.getChildAt(chat.getChildCount() - 1)).setText(day);
            before = day;
            chat.addView(bubble(r, i, clock), wide(8));
        }
        if (shown == 60) chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private boolean mineHeld(Hearth h, Item i) {
        return i.author == h.me && !i.family && !unproven(set(i.list)).isEmpty();
    }

    private View bubble(Radio r, Item i, java.text.DateFormat clock) {
        Hearth h = r.hearth;
        if (i.kind == Item.DELETED) {
            TextView line = words(R.string.message_deleted, 14, false);
            line.setPadding(dp(16), dp(10), dp(16), dp(10));
            return line;
        }
        boolean mine = i.author == h.me;
        StringBuilder under = new StringBuilder(mine || !i.family && i.list.length == 2 ? "" : r.called(i.author) + "  ").append(clock.format(new java.util.Date(i.time)));
        if (mine) {
            Set<Integer> has = new TreeSet<>(i.reached);
            has.remove(h.me);
            under.append("  ").append(i.family && has.size() >= i.list.length - 1 ? getString(R.string.reached_all)
                    : !i.family && has.isEmpty() && !unproven(set(i.list)).isEmpty() ? getString(R.string.held)
                    : has.isEmpty() ? getString(R.string.waiting, names(set(i.list))) : getString(R.string.reached, names(has)));
        }
        if (i.unsure || i.guest) under.append("  ").append(getString(R.string.unsure));
        TextView text = new TextView(this), small = new TextView(this);
        if (!i.media()) text.setText(i.kind == Item.TEXT ? i.text : i.kind == Item.OUTING ? "" : i.time < r.now() - Voices.KEEP ? getString(R.string.voice_gone)
                : h.missing(i) ? "\u26a0  " + getString(R.string.voice_missing) : i.length == 0 ? getString(R.string.voice_coming) : "\u25b6  " + String.format("%d:%02d", i.length / 600, i.length / 10 % 60));
        text.setTextSize(18);
        text.setTextColor(mine ? INK : FireView.CREAM);
        small.setText(under);
        small.setTextSize(13);
        small.setTextColor(mine ? INK : FireView.CREAM);
        LinearLayout bubble = new LinearLayout(this);
        bubble.setOrientation(LinearLayout.VERTICAL);
        bubble.setPadding(dp(16), dp(10), dp(16), dp(10));
        bubble.setBackground(round(mine ? 0xFFFFD08A : i.family ? 0xFF2F5A6E : 0xFF6B4A78, 20));
        bubble.addView(text);
        bubble.addView(small);
        if (i.media()) picture(bubble, text, h, i);
        if (i.kind == Item.TEXT && i.text.startsWith(Shop.CART)) bubble.setOnClickListener(v -> plans.shopping());
        if (i.kind == Item.OUTING) outings.route(bubble, text, h, i);
        if (i.kind == Item.VOICE) bubble.setOnClickListener(v -> {
            if (h.missing(i)) missing();
            if (i.length == 0) return;
            audible();
            r.play(i); // what there is of it
        });
        if (text.getText().toString().startsWith("\u25b6")) text.setTextSize(24);
        if (mine) bubble.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this).setMessage(R.string.delete_sure).setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.delete, (d, w) -> h.delete(i)).show();
            return true;
        });
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.BOTTOM | (mine ? Gravity.END : Gravity.START));
        row.setPadding(dp(mine ? 48 : 0), 0, dp(mine ? 0 : 48), 0);
        if (!mine) {
            Tribe.Person p = h.tribe.get(i.author);
            ImageView face = new ImageView(this);
            face.setImageBitmap(portrait(p == null ? 0 : p.animal));
            row.addView(face, new LinearLayout.LayoutParams(dp(44), dp(44)));
        }
        row.addView(bubble);
        return row;
    }

    // ---------------------------------------------------------------- 3. the invitation

    /** A QR for somebody new (0), or to give a person their place back on another phone. It works once, for ten minutes. */
    private void invite(int person) {
        Radio r = Radio.on;
        if (r == null || !r.hearth.admin()) return;
        leaveAll();
        inviting = true;
        entries = r.entries;
        getWindow().addFlags((r.hearth.passing && person == 0 ? 0 : WindowManager.LayoutParams.FLAG_SECURE) | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        boolean[][] m = Qr.draw(r.invitation(person));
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
        page.addView(backArrow());
        TextView title = words(R.string.invite_title, 28, true);
        if (person != 0) title.setText(getString(R.string.back_title, r.called(person)));
        page.addView(title);
        page.addView(v, square);
        page.addView(words(person == 0 ? r.hearth.passing ? R.string.passing_help : R.string.invite_help : R.string.back_help, 17, false));
        page.addView(button(R.string.done, true, x -> home()), wide(24));
    }

    private void leaveInvite() {
        inviting = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // ---------------------------------------------------------------- 4. the scanner

    private void scanner() {
        scan = new ScanView(this, this::scanned);
        TextView hint = words(R.string.scan_help, 18, false);
        scan.onOld = () -> hint.setText(R.string.scan_old);
        scan.onSlow = () -> hint.setText(getString(R.string.scan_slow, scan.looks));
        hint.setBackgroundColor(0xCC17405A);
        hint.setPadding(dp(24), dp(20), dp(24), dp(20));
        FrameLayout root = new FrameLayout(this);
        root.addView(scan, new FrameLayout.LayoutParams(FILL, FILL));
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.VERTICAL);
        foot.setBackgroundColor(0xCC17405A);
        foot.setPadding(dp(24), dp(16), dp(24), dp(16));
        hint.setBackgroundColor(0);
        hint.setPadding(0, 0, 0, dp(12));
        foot.addView(hint);
        foot.addView(button(R.string.scan_photo, false, v -> startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 2)));
        root.addView(foot, new FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM));
        overlayArrow(root);
        show(root, foot);
    }

    /** The camera has read an invitation. */
    void scanned(Keys k) {
        getWindow().getDecorView().performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        if (TribePages.inside(k)) {
            home();
            tell(R.string.same_tribe);
        } else if (!k.returning() || Vault.any(this)) who(k);
        else enter(k, new EditText[2]);
    }

    private void closeScan() {
        if (scan != null) scan.close();
        scan = null;
    }

    /** Something in Android keeps messages from arriving. We say it once a week, until it is right or they say no more. */
    private void arrive() {
        Radio r = Radio.on;
        long asked = prefs.getLong("asked.sleep", 0), now = System.currentTimeMillis();
        if (asked == 0) prefs.edit().putLong("asked.sleep", now - 6 * 24 * 60 * 60_000L).apply(); // tomorrow, not on the first day
        if (r == null || r.hearth.me == 0 || r.recording || asked == 0 || now - asked < 7 * 24 * 60 * 60_000L) return;
        if (!getSystemService(android.app.NotificationManager.class).areNotificationsEnabled()) {
            prefs.edit().putLong("asked.sleep", now).apply();
            new AlertDialog.Builder(this).setMessage(R.string.notices_off).setNegativeButton(R.string.later, null).setPositiveButton(R.string.allow, (d, w) ->
                    startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()))).show();
        } else if (!getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) asleep();
    }

    /** Android's own question does not say what it is for. So we say it before. */
    private void asleep() {
        if (getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) {
            tell(R.string.sleep_done);
            return;
        }
        prefs.edit().putLong("asked.sleep", System.currentTimeMillis()).apply();
        new AlertDialog.Builder(this).setTitle(R.string.sleep_title).setMessage(R.string.battery_help).setNegativeButton(R.string.later, null)
                .setPositiveButton(R.string.allow, (d, w) -> startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())))).show();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] granted) {
        if (code == 2 && allowed(Manifest.permission.CAMERA)) scanner();
        else if (code == 11) plugins.allowed();
        else if (code == 7) {
            if (allowed(Manifest.permission.ACCESS_FINE_LOCATION)) outings.outing();
            else toast(R.string.need_place);
        } else if (code == 5 && allowed(Manifest.permission.CAMERA) && allowed(Manifest.permission.RECORD_AUDIO)) camera();
        else if (code == 4) {
            boolean all = granted.length > 0;
            for (int g : granted) all &= g == PackageManager.PERMISSION_GRANTED;
            if (all) reach(wish);
            else toast(R.string.blue_denied);
        } else if (code == 3 && !allowed(Manifest.permission.RECORD_AUDIO)) toast(R.string.need_mic);
        else if (code == 1 && !getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()))
            asleep();
    }

    // ---------------------------------------------------------------- small helpers

    boolean allowed(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    void toast(int text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** Shows a full-bleed screen and keeps "inner" clear of the status bar, buttons and keyboard. */
    @SuppressWarnings("deprecation")
    void show(View root, View inner) {
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        int l = inner.getPaddingLeft(), t = inner.getPaddingTop(), r = inner.getPaddingRight(), b = inner.getPaddingBottom();
        boolean bottomOnly = root != inner && !(root instanceof ScrollView) && backdrop == null;
        root.setOnApplyWindowInsetsListener((v, i) -> {
            int top = i.getSystemWindowInsetTop() + outings.room(); // room for the red bar
            inner.setPadding(l, t + (bottomOnly ? 0 : top), r, b + i.getSystemWindowInsetBottom());
            return i.replaceSystemWindowInsets(i.getSystemWindowInsetLeft(), top, i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom());
        });
        setContentView(root);
        outings.shown();
        root.requestApplyInsets();
    }

    LinearLayout page() {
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

    TextView words(int text, int size, boolean title) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(FireView.CREAM);
        v.setGravity(Gravity.CENTER);
        if (title) v.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        else v.setLineSpacing(0, 1.15f);
        return v;
    }

    Button button(int text, boolean main, View.OnClickListener tap) {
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

    EditText field(String hint, String value) {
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

    GradientDrawable round(int color, int radius) {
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

    LinearLayout.LayoutParams wide(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(FILL, WRAP);
        p.setMargins(0, dp(top), 0, 0);
        return p;
    }
}
