package app.lumbre;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup.LayoutParams;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The drawer at the edge of every screen: what there is to do, when, and who pays whom.
 * It shows everything there is for us: in all tribes, in one of them, or with somebody. A tribe also has what we share there with each person.
 * Whose something is stands next to it, with one colour for each place.
 */
final class PlanPages {
    private static final int TASKS = 0, SHOP = 1, DAYS = 2, MONEY = 3, WHITE = FireView.CREAM, SOFT = 0xFFDCCFBE, GOLD = 0xFFFFD08A;
    private static final int[] COLOURS = {0xFFFFC857, 0xFF8EC9FF, 0xFF7BD389, 0xFFFF9BB3, 0xFFC9A6FF, 0xFFFFA36C, 0xFF6FE0D6, 0xFFE8E48F};

    private final MainActivity a;
    private FrameLayout screen;       // where the handle is
    private TextView handle;
    private LinearLayout panel, first, tribes, people, body, chips;
    private View second;              // the line with the people of a tribe
    private Button whose;             // who will see what one writes
    private Map<String, Integer> usual; // products that everybody buys, and where they are
    private TextView[] tabs;
    private EditText more;
    private Camp from, camp;          // the tribe of the screen behind, and the one that we see. Null: all of them
    private Place just, only;         // the conversation of the screen behind, and the one that we see. Null: all of them
    private Place to;                 // chosen for what one writes
    private List<Place> known = new ArrayList<>(); // every place there is, so that each keeps its colour
    private List<Camp> live = new ArrayList<>();   // the tribes that we see
    private boolean jump;             // to those that are over
    private int tab, past;            // how many of those that are over we see
    private YearMonth month = YearMonth.now();
    private int day;                  // chosen in the calendar, or 0
    private String drawn = "";

    PlanPages(MainActivity a) {
        this.a = a;
    }

    /** A conversation in a tribe: all of them, or some. */
    private static final class Place {
        final Camp camp;
        final long circle;
        final Set<Integer> people; // without us. Nobody: all

        Place(Camp camp, long circle, Set<Integer> people) {
            this.camp = camp;
            this.circle = circle;
            this.people = people;
        }

        Place(Camp camp, Task t) {
            this(camp, t.circle(), new TreeSet<>());
            if (!t.family) for (int p : t.list) if (p != camp.hearth.me) people.add(p);
        }

        boolean is(Place o) {
            return camp == o.camp && circle == o.circle;
        }

        Tasks tasks() {
            return camp.hearth.tasks;
        }

        List<Task> all() {
            return tasks().of(circle);
        }

        String name(int person, MainActivity a) {
            return person == camp.hearth.me ? a.getString(R.string.me) : camp.called(person);
        }

        String names(Iterable<Integer> all, MainActivity a) {
            List<String> s = new ArrayList<>();
            for (int p : all) s.add(name(p, a));
            return String.join(", ", s);
        }

        /** Which tribe, if there are several, and who sees it. */
        String label(MainActivity a) {
            return camp.title(people.isEmpty() ? a.getString(R.string.everybody) : "\ud83d\udd12 " + a.getString(R.string.only_you_and, names(people, a)));
        }
    }

    private static List<Camp> camps() {
        List<Camp> all = new ArrayList<>();
        if (Radio.on != null) for (Camp c : Radio.on.camps) if (c.hearth.me != 0) all.add(c);
        return all;
    }

    /** Every place where something can stand: tribe by tribe, first what everybody there sees, then the people, then the groups that have something. */
    private static List<Place> places(boolean used) {
        List<Place> all = new ArrayList<>();
        for (Camp c : camps()) {
            all.add(new Place(c, 0, new TreeSet<>()));
            List<Place> here = new ArrayList<>();
            if (!used) for (Tribe.Person p : c.hearth.others()) {
                Set<Integer> one = new TreeSet<>(java.util.Collections.singleton(p.id));
                here.add(new Place(c, c.hearth.circle(one), one));
            }
            for (Task t : c.hearth.tasks.everything()) {
                Place there = new Place(c, t);
                if (there.circle != 0 && here.stream().noneMatch(there::is)) here.add(there);
            }
            all.addAll(here);
        }
        return all;
    }

    /** Another screen takes our place. */
    void leave() {
        screen = null;
        handle = null;
        forget();
    }

    private void forget() {
        panel = null;
        first = null;
        tribes = null;
        people = null;
        second = null;
        whose = null;
        body = null;
        chips = null;
        more = null;
        drawn = "";
    }

    boolean isOpen() {
        return panel != null;
    }

    private Hearth hearth() {
        if (Radio.on == null) return null;
        Hearth h = only != null ? only.camp.hearth : camp != null ? camp.hearth : Radio.on.hearth;
        return h.me == 0 ? null : h;
    }

    /** To another tribe or conversation. Null: all of them. */
    private void go(Camp tribe, Place one) {
        camp = tribe;
        only = one;
        to = null;
        past = 0;
        drawn = "";
        refresh();
    }

    // ---------------------------------------------------------------- the handle, and pulling it

    /** Half hidden at the edge. One can pull it to the middle, or just tap it. */
    void handle(FrameLayout root) {
        handle(root, null, null);
    }

    void handle(FrameLayout root, long circle, Set<Integer> people) {
        Camp here = Radio.on == null ? null : Radio.on.here;
        handle(root, here, circle == 0 || here == null ? null : new Place(here, circle, new TreeSet<>(people)));
    }

