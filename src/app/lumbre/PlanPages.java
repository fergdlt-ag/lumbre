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

/** The drawer at the edge of every conversation: what there is to do, when, and who pays whom. */
final class PlanPages {
    private static final int TASKS = 0, SHOP = 1, DAYS = 2, MONEY = 3, WHITE = FireView.CREAM, SOFT = 0xFFDCCFBE, GOLD = 0xFFFFD08A;

    private final MainActivity a;
    private FrameLayout screen;       // where the handle is
    private TextView handle;
    private LinearLayout panel, body, chips;
    private Map<String, Integer> usual; // products that everybody buys, and where they are
    private TextView[] tabs;
    private EditText more;
    private long circle;
    private Set<Integer> people;      // of this conversation. Nobody: all
    private int tab;
    private YearMonth month = YearMonth.now();
    private int day;                  // chosen in the calendar, or 0
    private String drawn = "";

    PlanPages(MainActivity a) {
        this.a = a;
    }

    /** Another screen takes our place. */
    void leave() {
        screen = null;
        handle = null;
        panel = null;
        body = null;
        chips = null;
        more = null;
        drawn = "";
    }

    boolean isOpen() {
        return panel != null;
    }

    private static Hearth hearth() {
        return Radio.on == null || Radio.on.hearth.me == 0 ? null : Radio.on.hearth;
    }

    // ---------------------------------------------------------------- the handle, and pulling it

    /** Half hidden at the edge. One can pull it to the middle, or just tap it. */
    void handle(FrameLayout root, long circle, Set<Integer> people) {
        screen = root;
        this.circle = circle;
        this.people = new TreeSet<>(people);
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
        panel = null;
        body = null;
        chips = null;
        more = null;
        drawn = "";
        a.getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(gone.getWindowToken(), 0);
        FrameLayout from = screen;
        behind(true);
        gone.animate().translationX(gone.getWidth()).setDuration(150).withEndAction(() -> from.removeView(gone));
        refresh();
    }