    private void handle(FrameLayout root, Camp here, Place of) {
        screen = root;
        from = camp = here;
        just = only = of;
        handle = a.words(R.string.plans, 15, true);
        handle.setText("\u2611");
        handle.setGravity(Gravity.CENTER_VERTICAL);
        handle.setPadding(a.dp(9), 0, 0, 0);
        handle.setTextSize(17);
        handle.setBackground(a.round(0xE6345C74, 18));
        handle.setClickable(true);
        handle.setFocusable(true);
        handle.setOnClickListener(v -> open());
        FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(a.dp(62), a.dp(64), Gravity.TOP | Gravity.RIGHT);
        place.setMargins(0, 0, -a.dp(18), 0); // the rest is out of the screen
        root.addView(handle, place);
        handle.setTranslationY(a.dp(116));
        handle.setOnApplyWindowInsetsListener((v, i) -> {
            v.setTranslationY(a.dp(TribePages.many() ? 176 : 116) + i.getSystemWindowInsetTop());
            return i;
        });
        float[] from = new float[2];
        handle.setOnTouchListener((v, e) -> {
            int does = e.getActionMasked();
            if (does == MotionEvent.ACTION_DOWN) {
                from[0] = e.getRawX();
                return true;
            }
            float pulled = from[0] - e.getRawX(), wide = root.getWidth();
            if (does == MotionEvent.ACTION_MOVE && (panel != null || pulled > ViewConfiguration.get(a).getScaledTouchSlop())) {
                if (panel == null) build();
                if (panel != null) panel.setTranslationX(Math.max(0, wide - Math.max(0, pulled) * 1.6f));
            } else if (does == MotionEvent.ACTION_UP && panel == null) v.performClick();
            else if ((does == MotionEvent.ACTION_UP || does == MotionEvent.ACTION_CANCEL) && panel != null) {
                if (does == MotionEvent.ACTION_UP && pulled > wide * .2f) panel.animate().translationX(0).setDuration(150);
                else close();
            }
            return true;
        });
        refresh();
    }

    /** Straight to the list. */
    void shopping() {
        tab = SHOP;
        open();
    }

    void open() {
        if (panel != null) return;
        build();
        if (panel == null) return;
        panel.setTranslationX(screen.getWidth());
        panel.animate().translationX(0).setDuration(180);
    }

    void close() {
        if (panel == null) return;
        View gone = panel;
        forget();
        camp = from;
        only = just;
        to = null;
        a.getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(gone.getWindowToken(), 0);
        FrameLayout from = screen;
        behind(true);
        gone.animate().translationX(gone.getWidth()).setDuration(150).withEndAction(() -> from.removeView(gone));
        refresh();
    }

    private void build() {
        if (hearth() == null || screen == null) return;
        day = 0;
        past = 0;
        camp = from;
        only = just;
        to = null;
        panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(MainActivity.DEEP);
        panel.setClickable(true); // nothing goes through to what is behind
        panel.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8));
        panel.setOnApplyWindowInsetsListener((v, i) -> {
            v.setPadding(a.dp(12), a.dp(8) + i.getSystemWindowInsetTop(), a.dp(12), a.dp(8) + i.getSystemWindowInsetBottom());
            return i;
        });
        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(a.backArrow());
        first = new LinearLayout(a);
        top.addView(first);
        tribes = new LinearLayout(a);
        LinearLayout.LayoutParams rest = new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1);
        top.addView(along(tribes), rest);
        panel.addView(top);
        people = new LinearLayout(a);
        second = along(people);
        panel.addView(second);
        LinearLayout row = new LinearLayout(a);
        int[] names = {R.string.tasks, R.string.shopping, R.string.calendar, R.string.costs};
        tabs = new TextView[names.length];
        for (int k = 0; k < names.length; k++) {
            int which = k;
            Button b = a.button(names[k], false, v -> {
                tab = which;
                past = 0;
                drawn = "";
                refresh();
            });
            b.setSingleLine();
            b.setAutoSizeTextTypeUniformWithConfiguration(9, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            b.setMinHeight(a.dp(48));
            b.setPadding(a.dp(5), 0, a.dp(5), 0);
            tabs[k] = b;
            LinearLayout.LayoutParams one = new LinearLayout.LayoutParams(0, a.dp(48), 1);
            one.setMargins(a.dp(2), a.dp(6), a.dp(2), a.dp(6));
            row.addView(b, one);
        }
        panel.addView(row);
        body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(body);
        panel.addView(scroll, new LinearLayout.LayoutParams(MainActivity.FILL, 0, 1));
        chips = new LinearLayout(a);
        panel.addView(along(chips));
        whose = a.button(R.string.whom_for, false, v -> ask(x -> { }));
        whose.setTextSize(15);
        whose.setSingleLine();
        whose.setEllipsize(android.text.TextUtils.TruncateAt.END);
        whose.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        whose.setMinHeight(a.dp(48));
        panel.addView(whose, a.wide(4));
        LinearLayout foot = new LinearLayout(a);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        more = a.field(a.getString(R.string.new_task), "");
        more.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        more.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        more.setOnEditorActionListener((v, action, e) -> {
            add();
            return true;
        });
        more.addTextChangedListener(MainActivity.watch(x -> chips()));
        foot.addView(more, new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
        Button plus = a.button(R.string.add, true, v -> add());
        plus.setText("+");
        plus.setTextSize(24);
        plus.setContentDescription(a.getString(R.string.add));
        LinearLayout.LayoutParams corner = new LinearLayout.LayoutParams(a.dp(60), a.dp(56));
        corner.setMargins(a.dp(8), 0, 0, 0);
        foot.addView(plus, corner);
        panel.addView(foot, a.wide(6));
        behind(false);
        screen.addView(panel, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        panel.requestApplyInsets();
        drawn = "";
        refresh();
    }

    private View along(View line) {
        android.widget.HorizontalScrollView s = new android.widget.HorizontalScrollView(a);
        s.setHorizontalScrollBarEnabled(false);
        s.addView(line);
        return s;
    }

    /** What we see, always in sight: everything, one tribe, or what we share with somebody in it. */
    private void head() {
        boolean many = TribePages.many();
        first.removeAllViews();
        first.setPadding(a.dp(8), 0, 0, 0);
        tribes.removeAllViews();
        people.removeAllViews();
        mark(chip(first, a.getString(R.string.everything), a.getString(R.string.everything), () -> go(null, null)), WHITE, only == null && (camp == null || !many));
        if (many) for (Camp c : camps()) mark(chip(tribes, c.name(), c.name(), () -> go(c, null)), colour(new Place(c, 0, new TreeSet<>())), camp == c);
        Camp one = many ? camp : Radio.on.here;
        second.setVisibility(many && one != null ? View.VISIBLE : View.GONE);
        if (one != null) for (Place p : known) if (p.camp == one) {
            String name = p.people.isEmpty() ? a.getString(R.string.for_all) : p.names(p.people, a);
            boolean on = only != null && only.is(p);
            mark(chip(many ? people : tribes, p.people.isEmpty() ? name : "\ud83d\udd12 " + name, name, () -> go(one, on ? null : p)), colour(p), on);
        }
    }

    private void mark(Button b, int colour, boolean on) {
        b.setBackground(a.round(on ? colour : 0x26FFF1D6, 24));
        b.setTextColor(on ? MainActivity.INK : colour);
        b.setSelected(on);
    }

    private int colour(Place p) {
        for (int i = 0; i < known.size(); i++) if (known.get(i).is(p)) return COLOURS[i % COLOURS.length];
        return SOFT;
    }

    /** Everything that stands in one place, in a frame with its colour and its name. */
    private LinearLayout frame(Place p) {
        LinearLayout out = new LinearLayout(a), in = new LinearLayout(a);
        out.setBackgroundColor(0x14FFFFFF);
        View side = new View(a);
        side.setBackgroundColor(colour(p));
        out.addView(side, new LinearLayout.LayoutParams(a.dp(5), LayoutParams.MATCH_PARENT));
        in.setOrientation(LinearLayout.VERTICAL);
        in.setPadding(a.dp(10), a.dp(8), a.dp(6), a.dp(8));
        TextView name = text(p.label(a), 16, colour(p));
        name.setTypeface(Typeface.DEFAULT_BOLD);
        in.addView(name);
        out.addView(in, new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
        body.addView(out, a.wide(10));
        return in;
    }

    /** Whoever hears the screen instead of seeing it should not wander into what the drawer covers. */
    private void behind(boolean there) {
        for (int i = 0; i < screen.getChildCount(); i++) {
            View v = screen.getChildAt(i);
            if (v == panel || v.getImportantForAccessibility() == View.IMPORTANT_FOR_ACCESSIBILITY_NO) continue;
            v.setImportantForAccessibility(there ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    // ---------------------------------------------------------------- what is in it

    void refresh() {
        Hearth h = hearth();
        if (handle == null) return;
        handle.setVisibility(h == null || panel != null ? View.GONE : View.VISIBLE);
        if (h == null) return;
        StringBuilder now = new StringBuilder().append(tab).append(month).append(day).append(' ').append(past).append(LocalDate.now()).append(panel != null);
        for (Camp c : camps()) {
            now.append(' ').append(c.id).append(c.name()).append(c.hearth.tasks.changes);
            for (Tribe.Person p : c.hearth.tribe.people()) now.append(p.name).append(p.gone);
        }
        if (drawn.contentEquals(now)) return; // reading it all takes time, and this is asked often
        drawn = now.toString();
        int mine = 0;
        for (List<Task> all : seen()) mine += h.tasks.mine(all);
        handle.setText(mine > 0 ? "\u2611" + mine : "\u2611");
        handle.setContentDescription(a.getString(R.string.plans) + (mine > 0 ? ". " + a.getString(R.string.for_you, mine) : ""));
        if (panel == null) return;
        known = places(false);
        head();
        aim();
        for (int k = 0; k < tabs.length; k++) {
            tabs[k].setBackground(a.round(k == tab ? MainActivity.FLAME : 0x26FFF1D6, 24));
            tabs[k].setTextColor(k == tab ? MainActivity.INK : WHITE);
            tabs[k].setSelected(k == tab);
        }
        more.setHint(tab == MONEY ? R.string.new_cost : tab == SHOP ? R.string.new_product : tab == DAYS ? R.string.new_event : R.string.new_task);
        body.removeAllViews();
        if (tab == TASKS) tasks(rows());
        else if (tab == SHOP) shop();
        else if (tab == DAYS) days(rows());
        else money();
        chips();
    }

    /** What we see, tribe by tribe. */
    private List<List<Task>> seen() {
        live = only != null ? java.util.Collections.singletonList(only.camp) : camp != null ? java.util.Collections.singletonList(camp) : camps();
        List<List<Task>> all = new ArrayList<>();
        for (Camp c : live) all.add(only != null ? only.all() : c.hearth.tasks.everything());
        return all;
    }

    private List<Agenda.Row> rows() {
        return Agenda.of(seen());
    }

    /** The places that we see. */
    private List<Place> open(List<Place> all) {
        List<Place> out = new ArrayList<>();
        for (Place p : all) if (only != null ? only.is(p) : camp == null || camp == p.camp) out.add(p);
        return out;
    }

    /** Where each of them stands. */
    private List<Place> of(Agenda.Row r) {
        List<Place> all = new ArrayList<>();
        for (int i = 0; i < r.all.size(); i++) all.add(new Place(live.get(r.tribes.get(i)), r.all.get(i)));
        return all;
    }

    /** Whom it will be for. Null: we do not know yet, because there are several tribes. */
    private Place target() {
        if (only != null) return only;
        if (to != null) return to;
        Camp c = camp != null ? camp : TribePages.many() ? null : Radio.on.here;
        return c == null ? null : new Place(c, 0, new TreeSet<>());
    }

    /** Says so, before one writes. */
    private void aim() {
        Place p = target();
        whose.setText((p == null ? a.getString(R.string.whom_for) : a.getString(R.string.who_will, p.label(a))) + (only == null ? "  \u25be" : ""));
        whose.setTextColor(p == null ? WHITE : colour(p));
        whose.setClickable(only == null);
    }

    private void ask(java.util.function.Consumer<Place> then) {
        if (only == null) pick(R.string.whom_for, open(places(false)), p -> {
            to = p;
            aim();
            chips();
            then.accept(p);
        });
    }

    private void where(java.util.function.Consumer<Place> then) {
        Place p = target();
        if (p != null) then.accept(p);
        else ask(then);
    }

    private void pick(int title, List<Place> all, java.util.function.Consumer<Place> then) {
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) names[i] = all.get(i).label(a);
        new AlertDialog.Builder(a).setTitle(title).setItems(names, (d, i) -> then.accept(all.get(i))).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void add() {
        Hearth h = hearth();
        String text = more == null ? "" : more.getText().toString().trim();
        if (h == null) return;
        if (text.isEmpty() && tab != MONEY) {
            more.requestFocus();
            return;
        }
        if (tab == SHOP || tab == MONEY) {
            boolean money = tab == MONEY;
            where(p -> {
                if (more != null) more.setText("");
                Task t = money ? p.tasks().add(p.people) : null;
                if (t != null) edit(p, t, text, true, false);
                if (!money) p.tasks().need(p.people, text);
                chips();
            });
            return;
        }
        boolean event = tab == DAYS;
        where(to -> {
            Task t = to.tasks().add(to.people);
            if (t == null) return;
            if (more != null) more.setText("");
            if (event) edit(to, t, text, false, true); // it still needs its day and hour
            else to.tasks().write(t, Task.TEXT, Tasks.text(text));
        });
    }

    /** Each place with its own. What stands in several is in the first of them, and says so. */
    private void tasks(List<Agenda.Row> all) {
        List<Agenda.Row> done = new ArrayList<>();
        int n = 0;
        for (Agenda.Row r : all) if (!r.first().event() && r.done()) done.add(r);
        for (Place p : open(places(true))) {
            LinearLayout in = null;
            for (Agenda.Row r : all) if (!r.first().event() && !r.done() && of(r).get(0).is(p)) {
                if (in == null) in = frame(p);
                in.addView(row(r, 1));
                n++;
            }
        }
        if (n + done.size() == 0) body.addView(a.words(R.string.no_tasks, 17, false), a.wide(32));
        over(R.string.done_tasks, done);
    }

    /** What is over stays. But first only how many there are, and then not all at once. */
    private void over(int title, List<Agenda.Row> all) {
        if (all.isEmpty()) return;
        Button b = a.button(title, false, v -> {
            past = past == 0 ? 30 : 0;
            jump = past > 0;
            refresh();
        });
        b.setText(a.getString(title) + "  \u00b7  " + all.size() + (past == 0 ? "  \u25be" : "  \u25b4"));
        b.setContentDescription(a.getString(title));
        body.addView(b, a.wide(16));
        if (jump) body.post(() -> {
            if (b.getParent() != null) ((ScrollView) b.getParent().getParent()).smoothScrollTo(0, b.getTop());
        }); // they open below what one sees
        jump = false;
        for (int i = all.size() - 1; i >= Math.max(0, all.size() - past); i--) body.addView(row(all.get(i), 0), a.wide(6)); // the latest first
        if (past > 0 && past < all.size()) body.addView(a.button(R.string.show_more, false, v -> {
            past += 30;
            refresh();
        }), a.wide(8));
    }

    private View box(String says, boolean on, java.util.function.Consumer<Boolean> then) {
        CheckBox box = new CheckBox(a);
        box.setChecked(on);
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(GOLD));
        box.setContentDescription(says);
        box.setMinimumWidth(a.dp(48));
        box.setMinimumHeight(a.dp(48));
        box.setOnClickListener(v -> then.accept(box.isChecked()));
        return box;
    }

    /** A box to tick, what it is, and under it when, how much, and whose it is: all the places from this one on. */
    private View row(Agenda.Row r, int first) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Task t = r.first();
        List<Place> at = of(r);
        if (first == 0) {
            row.setBackgroundColor(0x14FFFFFF);
            View side = new View(a);
            side.setBackgroundColor(colour(at.get(0)));
            row.addView(side, new LinearLayout.LayoutParams(a.dp(5), LayoutParams.MATCH_PARENT));
        }
        if (t.event()) {
            LocalDate d = at(t.day());
            TextView sign = text(d.getDayOfMonth() + "\n" + d.getMonth().getDisplayName(TextStyle.SHORT, Locale.getDefault()), 14, GOLD);
            sign.setGravity(Gravity.CENTER);
            sign.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(sign, new LinearLayout.LayoutParams(a.dp(48), a.dp(48)));
        } else row.addView(box(t.text(), r.done(), yes -> {
            for (int i = 0; i < at.size(); i++) at.get(i).tasks().write(r.all.get(i), Task.DONE, Task.flag(yes));
        }));
        LinearLayout says = (LinearLayout) line(t.text(), about(at.get(0), t), !t.event() && r.done(), v -> {
            if (at.size() == 1) edit(at.get(0), t, t.text(), false, t.event());
            else pick(R.string.change_where, at, p -> { // it is one thing for us, but each place has its own
                Task one = r.all.get(at.indexOf(p));
                edit(p, one, one.text(), false, one.event());
            });
        });
        for (Place p : at.subList(first, at.size())) says.addView(text(p.label(a), 14, colour(p)));
        row.addView(says, new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
        return row;
    }

    // ---------------------------------------------------------------- the shop

    private static int today() {
        return (int) LocalDate.now().toEpochDay();
    }

    private Map<String, Integer> usual() {
        if (usual == null) usual = Shop.usual(a.getResources().getStringArray(R.array.products));
        return usual;
    }

    /** What we need, as one walks through the shop. Below, what is in the basket already. */
    private void shop() {
        int n = 0;
        for (Place p : open(places(true))) {
            List<Shop.Product> all = Shop.products(p.all(), usual());
            all.removeIf(x -> !x.needed && x.last() != today());
            if (all.isEmpty()) continue;
            shop(p, all, frame(p));
            n++;
        }
        if (n == 0) body.addView(a.words(R.string.no_shopping, 17, false), a.wide(24));
    }

    private void shop(Place at, List<Shop.Product> products, LinearLayout in) {
        String[] sections = a.getResources().getStringArray(R.array.sections);
        List<Shop.Product> had = new ArrayList<>();
        int section = 0;
        for (Shop.Product p : products) {
            if (!p.needed) {
                had.add(p);
                continue;
            }
            if (p.section != section) in.addView(text(sections[p.section - 1], 14, GOLD), a.wide(10));
            section = p.section;
            in.addView(product(at, p));
        }
        if (section == 0) in.addView(a.words(R.string.all_bought, 17, false), a.wide(12));
        if (had.isEmpty()) return;
        in.addView(text(a.getString(R.string.in_basket), 14, GOLD), a.wide(16));
        for (Shop.Product p : had) in.addView(product(at, p));
        in.addView(a.button(R.string.shop_cost, false, v -> {
            Task t = at.tasks().add(at.people);
            if (t != null) edit(at, t, a.getString(R.string.shopping), true, false);
        }), a.wide(12));
    }

    private View product(Place at, Shop.Product p) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(box(p.name, !p.needed, yes -> {
            at.tasks().bought(p, yes, today());
            chips();
        }));
        row.addView(line(p.name + (p.needed && !p.amount.isEmpty() ? "  \u00b7  " + p.amount : ""), "", !p.needed, v -> change(at, p)), new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
        return row;
    }

    /** Over the line where one writes: what we probably mean, or probably need. */
    private void chips() {
        if (chips == null || more == null) return;
        chips.removeAllViews();
        Place at = tab == SHOP ? target() : null;
        if (at == null) return;
        String typed = more.getText().toString();
        List<Shop.Product> all = Shop.products(at.all(), usual());
        if (typed.trim().isEmpty()) {
            for (Shop.Product p : Shop.guess(all, today(), 12)) chip(chips, (p.due(today()) ? "\u23f0 " : "") + p.name, p.due(today()) ? a.getString(R.string.due, p.name, p.every()) : p.name, () -> at.tasks().need(at.people, p.name));
            return;
        }
        for (String name : Shop.complete(all, usual(), typed, 8)) chip(chips, name, name, () -> {
            int comma = typed.lastIndexOf(','); // what stands before is already said
            String[] last = Shop.read(comma < 0 ? typed : typed.substring(comma + 1)).get(0);
            more.setText("");
            if (comma > 0) at.tasks().need(at.people, typed.substring(0, comma));
            at.tasks().need(at.people, (last[1].isEmpty() ? "" : last[1] + " ") + name);
        });
    }

    private Button chip(LinearLayout to, String name, String says, Runnable tap) {
        Button b = a.button(R.string.add, false, v -> {
            tap.run();
            chips();
        });
        b.setText(name);
        b.setContentDescription(says);
        b.setTextSize(15);
        b.setMinHeight(a.dp(48));
        b.setPadding(a.dp(14), 0, a.dp(14), 0);
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(MainActivity.WRAP, a.dp(48));
        at.setMargins(0, a.dp(4), a.dp(6), 0);
        to.addView(b, at);
        return b;
    }

    /** Its name, how much, and where it is in the shop. It learns the place for the next time. */
    private void change(Place at, Shop.Product p) {
        String[] sections = a.getResources().getStringArray(R.array.sections);
        int[] section = {p.section};
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(8));
        box.setBackgroundColor(MainActivity.DEEP);
        EditText name = a.field(a.getString(R.string.product), p.name), much = a.field(a.getString(R.string.how_much), p.amount);
        name.setSingleLine();
        much.setSingleLine();
        box.addView(name);
        box.addView(much, a.wide(10));
        Button where = a.button(R.string.section, false, null);
        where.setText(a.getString(R.string.section) + ": " + sections[section[0] - 1]);
        where.setOnClickListener(v -> new AlertDialog.Builder(a).setTitle(R.string.section).setItems(sections, (d, i) -> {
            section[0] = i + 1;
            where.setText(a.getString(R.string.section) + ": " + sections[i]);
        }).show());
        box.addView(where, a.wide(10));
        if (p.every() > 0) box.addView(text(a.getString(R.string.bought_every, p.every()), 14, SOFT), a.wide(10));
        new AlertDialog.Builder(a).setView(box).setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.forget_product, (d, w) -> {
                    for (Task t : p.all) at.tasks().write(t, Task.DROP, Task.flag(true));
                }).setPositiveButton(android.R.string.ok, (d, w) -> {
                    Hearth h = at.camp.hearth;
                    for (Task t : p.all) {
                        if (!name.getText().toString().equals(p.name) && !Shop.key(name.getText().toString()).isEmpty()) change(h, t, Task.TEXT, Tasks.text(name.getText().toString()));
                        if (!much.getText().toString().equals(p.amount)) change(h, t, Task.AMOUNT, Tasks.amount(much.getText().toString()));
                        if (section[0] != p.section) change(h, t, Task.SHOP, new byte[]{(byte) section[0]});
                    }
                }).show();
    }

    private View line(String text, String under, boolean over, View.OnClickListener tap) {
        LinearLayout two = new LinearLayout(a);
        two.setOrientation(LinearLayout.VERTICAL);
        two.setPadding(a.dp(6), a.dp(8), a.dp(6), a.dp(8));
        two.setMinimumHeight(a.dp(48));
        two.setGravity(Gravity.CENTER_VERTICAL);
        TextView big = text(text, 18, over ? SOFT : WHITE);
        if (over) big.setPaintFlags(big.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        two.addView(big);
        if (!under.isEmpty()) two.addView(text(under, 14, SOFT));
        if (tap != null) two.setOnClickListener(tap);
        return two;
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private String about(Place at, Task t) {
        List<String> s = new ArrayList<>();
        if (t.who() != 0) s.add(at.name(t.who(), a));
        if (t.day() != 0) s.add(date(t.day()) + (t.hour() < 0 ? "" : "  " + hour(t.hour())));
        if (t.cost() != null) s.add(Costs.show(t.cost().cents));
        if (t.lent() != 0) s.add(a.getString(R.string.recovered, at.name(t.lent(), a)));
        return String.join("  \u00b7  ", s);
    }

    /** As this phone writes the hours. */
    private String hour(int minutes) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(2027, 0, 15, minutes / 60, minutes % 60);
        return android.text.format.DateFormat.getTimeFormat(a).format(c.getTime());
    }

    private static LocalDate at(int day) {
        return LocalDate.of(day / 10_000, day / 100 % 100, day % 100);
    }

    private static int number(LocalDate d) {
        return d.getYear() * 10_000 + d.getMonthValue() * 100 + d.getDayOfMonth();
    }

    private String date(int day) {
        LocalDate d = at(day), today = LocalDate.now();
        if (d.equals(today)) return a.getString(R.string.today);
        if (d.equals(today.plusDays(1))) return a.getString(R.string.tomorrow);
        return d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
    }

    // ---------------------------------------------------------------- the calendar

    private void days(List<Agenda.Row> all) {
        Locale here = Locale.getDefault();
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        for (int step : new int[]{-1, 0, 1}) {
            String name = month.getMonth().getDisplayName(TextStyle.FULL_STANDALONE, here) + " " + month.getYear();
            TextView t = text(step < 0 ? "\u2039" : step > 0 ? "\u203a" : name, step == 0 ? 18 : 30, WHITE);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(a.dp(48));
            if (step != 0) {
                t.setContentDescription(a.getString(step < 0 ? R.string.month_before : R.string.month_after));
                t.setOnClickListener(v -> {
                    month = month.plusMonths(step);
                    day = 0;
                    past = 0;
                    refresh();
                });
            }
            head.addView(t, new LinearLayout.LayoutParams(step == 0 ? 0 : a.dp(56), MainActivity.WRAP, step == 0 ? 1 : 0));
        }
        body.addView(head);
        int today = number(LocalDate.now());
        Map<Integer, Set<Integer>> busy = new java.util.HashMap<>(); // a dot for each place that has something on that day
        for (Agenda.Row r : all) if (r.first().day() != 0) for (Place p : of(r)) busy.computeIfAbsent(r.first().day(), x -> new java.util.LinkedHashSet<>()).add(colour(p));
        java.time.DayOfWeek first = java.time.temporal.WeekFields.of(here).getFirstDayOfWeek();
        LinearLayout week = week();
        for (int k = 0; k < 7; k++) week.addView(cell(first.plus(k).getDisplayName(TextStyle.NARROW, here), SOFT));
        LocalDate d = month.atDay(1);
        d = d.minusDays((d.getDayOfWeek().getValue() - first.getValue() + 7) % 7);
        do {
            week = week();
            for (int k = 0; k < 7; k++, d = d.plusDays(1)) {
                int n = number(d);
                boolean in = d.getMonthValue() == month.getMonthValue();
                TextView t = cell(in ? "" + d.getDayOfMonth() : "", n == day ? MainActivity.INK : WHITE);
                if (in && busy.containsKey(n)) dots(t, busy.get(n), n == day);
                if (n == day) t.setBackground(a.round(MainActivity.FLAME, 22));
                if (in) {
                    if (d.equals(LocalDate.now())) t.setPaintFlags(t.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
                    t.setContentDescription(d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)));
                    t.setOnClickListener(v -> {
                        day = day == n ? 0 : n;
                        refresh();
                    });
                }
                week.addView(t);
            }
        } while (d.getMonthValue() == month.getMonthValue());
        boolean now = month.equals(YearMonth.now()); // in another month one wants to see that one, whole
        String title = day != 0 ? date(day) : now ? a.getString(R.string.coming) : month.getMonth().getDisplayName(TextStyle.FULL_STANDALONE, here) + " " + month.getYear();
        body.addView(text(title, 16, GOLD), a.wide(12));
        List<Agenda.Row> before = new ArrayList<>();
        int shown = 0;
        for (Agenda.Row r : all) {
            int on = r.first().day();
            if (on == 0) continue;
            if (day != 0 ? on == day : now ? !over(r, today) : on / 100 == month.getYear() * 100 + month.getMonthValue()) {
                body.addView(row(r, 0), a.wide(6));
                shown++;
            } else if (day == 0 && now) before.add(r);
        }
        if (shown == 0) body.addView(a.words(day != 0 ? R.string.free_day : now ? R.string.no_days : R.string.free_month, 16, false), a.wide(12));
        over(R.string.earlier_plans, before);
    }

    /** An event is over with its day. A task, once it is also done. */
    private static boolean over(Agenda.Row r, int today) {
        return r.first().day() < today && (r.first().event() || r.done());
    }

    private void dots(TextView day, Set<Integer> colours, boolean chosen) {
        android.text.SpannableStringBuilder s = new android.text.SpannableStringBuilder(day.getText()).append("\n");
        int n = 0;
        for (int c : colours) if (n++ < 4) {
            s.append("\u25cf");
            s.setSpan(new android.text.style.ForegroundColorSpan(chosen ? MainActivity.INK : c), s.length() - 1, s.length(), 0);
            s.setSpan(new android.text.style.RelativeSizeSpan(.9f), s.length() - 1, s.length(), 0);
        }
        day.setText(s);
        day.setTypeface(Typeface.DEFAULT_BOLD);
    }

    private LinearLayout week() {
        LinearLayout w = new LinearLayout(a);
        body.addView(w);
        return w;
    }

    private TextView cell(String s, int color) {
        TextView t = text(s, 16, color);
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(0, .75f); // the dots close under the number
        t.setLayoutParams(new LinearLayout.LayoutParams(0, a.dp(38), 1));
        return t;
    }

    // ---------------------------------------------------------------- money

    /** Each place settles its own: whom we owe here has nothing to do with there. */
    private void money() {
        List<Place> all = open(places(true));
        all.removeIf(p -> p.tasks().accounts(p.circle).isEmpty());
        for (Place p : all) money(p, frame(p));
        if (all.isEmpty() && target() != null) money(target(), frame(target()));
        else if (all.isEmpty()) body.addView(a.words(R.string.no_costs, 17, false), a.wide(32));
    }

    private void money(Place at, LinearLayout in) {
        Tasks tasks = at.tasks();
        List<Tasks.Account> accounts = tasks.accounts(at.circle);
        for (Tasks.Account one : accounts) {
            if (accounts.size() > 1) {
                List<Integer> who = new ArrayList<>();
                for (int p : one.list) who.add(p);
                in.addView(text(a.getString(R.string.between, at.names(who, a)), 14, SOFT), a.wide(16));
            }
            if (one.payments.isEmpty()) in.addView(text("\u2713  " + a.getString(R.string.even), 18, GOLD), a.wide(12));
            else in.addView(text(a.getString(R.string.to_settle), 16, GOLD), a.wide(12));
            for (Costs.Payment p : one.payments) {
                LinearLayout row = new LinearLayout(a);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.addView(line(at.name(p.from, a) + " \u2192 " + at.name(p.to, a), Costs.show(p.cents), false, null), new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
                Button b = a.button(R.string.is_paid, false, v -> new AlertDialog.Builder(a).setMessage(a.getString(R.string.paid_sure, at.name(p.from, a), at.name(p.to, a), Costs.show(p.cents)))
                        .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.is_paid, (d, w) -> {
                            Task t = new Task(Keys.RANDOM.nextLong(), one.family, one.list);
                            tasks.write(t, Task.PAID, Task.paid(p.from, p.to, p.cents));
                        }).show());
                b.setMinHeight(a.dp(48));
                row.addView(b, new LinearLayout.LayoutParams(MainActivity.WRAP, MainActivity.WRAP));
                in.addView(row);
            }
            in.addView(text(a.getString(R.string.spent), 16, GOLD), a.wide(16));
            for (Task t : one.costs) {
                Costs.Payment p = t.paid();
                if (p != null) in.addView(line("\u2713 " + at.name(p.from, a) + " \u2192 " + at.name(p.to, a) + "  " + Costs.show(p.cents), a.getString(R.string.is_paid), false, v -> drop(at, t, R.string.paid_undo)));
                if (t.cost() == null) continue;
                String who = t.cost().who.size() == t.list.length ? a.getString(R.string.everybody) : at.names(t.cost().who, a);
                in.addView(line(t.text() + "  " + Costs.show(t.cost().cents), a.getString(R.string.paid_for, at.name(t.cost().payer, a), who), false, v -> edit(at, t, t.text(), true, false)));
            }
        }
        if (accounts.isEmpty()) in.addView(a.words(R.string.no_costs, 17, false), a.wide(32));
        Task now = tasks.add(at.people);
        if (now == null) return;
        Map<Task, Costs.Purse> purses = Tasks.purses(at.all(), now.list);
        if (now.list.length < 3) return; // between two there is nothing to put together
        in.addView(text(a.getString(R.string.purses), 16, GOLD), a.wide(20));
        for (Map.Entry<Task, Costs.Purse> e : purses.entrySet()) {
            Costs.Purse p = e.getValue();
            in.addView(line(at.names(p.who, a), a.getString(p.one ? R.string.purse_one : R.string.purse_each, at.name(p.keeper, a)), false, v -> drop(at, e.getKey(), R.string.purse_undo)));
        }
        in.addView(a.button(R.string.purse_new, false, v -> purse(at, now, purses)), a.wide(8));
    }

    private void drop(Place at, Task t, int question) {
        new AlertDialog.Builder(a).setMessage(question).setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.throw_away, (d, w) -> {
            at.tasks().write(t, Task.DROP, Task.flag(true));
        }).show();
    }

    /** Who, who pays for them, and whether they count as one. */
    private void purse(Place at, Task t, Map<Task, Costs.Purse> taken) {
        Set<Integer> free = new TreeSet<>();
        for (int p : t.list) free.add(p);
        for (Costs.Purse p : taken.values()) free.removeAll(p.who);
        several(at, R.string.purse_who, free, new TreeSet<>(), 2, who -> one(at, R.string.purse_keeper, who, false, keeper -> {
            String[] ways = {a.getString(R.string.count_each), a.getString(R.string.count_one)};
            new AlertDialog.Builder(a).setTitle(R.string.purse_count).setItems(ways, (d, i) -> {
                at.tasks().write(t, Task.PURSE, Task.purse(keeper, i == 1, who));
            }).show();
        }));
    }

    private void one(Place at, int title, Set<Integer> from, boolean nobody, java.util.function.IntConsumer then) {
        List<Integer> all = new ArrayList<>(from);
        List<String> names = new ArrayList<>();
        for (int p : all) names.add(at.name(p, a));
        if (nobody) {
            all.add(0, 0);
            names.add(0, a.getString(R.string.nobody));
        }
        new AlertDialog.Builder(a).setTitle(title).setItems(names.toArray(new String[0]), (d, i) -> then.accept(all.get(i))).show();
    }

    private void several(Place at, int title, Set<Integer> from, Set<Integer> had, int least, java.util.function.Consumer<Set<Integer>> then) {
        List<Integer> all = new ArrayList<>(from);
        String[] names = new String[all.size()];
        boolean[] on = new boolean[names.length];
        for (int i = 0; i < names.length; i++) {
            names[i] = at.name(all.get(i), a);
            on[i] = had.contains(all.get(i));
        }
        new AlertDialog.Builder(a).setTitle(title).setMultiChoiceItems(names, on, (d, i, yes) -> on[i] = yes)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, (d, w) -> {
                    Set<Integer> who = new TreeSet<>();
                    for (int i = 0; i < on.length; i++) if (on[i]) who.add(all.get(i));
                    if (who.size() >= least) then.accept(who);
                }).show();
    }

    // ---------------------------------------------------------------- one task

    /** Everything about it in one place. Only what is changed here is written, so nobody treads on what others change meanwhile. */
    private void edit(Place at, Task t, String words, boolean money, boolean event) {
        Hearth h = at.camp.hearth;
        boolean fresh = t.fields[Task.TEXT] == null && t.cost() == null;
        Set<Integer> all = new TreeSet<>();
        for (int p : t.list) if (h.tribe.get(p) != null && !h.tribe.get(p).gone) all.add(p);
        Costs.Cost was = t.cost();
        int[] who = {t.who()}, when = {t.day() != 0 || !event ? t.day() : day != 0 ? day : number(LocalDate.now())}, hour = {t.hour()}, payer = {was == null ? h.me : was.payer};
        Set<Integer> share = new TreeSet<>(was == null ? all : was.who);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(8));
        box.setBackgroundColor(MainActivity.DEEP);
        EditText text = a.field(a.getString(money ? R.string.what_cost : event ? R.string.what_event : R.string.what_task), words);
        text.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        box.addView(text);
        Button does = a.button(R.string.who_does, false, null), on = a.button(R.string.which_day, false, null), clock = a.button(R.string.which_hour, false, null), paid = a.button(R.string.who_paid, false, null), split = a.button(R.string.who_shares, false, null);
        EditText price = a.field(a.getString(R.string.price), was == null ? "" : Costs.show(was.cents));
        price.setRawInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        price.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789.,"));
        Runnable say = () -> {
            does.setText(a.getString(R.string.who_does) + ": " + (who[0] == 0 ? a.getString(R.string.nobody) : at.name(who[0], a)));
            on.setText(a.getString(R.string.which_day) + ": " + (when[0] == 0 ? "\u2013" : date(when[0])));
            clock.setText(a.getString(R.string.which_hour) + ": " + (hour[0] < 0 ? "\u2013" : hour(hour[0])));
            clock.setVisibility(when[0] == 0 ? View.GONE : View.VISIBLE);
            paid.setText(a.getString(R.string.who_paid) + ": " + at.name(payer[0], a));
            split.setText(a.getString(R.string.who_shares) + ": " + (share.containsAll(all) ? a.getString(R.string.everybody) : at.names(share, a)));
            int seen = price.getText().length() > 0 ? View.VISIBLE : View.GONE;
            paid.setVisibility(seen);
            split.setVisibility(seen);
        };
        does.setOnClickListener(v -> one(at, R.string.who_does, all, true, p -> {
            who[0] = p;
            say.run();
        }));
        on.setOnClickListener(v -> {
            LocalDate d = when[0] == 0 ? LocalDate.now() : at(when[0]);
            DatePickerDialog pick = new DatePickerDialog(a, (x, year, m, one) -> {
                when[0] = year * 10_000 + (m + 1) * 100 + one;
                say.run();
            }, d.getYear(), d.getMonthValue() - 1, d.getDayOfMonth());
            if (!event) pick.setButton(AlertDialog.BUTTON_NEUTRAL, a.getString(R.string.no_day), (x, w) -> {
                when[0] = 0;
                say.run();
            });
            pick.show();
        });
        clock.setOnClickListener(v -> {
            android.app.TimePickerDialog pick = new android.app.TimePickerDialog(a, (x, one, minute) -> {
                hour[0] = one * 60 + minute;
                say.run();
            }, hour[0] < 0 ? 12 : hour[0] / 60, hour[0] < 0 ? 0 : hour[0] % 60, android.text.format.DateFormat.is24HourFormat(a));
            pick.setButton(AlertDialog.BUTTON_NEUTRAL, a.getString(R.string.no_hour), (x, w) -> {
                hour[0] = -1;
                say.run();
            });
            pick.show();
        });
        paid.setOnClickListener(v -> one(at, R.string.who_paid, all, false, p -> {
            payer[0] = p;
            say.run();
        }));
        split.setOnClickListener(v -> several(at, R.string.who_shares, all, share, 1, s -> {
            share.clear();
            share.addAll(s);
            say.run();
        }));
        price.addTextChangedListener(MainActivity.watch(x -> say.run()));
        View[] order = money ? new View[]{price, paid, split, does, on, clock} : event ? new View[]{on, clock, price, paid, split} : new View[]{does, on, clock, price, paid, split};
        for (View v : order) box.addView(v, a.wide(10));
        say.run();
        AlertDialog[] me = {null};
        if (!fresh && h.tasks.narrow(t)) box.addView(a.button(R.string.widen, false, v -> {
            h.tasks.widen(t);
            me[0].dismiss();
        }), a.wide(10));
        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(a).setView(scroll).setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, null);
        if (t.fields[Task.TEXT] != null || was != null) b.setNeutralButton(R.string.throw_away, (d, w) -> h.tasks.write(t, Task.DROP, Task.flag(true)));
        AlertDialog d = b.show();
        me[0] = d;
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String s = price.getText().toString().trim();
            long cents = s.isEmpty() ? 0 : Costs.read(s);
            boolean nameless = text.getText().toString().trim().isEmpty(), wrong = cents < 0 || money && was == null && cents == 0;
            if (nameless) text.setError(a.getString(R.string.need_words));
            if (wrong) price.setError(a.getString(R.string.need_price));
            if (nameless || wrong) return;
            change(h, t, Task.TEXT, Tasks.text(text.getText().toString()));
            if (event) change(h, t, Task.EVENT, Task.flag(true));
            change(h, t, Task.WHO, Task.number(who[0]));
            change(h, t, Task.DAY, Task.number(when[0]));
            change(h, t, Task.HOUR, Task.hour(when[0] == 0 ? -1 : hour[0]));
            change(h, t, Task.COST, cents == 0 ? new byte[0] : Task.cost(cents, payer[0], share));
            d.dismiss();
        });
        if (money && !words.isEmpty() && was == null) price.requestFocus();
    }

    private static void change(Hearth h, Task t, int field, byte[] value) {
        Task.Field was = t.fields[field];
        if (was == null ? value.length > 0 : !java.util.Arrays.equals(was.value, value)) h.tasks.write(t, field, value);
    }
}