    private void build() {
        if (hearth() == null || screen == null) return;
        day = 0;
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
        TextView title = a.words(R.string.plans, 22, true);
        title.setText(people.isEmpty() ? TribePages.many() ? Radio.on.here.name() : a.getString(R.string.everybody) : a.names(people));
        title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(title, new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
        panel.addView(top);
        LinearLayout row = new LinearLayout(a);
        int[] names = {R.string.tasks, R.string.shopping, R.string.calendar, R.string.costs};
        tabs = new TextView[names.length];
        for (int k = 0; k < names.length; k++) {
            int which = k;
            Button b = a.button(names[k], false, v -> {
                tab = which;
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
        android.widget.HorizontalScrollView along = new android.widget.HorizontalScrollView(a);
        along.setHorizontalScrollBarEnabled(false);
        along.addView(chips);
        panel.addView(along);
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
        int mine = h.tasks.mine(circle);
        handle.setText(mine > 0 ? "\u2611" + mine : "\u2611");
        handle.setContentDescription(a.getString(R.string.plans) + (mine > 0 ? ". " + a.getString(R.string.for_you, mine) : ""));
        if (panel == null) return;
        List<Task> all = h.tasks.of(circle);
        StringBuilder now = new StringBuilder().append(tab).append(month).append(day).append(LocalDate.now());
        for (Task t : all) for (Task.Field f : t.fields) now.append(f == null ? "-" : f.time + "/" + f.by + "/" + f.lent).append(' ');
        for (Tribe.Person p : h.tribe.people()) now.append(p.name);
        if (drawn.contentEquals(now)) return;
        drawn = now.toString();
        for (int k = 0; k < tabs.length; k++) {
            tabs[k].setBackground(a.round(k == tab ? MainActivity.FLAME : 0x26FFF1D6, 24));
            tabs[k].setTextColor(k == tab ? MainActivity.INK : WHITE);
            tabs[k].setSelected(k == tab);
        }
        more.setHint(tab == MONEY ? R.string.new_cost : tab == SHOP ? R.string.new_product : R.string.new_task);
        body.removeAllViews();
        if (tab == TASKS) tasks(all);
        else if (tab == SHOP) shop(all);
        else if (tab == DAYS) days(all);
        else money(h, all);
        chips();
    }

    private void add() {
        Hearth h = hearth();
        String text = more == null ? "" : more.getText().toString().trim();
        if (h == null) return;
        if (tab == MONEY) {
            Task t = h.tasks.add(people);
            if (t != null) edit(t, text, true);
            more.setText("");
            return;
        }
        if (text.isEmpty()) {
            more.requestFocus();
            return;
        }
        if (tab == SHOP) {
            more.setText("");
            h.tasks.need(people, text);
            chips();
            return;
        }
        Task t = h.tasks.add(people);
        if (t == null) return;
        more.setText("");
        h.tasks.write(t, Task.TEXT, Tasks.text(text));
        if (tab == DAYS && day != 0) h.tasks.write(t, Task.DAY, Task.number(day));
    }

    private void tasks(List<Task> all) {
        int n = 0;
        for (boolean done : new boolean[]{false, true}) for (Task t : all) if (!t.text().isEmpty() && !t.shop() && t.done() == done) {
            body.addView(row(t));
            n++;
        }
        if (n == 0) body.addView(a.words(R.string.no_tasks, 17, false), a.wide(32));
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

    /** A box to tick, what it is, and under it whose it is, when, and how much. */
    private View row(Task t) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(box(t.text(), t.done(), yes -> {
            if (hearth() != null) hearth().tasks.write(t, Task.DONE, Task.flag(yes));
        }));
        row.addView(line(t.text(), about(t), t.done(), v -> edit(t, t.text(), false)), new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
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
    private void shop(List<Task> all) {
        String[] sections = a.getResources().getStringArray(R.array.sections);
        List<Shop.Product> products = Shop.products(all, usual()), had = new ArrayList<>();
        int section = 0;
        for (Shop.Product p : products) {
            if (!p.needed) {
                if (p.last() == today()) had.add(p);
                continue;
            }
            if (p.section != section) body.addView(text(sections[p.section - 1], 14, GOLD), a.wide(10));
            section = p.section;
            body.addView(product(p));
        }
        if (section == 0) body.addView(a.words(had.isEmpty() ? R.string.no_shopping : R.string.all_bought, 17, false), a.wide(24));
        if (had.isEmpty()) return;
        body.addView(text(a.getString(R.string.in_basket), 14, GOLD), a.wide(16));
        for (Shop.Product p : had) body.addView(product(p));
        body.addView(a.button(R.string.shop_cost, false, v -> {
            Task t = hearth() == null ? null : hearth().tasks.add(people);
            if (t != null) edit(t, a.getString(R.string.shopping), true);
        }), a.wide(12));
    }

    private View product(Shop.Product p) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(box(p.name, !p.needed, yes -> {
            if (hearth() != null) hearth().tasks.bought(p, yes, today());
            chips();
        }));
        row.addView(line(p.name + (p.needed && !p.amount.isEmpty() ? "  \u00b7  " + p.amount : ""), "", !p.needed, v -> change(p)), new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
        return row;
    }

    /** Over the line where one writes: what we probably mean, or probably need. */
    private void chips() {
        Hearth h = hearth();
        if (chips == null || more == null) return;
        chips.removeAllViews();
        if (tab != SHOP || h == null) return;
        String typed = more.getText().toString();
        List<Shop.Product> all = Shop.products(h.tasks.of(circle), usual());
        if (typed.trim().isEmpty()) {
            for (Shop.Product p : Shop.guess(all, today(), 12)) chip((p.due(today()) ? "\u23f0 " : "") + p.name, p.due(today()) ? a.getString(R.string.due, p.name, p.every()) : p.name, () -> h.tasks.need(people, p.name));
            return;
        }
        for (String name : Shop.complete(all, usual(), typed, 8)) chip(name, name, () -> {
            int comma = typed.lastIndexOf(','); // what stands before is already said
            String[] last = Shop.read(comma < 0 ? typed : typed.substring(comma + 1)).get(0);
            more.setText("");
            if (comma > 0) h.tasks.need(people, typed.substring(0, comma));
            h.tasks.need(people, (last[1].isEmpty() ? "" : last[1] + " ") + name);
        });
    }

    private void chip(String name, String says, Runnable tap) {
        Button b = a.button(R.string.add, false, v -> {
            tap.run();
            chips();
        });
        b.setText(name);
        b.setContentDescription(says);
        b.setTextSize(15);
        b.setMinHeight(a.dp(48));
        b.setPadding(a.dp(14), 0, a.dp(14), 0);
        LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(MainActivity.WRAP, a.dp(48));
        place.setMargins(0, a.dp(4), a.dp(6), 0);
        chips.addView(b, place);
    }

    /** Its name, how much, and where it is in the shop. It learns the place for the next time. */
    private void change(Shop.Product p) {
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
                    if (hearth() != null) for (Task t : p.all) hearth().tasks.write(t, Task.DROP, Task.flag(true));
                }).setPositiveButton(android.R.string.ok, (d, w) -> {
                    Hearth h = hearth();
                    if (h == null) return;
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

    private String about(Task t) {
        List<String> s = new ArrayList<>();
        if (t.who() != 0) s.add(name(t.who()));
        if (t.day() != 0) s.add(date(t.day()));
        if (t.cost() != null) s.add(Costs.show(t.cost().cents));
        if (t.lent() != 0) s.add(a.getString(R.string.recovered, name(t.lent())));
        return String.join("  \u00b7  ", s);
    }

    private String name(int person) {
        return hearth() != null && person == hearth().me ? a.getString(R.string.me) : Radio.on == null ? "?" : Radio.on.called(person);
    }

    private String names(Iterable<Integer> all) {
        List<String> s = new ArrayList<>();
        for (int p : all) s.add(name(p));
        return String.join(", ", s);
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

    private void days(List<Task> all) {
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
                    refresh();
                });
            }
            head.addView(t, new LinearLayout.LayoutParams(step == 0 ? 0 : a.dp(56), MainActivity.WRAP, step == 0 ? 1 : 0));
        }
        body.addView(head);
        Set<Integer> busy = new TreeSet<>();
        for (Task t : all) if (t.day() != 0 && !t.done()) busy.add(t.day());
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
                TextView t = cell(in ? "" + d.getDayOfMonth() : "", n == day ? MainActivity.INK : busy.contains(n) ? GOLD : WHITE);
                if (busy.contains(n)) t.setTypeface(Typeface.DEFAULT_BOLD);
                if (n == day) t.setBackground(a.round(MainActivity.FLAME, 22));
                else if (in && busy.contains(n)) t.setBackground(a.round(0x40FFD08A, 22));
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
        body.addView(text(day == 0 ? a.getString(R.string.coming) : date(day), 16, GOLD), a.wide(12));
        int shown = 0, today = number(LocalDate.now());
        for (Task t : all) if (t.day() != 0 && !t.shop() && !t.text().isEmpty() && (day != 0 ? t.day() == day : t.day() >= today || !t.done())) {
            body.addView(row(t));
            shown++;
        }
        if (shown == 0) body.addView(a.words(day == 0 ? R.string.no_days : R.string.free_day, 16, false), a.wide(12));
    }

    private LinearLayout week() {
        LinearLayout w = new LinearLayout(a);
        body.addView(w);
        return w;
    }

    private TextView cell(String s, int color) {
        TextView t = text(s, 16, color);
        t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, a.dp(44), 1));
        return t;
    }

    // ---------------------------------------------------------------- money

    private void money(Hearth h, List<Task> all) {
        List<Tasks.Account> accounts = h.tasks.accounts(circle);
        for (Tasks.Account one : accounts) {
            if (accounts.size() > 1) {
                List<Integer> who = new ArrayList<>();
                for (int p : one.list) who.add(p);
                body.addView(text(a.getString(R.string.between, names(who)), 14, SOFT), a.wide(16));
            }
            if (one.payments.isEmpty()) body.addView(text("\u2713  " + a.getString(R.string.even), 18, GOLD), a.wide(12));
            else body.addView(text(a.getString(R.string.to_settle), 16, GOLD), a.wide(12));
            for (Costs.Payment p : one.payments) {
                LinearLayout row = new LinearLayout(a);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.addView(line(name(p.from) + " \u2192 " + name(p.to), Costs.show(p.cents), false, null), new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
                Button b = a.button(R.string.is_paid, false, v -> new AlertDialog.Builder(a).setMessage(a.getString(R.string.paid_sure, name(p.from), name(p.to), Costs.show(p.cents)))
                        .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.is_paid, (d, w) -> {
                            Task t = new Task(Keys.RANDOM.nextLong(), one.family, one.list);
                            if (hearth() == h) h.tasks.write(t, Task.PAID, Task.paid(p.from, p.to, p.cents));
                        }).show());
                b.setMinHeight(a.dp(48));
                row.addView(b, new LinearLayout.LayoutParams(MainActivity.WRAP, MainActivity.WRAP));
                body.addView(row);
            }
            body.addView(text(a.getString(R.string.spent), 16, GOLD), a.wide(16));
            for (Task t : one.costs) {
                Costs.Payment p = t.paid();
                if (p != null) body.addView(line("\u2713 " + name(p.from) + " \u2192 " + name(p.to) + "  " + Costs.show(p.cents), a.getString(R.string.is_paid), false, v -> drop(t, R.string.paid_undo)));
                if (t.cost() == null) continue;
                String who = t.cost().who.size() == t.list.length ? a.getString(R.string.everybody) : names(t.cost().who);
                body.addView(line(t.text() + "  " + Costs.show(t.cost().cents), a.getString(R.string.paid_for, name(t.cost().payer), who), false, v -> edit(t, t.text(), true)));
            }
        }
        if (accounts.isEmpty()) body.addView(a.words(R.string.no_costs, 17, false), a.wide(32));
        Task now = h.tasks.add(people);
        if (now == null) return;
        Map<Task, Costs.Purse> purses = Tasks.purses(all, now.list);
        if (now.list.length < 3) return; // between two there is nothing to put together
        body.addView(text(a.getString(R.string.purses), 16, GOLD), a.wide(20));
        for (Map.Entry<Task, Costs.Purse> e : purses.entrySet()) {
            Costs.Purse p = e.getValue();
            body.addView(line(names(p.who), a.getString(p.one ? R.string.purse_one : R.string.purse_each, name(p.keeper)), false, v -> drop(e.getKey(), R.string.purse_undo)));
        }
        body.addView(a.button(R.string.purse_new, false, v -> purse(now, purses)), a.wide(8));
    }

    private void drop(Task t, int question) {
        new AlertDialog.Builder(a).setMessage(question).setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.throw_away, (d, w) -> {
            if (hearth() != null) hearth().tasks.write(t, Task.DROP, Task.flag(true));
        }).show();
    }

    /** Who, who pays for them, and whether they count as one. */
    private void purse(Task t, Map<Task, Costs.Purse> taken) {
        Set<Integer> free = new TreeSet<>();
        for (int p : t.list) free.add(p);
        for (Costs.Purse p : taken.values()) free.removeAll(p.who);
        several(R.string.purse_who, free, new TreeSet<>(), 2, who -> one(R.string.purse_keeper, who, false, keeper -> {
            String[] ways = {a.getString(R.string.count_each), a.getString(R.string.count_one)};
            new AlertDialog.Builder(a).setTitle(R.string.purse_count).setItems(ways, (d, i) -> {
                if (hearth() != null) hearth().tasks.write(t, Task.PURSE, Task.purse(keeper, i == 1, who));
            }).show();
        }));
    }

    private void one(int title, Set<Integer> from, boolean nobody, java.util.function.IntConsumer then) {
        List<Integer> all = new ArrayList<>(from);
        List<String> names = new ArrayList<>();
        for (int p : all) names.add(name(p));
        if (nobody) {
            all.add(0, 0);
            names.add(0, a.getString(R.string.nobody));
        }
        new AlertDialog.Builder(a).setTitle(title).setItems(names.toArray(new String[0]), (d, i) -> then.accept(all.get(i))).show();
    }

    private void several(int title, Set<Integer> from, Set<Integer> had, int least, java.util.function.Consumer<Set<Integer>> then) {
        List<Integer> all = new ArrayList<>(from);
        String[] names = new String[all.size()];
        boolean[] on = new boolean[names.length];
        for (int i = 0; i < names.length; i++) {
            names[i] = name(all.get(i));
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
    private void edit(Task t, String words, boolean money) {
        Hearth h = hearth();
        if (h == null) return;
        Set<Integer> all = new TreeSet<>();
        for (int p : t.list) if (h.tribe.get(p) != null && !h.tribe.get(p).gone) all.add(p);
        Costs.Cost was = t.cost();
        int[] who = {t.who()}, when = {t.day()}, payer = {was == null ? h.me : was.payer};
        Set<Integer> share = new TreeSet<>(was == null ? all : was.who);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(8));
        box.setBackgroundColor(MainActivity.DEEP);
        EditText text = a.field(a.getString(money ? R.string.what_cost : R.string.what_task), words);
        text.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        box.addView(text);
        Button does = a.button(R.string.who_does, false, null), on = a.button(R.string.which_day, false, null), paid = a.button(R.string.who_paid, false, null), split = a.button(R.string.who_shares, false, null);
        EditText price = a.field(a.getString(R.string.price), was == null ? "" : Costs.show(was.cents));
        price.setRawInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        price.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789.,"));
        Runnable say = () -> {
            does.setText(a.getString(R.string.who_does) + ": " + (who[0] == 0 ? a.getString(R.string.nobody) : name(who[0])));
            on.setText(a.getString(R.string.which_day) + ": " + (when[0] == 0 ? "\u2013" : date(when[0])));
            paid.setText(a.getString(R.string.who_paid) + ": " + name(payer[0]));
            split.setText(a.getString(R.string.who_shares) + ": " + (share.containsAll(all) ? a.getString(R.string.everybody) : names(share)));
            int seen = price.getText().length() > 0 ? View.VISIBLE : View.GONE;
            paid.setVisibility(seen);
            split.setVisibility(seen);
        };
        does.setOnClickListener(v -> one(R.string.who_does, all, true, p -> {
            who[0] = p;
            say.run();
        }));
        on.setOnClickListener(v -> {
            LocalDate d = when[0] == 0 ? LocalDate.now() : at(when[0]);
            DatePickerDialog pick = new DatePickerDialog(a, (x, year, m, one) -> {
                when[0] = year * 10_000 + (m + 1) * 100 + one;
                say.run();
            }, d.getYear(), d.getMonthValue() - 1, d.getDayOfMonth());
            pick.setButton(AlertDialog.BUTTON_NEUTRAL, a.getString(R.string.no_day), (x, w) -> {
                when[0] = 0;
                say.run();
            });
            pick.show();
        });
        paid.setOnClickListener(v -> one(R.string.who_paid, all, false, p -> {
            payer[0] = p;
            say.run();
        }));
        split.setOnClickListener(v -> several(R.string.who_shares, all, share, 1, s -> {
            share.clear();
            share.addAll(s);
            say.run();
        }));
        price.addTextChangedListener(MainActivity.watch(x -> say.run()));
        View[] order = money ? new View[]{price, paid, split, does, on} : new View[]{does, on, price, paid, split};
        for (View v : order) box.addView(v, a.wide(10));
        say.run();
        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(a).setView(scroll).setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, null);
        if (t.fields[Task.TEXT] != null || was != null) b.setNeutralButton(R.string.throw_away, (d, w) -> h.tasks.write(t, Task.DROP, Task.flag(true)));
        AlertDialog d = b.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String s = price.getText().toString().trim();
            long cents = s.isEmpty() ? 0 : Costs.read(s);
            boolean nameless = text.getText().toString().trim().isEmpty(), wrong = cents < 0 || money && was == null && cents == 0;
            if (nameless) text.setError(a.getString(R.string.need_words));
            if (wrong) price.setError(a.getString(R.string.need_price));
            if (nameless || wrong) return;
            change(h, t, Task.TEXT, Tasks.text(text.getText().toString()));
            change(h, t, Task.WHO, Task.number(who[0]));
            change(h, t, Task.DAY, Task.number(when[0]));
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
