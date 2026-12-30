package app.lumbre;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup.LayoutParams;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** The screens of an outing: planning it, the open map, the profile over the conversation and the red bar while somebody sees us. */
final class OutingPages {
    private final MainActivity a;

    OutingPages(MainActivity a) {
        this.a = a;
    }

    /** Another screen takes our place. */
    void leave() {
        strip = null;
        planned = null;
        locate = null;
        searchId++;
        path = null;
        pause();
        guide = null;
    }

    private AlertDialog probe;
    private Guide guide; // on the open map of our own outing

    /** Nobody looks: the satellites and the compass rest. */
    void pause() {
        if (probe != null) probe.dismiss();
        if (guide != null) guide.stop();
        stopFix();
    }

    void resume() {
        if (guide != null) guide.start();
    }

    /** Something has changed: the open outing is drawn again. */
    void refresh() {
        drawSharing();
        if (path != null) path.run();
    }

    /** The place over a conversation where the mountain goes. */
    View strip() {
        strip = new LinearLayout(a);
        strip.setOrientation(LinearLayout.VERTICAL);
        strip.setVisibility(View.GONE);
        return strip;
    }

    /** A new screen: the bar has to be laid over it again. */
    void shown() {
        sharing = null;
        drawSharing();
    }

    /** The room that the red bar needs at the top. */
    int room() {
        return sharing != null && sharing.getVisibility() == View.VISIBLE ? a.dp(BAR) : 0;
    }

    /** Where to, and until when. Whoever is in a conversation sees where we are, until we are back. */
    void outing() {
        Radio r = Radio.on;
        if (r == null || r.hearth.me == 0) return;
        Camp out = r.out(); // one at a time, in whatever tribe
        if (out != null) r.go(out);
        Item now = out == null ? null : out.hearth.outings.outing();
        if (now != null) {
            map(now);
            return;
        }
        if (!a.allowed(Manifest.permission.ACCESS_FINE_LOCATION)) {
            a.ask(7, R.string.why_outing, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
            return;
        }
        if (!a.getSystemService(android.location.LocationManager.class).isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)) {
            new AlertDialog.Builder(a).setMessage(R.string.place_off).setNegativeButton(R.string.later, null)
                    .setPositiveButton(android.R.string.ok, (d, w) -> a.startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))).show();
            return;
        }
        plan(new TreeSet<>(a.chosen), true);
    }

    /** A map without recipients, even before joining a family. No GPS or outing. */
    void personal(boolean fromChat) {
        plan(null, fromChat);
    }

    private int[] goal, end; // of the outing that we are planning
    private boolean ending;  // the next tap on the map says where we end
    private Plan plan;       // from a GPX file
    private java.util.function.Consumer<Plan> planned; // the screen that waits for it

    /** A GPX file: from Wikiloc, from a a.watch, from a friend. */
    void open(Uri file) {
        new Thread(() -> {
            Plan p = null;
            try (java.io.InputStream in = a.getContentResolver().openInputStream(file)) {
                p = Plan.read(new java.io.BufferedInputStream(in));
            } catch (java.io.IOException | RuntimeException e) {
                android.util.Log.w("lumbre", "gpx", e);
            }
            Plan read = p;
            a.runOnUiThread(() -> {
                if (read == null) a.tell(R.string.gpx_bad);
                else if (planned != null) planned.accept(read);
            });
        }, "gpx").start();
    }

    private LinearLayout strip; // over the conversation: the mountain, while somebody is on it
    private String stripped = "";

    void drawStrip(Hearth h) {
        if (strip == null) return;
        Item i = h.outings.climbing(a.circle);
        if (i == null || a.prefs.getLong("unstrip", 0) == i.id) {
            strip.setVisibility(View.GONE);
            stripped = "";
            return;
        }
        Route r = h.outings.walk(i);
        String now = i.id + " " + r.points.size() + " " + r.due;
        if (strip.getChildCount() > 0 && stripped.equals(now)) return;
        stripped = now;
        strip.removeAllViews();
        strip.setVisibility(View.VISIBLE);
        strip.setBackground(a.round(0xD917384A, 16));
        strip.setPadding(a.dp(10), a.dp(4), a.dp(4), a.dp(6));
        int at = r.plan.at(r.points.values());
        LinearLayout line = new LinearLayout(a);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView text = a.small(R.string.outing), shut = a.small(R.string.outing);
        text.setText(Radio.on.called(i.author) + "  \u00b7  " + progress(r.plan, at));
        text.setGravity(Gravity.START);
        text.setSingleLine();
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        shut.setText("\u2715");
        shut.setTextSize(18);
        shut.setGravity(Gravity.CENTER);
        shut.setContentDescription(a.getString(R.string.strip_off));
        shut.setOnClickListener(v -> {
            a.prefs.edit().putLong("unstrip", i.id).apply();
            drawStrip(h);
        });
        line.addView(text, new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
        line.addView(shut, new LinearLayout.LayoutParams(a.dp(44), a.dp(32)));
        strip.addView(line);
        ProfileView hill = new ProfileView(a);
        hill.show(r.plan, at);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(MainActivity.FILL, a.dp(58));
        size.setMargins(0, 0, a.dp(6), 0);
        strip.addView(hill, size);
        strip.setOnClickListener(v -> map(i));
    }

    private String progress(Plan p, int at) {
        java.text.NumberFormat km = java.text.NumberFormat.getInstance();
        km.setMaximumFractionDigits(1);
        km.setMinimumFractionDigits(1);
        String all = km.format(p.far[Plan.COUNT - 1] / 1000);
        return at < 0 ? a.getString(R.string.climb_all, all, p.climb(0)) : a.getString(R.string.climb_left, km.format(p.far[at] / 1000), all, p.climb(at));
    }

    private int searchId;
    private Runnable locate;
    private android.location.LocationListener fixing;
    private final android.os.Handler timer = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable timeout = this::noFix;

    private void noFix() {
        stopFix();
        a.toast(R.string.search_move);
    }

    private void stopFix() {
        timer.removeCallbacks(timeout);
        if (fixing != null) a.getSystemService(android.location.LocationManager.class).removeUpdates(fixing);
        fixing = null;
    }

    void located() {
        if (locate != null && a.allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) locate.run();
    }

    /** One fix, only on request, and only while this map is visible. */
    private void locate(java.util.function.Consumer<int[]> center) {
        stopFix();
        if (!a.allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            a.ask(12, R.string.search_why, Manifest.permission.ACCESS_COARSE_LOCATION);
            return;
        }
        int[] last = near();
        if (last != null) {
            center.accept(last);
            return;
        }
        android.location.LocationManager lm = a.getSystemService(android.location.LocationManager.class);
        fixing = new android.location.LocationListener() {
            public void onLocationChanged(android.location.Location l) {
                if (this != fixing) return;
                stopFix();
                center.accept(new int[]{(int) Math.round(l.getLatitude() * 1e6), (int) Math.round(l.getLongitude() * 1e6)});
            }
            public void onProviderDisabled(String provider) { }
            public void onProviderEnabled(String provider) { }
            public void onStatusChanged(String provider, int status, android.os.Bundle extras) { }
        };
        boolean started = false;
        for (String provider : lm.getProviders(true)) {
            if (provider.equals(android.location.LocationManager.PASSIVE_PROVIDER)) continue;
            try {
                lm.requestLocationUpdates(provider, 0, 0, fixing);
                started = true;
            } catch (SecurityException | IllegalArgumentException ignored) { }
        }
        if (started) {
            timer.postDelayed(timeout, 15000);
            a.toast(R.string.search_wait);
        } else timeout.run();
    }

    private void plan(Set<Integer> to, boolean fromChat) {
        boolean personal = to == null; // an empty set means the whole family
        a.leaveAll();
        a.viewing = true;
        a.returnChat = fromChat;
        goal = end = null;
        plan = null;
        ending = false;
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(MainActivity.DEEP);
        root.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8));
        LinearLayout top = new LinearLayout(a);
        top.addView(a.backArrow());
        EditText place = a.field(a.getString(R.string.where_to), "");
        LinearLayout.LayoutParams rest = new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1);
        rest.setMargins(a.dp(8), 0, 0, 0);
        top.addView(place, rest);
        root.addView(top);
        LinearLayout found = new LinearLayout(a);
        found.setOrientation(LinearLayout.VERTICAL);
        root.addView(found);

        MapView map = new MapView(a, false);
        map.setContentDescription(a.getString(R.string.pick_place));
        LinearLayout which = new LinearLayout(a);
        Button there = a.button(R.string.pin_goal, false, null), here = a.button(R.string.pin_end, false, null);
        Button garmin = a.button(R.string.garmin, personal, v -> a.waypoint.choose(goal, end));
        garmin.setTextSize(15);
        garmin.setMinHeight(a.dp(48));
        garmin.setVisibility(View.GONE);
        Runnable mark = () -> {
            garmin.setVisibility(goal == null && end == null ? View.GONE : View.VISIBLE);
            map.goal = goal;
            map.end = end;
            map.invalidate();
            there.setAlpha(ending ? .55f : 1);
            here.setAlpha(ending ? 1 : .55f);
        };
        there.setOnClickListener(v -> {
            ending = false;
            mark.run();
        });
        here.setOnClickListener(v -> {
            ending = true;
            mark.run();
        });
        map.tap = (lat, lon) -> {
            if (ending) end = new int[]{lat, lon};
            else goal = new int[]{lat, lon};
            mark.run();
        };
        which.addView(there, new LinearLayout.LayoutParams(0, MainActivity.FILL, 1));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0, MainActivity.FILL, 1);
        second.setMargins(a.dp(8), 0, 0, 0);
        which.addView(here, second);
        LinearLayout.LayoutParams third = new LinearLayout.LayoutParams(0, MainActivity.FILL, 1);
        third.setMargins(a.dp(8), 0, 0, 0);
        Button file = a.button(R.string.gpx, false, v -> a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), 4));
        which.addView(file, third);
        which.setBaselineAligned(false); // all three as high as the highest
        for (Button b : new Button[]{there, here, file}) b.setTextSize(15);
        root.addView(which, a.wide(8));
        TextView hint = a.words(R.string.pick_place, 14, false);
        LinearLayout tips = new LinearLayout(a);
        tips.setGravity(Gravity.CENTER_VERTICAL);
        tips.addView(hint, new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
        if (!personal) tips.addView(garmin);
        root.addView(tips, a.wide(4));
        ProfileView hill = new ProfileView(a);
        hill.setVisibility(View.GONE);
        root.addView(hill, new LinearLayout.LayoutParams(MainActivity.FILL, a.dp(64)));
        LinearLayout.LayoutParams all = new LinearLayout.LayoutParams(MainActivity.FILL, 0, 1);
        all.setMargins(0, a.dp(6), 0, 0);
        root.addView(map, all);

        boolean[] taken = {false}; // the a.words are a.chosen, not written: nothing to look for
        java.util.function.Consumer<String> named = name -> {
            taken[0] = true;
            place.setText(name);
            taken[0] = false;
        };
        planned = p -> {
            plan = p;
            goal = p.points[p.steep() ? p.top() : Plan.COUNT - 1];
            end = p.points[Plan.COUNT - 1];
            map.whole(p);
            mark.run();
            hill.setVisibility(p.steep() ? View.VISIBLE : View.GONE);
            hill.show(p, -1);
            found.removeAllViews();
            hint.setText(p.steep() ? progress(p, -1) : a.getString(R.string.gpx_flat));
            if (place.getText().toString().trim().isEmpty() && !p.name.isEmpty()) named.accept(p.name);
        };
        int[] near = personal ? null : near();
        if (near != null) map.go(near[0] / 1e6, near[1] / 1e6, 12);
        Button nearby = a.button(R.string.search_near, false, v -> { if (locate != null) locate.run(); });
        nearby.setTextSize(14);
        nearby.setMinHeight(a.dp(48));
        top.addView(nearby);
        locate = () -> locate(at -> {
            map.go(at[0] / 1e6, at[1] / 1e6, 12);
            String words = place.getText().toString();
            if (words.trim().length() >= 3) {
                place.setText(words);
                place.setSelection(words.length());
            }
        });
        Runnable[] look = {null};
        place.addTextChangedListener(a.watch(words -> {
            int request = ++searchId;
            if (look[0] != null) place.removeCallbacks(look[0]);
            found.removeAllViews();
            if (taken[0] || words.trim().length() < 3) return;
            place.postDelayed(look[0] = () -> {
                if (request != searchId) return;
                int[] center = map.searchCenter();
                new Thread(() -> {
                    java.util.List<Tiles.Place> places = null;
                    try {
                        places = Tiles.find(words.trim(), center);
                    } catch (java.io.IOException | RuntimeException e) {
                        android.util.Log.w("lumbre", "places", e); // without coverage there is still the map
                    }
                    java.util.List<Tiles.Place> came = places;
                    a.runOnUiThread(() -> {
                        if (request != searchId || !place.getText().toString().equals(words)) return;
                        found.removeAllViews();
                        if (came == null || came.isEmpty()) {
                            found.addView(a.words(came == null ? R.string.names_off : R.string.names_none, 14, false));
                            return;
                        }
                        for (Tiles.Place p : came) {
                            TextView row = a.words(R.string.where_to, 16, false);
                            row.setGravity(Gravity.LEFT);
                            row.setSingleLine();
                            row.setEllipsize(android.text.TextUtils.TruncateAt.END);
                            row.setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10));
                            String distance = p.distance < 0 ? "" : p.distance < 1000 ? Math.round(p.distance) + " m · "
                                    : String.format(java.util.Locale.getDefault(), "%.1f km · ", p.distance / 1000);
                            row.setText("📍  " + distance + p.name + (p.where.isEmpty() ? "" : "  ·  " + p.where));
                            row.setOnClickListener(v -> {
                                named.accept(p.name);
                                place.clearFocus();
                                a.getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(place.getWindowToken(), 0);
                                goal = new int[]{p.lat, p.lon};
                                map.go(p.lat / 1e6, p.lon / 1e6, 14);
                                mark.run();
                            });
                            found.addView(row);
                        }
                    });
                }, "places").start();
            }, 500);
        }));

        mark.run();
        if (personal) {
            root.addView(a.words(R.string.personal_hint, 14, false), a.wide(6));
            root.addView(garmin, a.wide(6));
            a.show(root, root);
            return;
        }

        java.util.Calendar back = java.util.Calendar.getInstance();
        back.add(java.util.Calendar.HOUR_OF_DAY, 4);
        back.set(java.util.Calendar.MINUTE, 0);
        LinearLayout foot = new LinearLayout(a);
        Button hour = a.button(R.string.back_at, false, null);
        hour.setText(a.getString(R.string.back_at, Radio.moment(a, back.getTimeInMillis())));
        hour.setOnClickListener(v -> new android.app.TimePickerDialog(a, (x, h, m) -> {
            java.util.Calendar today = java.util.Calendar.getInstance();
            back.set(today.get(java.util.Calendar.YEAR), today.get(java.util.Calendar.MONTH), today.get(java.util.Calendar.DAY_OF_MONTH), h, m);
            if (back.before(today)) back.add(java.util.Calendar.DAY_OF_MONTH, 1);
            hour.setText(a.getString(R.string.back_at, Radio.moment(a, back.getTimeInMillis())));
        }, back.get(java.util.Calendar.HOUR_OF_DAY), back.get(java.util.Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(a)).show());
        foot.addView(hour, new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
        LinearLayout.LayoutParams go = new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1);
        go.setMargins(a.dp(8), 0, 0, 0);
        foot.addView(a.button(R.string.set_off, true, v -> new AlertDialog.Builder(a).setTitle(a.recipients()).setMessage(R.string.outing_help)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.set_off, (d, w) -> {
                    if (Radio.on == null || Radio.on.hearth.outings.go(place.getText().toString(), back.getTimeInMillis(), to, goal, end, plan) == null) return;
                    Radio.walk(a);
                    java.util.List<int[]> places = new java.util.ArrayList<>();
                    for (int[] p : new int[][]{near(), goal, end}) if (p != null) places.add(p);
                    if (plan != null) places.addAll(java.util.Arrays.asList(plan.points));
                    Tiles.of(a).keep(Globe.around(places, 1500, 300));
                    Spots.of(a).around(places, 1500, null);
                    a.messages(to);
                    a.sent();
                }).show()), go);
        root.addView(foot, a.wide(8));
        a.show(root, root);
    }

    /** Where a phone last knew that it was, without asking the satellites. */
    private int[] near() {
        android.location.Location best = null;
        android.location.LocationManager lm = a.getSystemService(android.location.LocationManager.class);
        try {
            for (String way : lm.getProviders(true)) {
                android.location.Location l;
                try {
                    l = lm.getLastKnownLocation(way);
                } catch (SecurityException denied) {
                    continue;
                }
                if (l != null && android.os.SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos() < 600_000_000_000L
                        && (best == null || l.getElapsedRealtimeNanos() > best.getElapsedRealtimeNanos())) best = l;
            }
        } catch (SecurityException e) {
            return null;
        }
        return best == null ? null : new int[]{(int) Math.round(best.getLatitude() * 1e6), (int) Math.round(best.getLongitude() * 1e6)};
    }

    /** How it is going, in two lines. */
    String standing(Route r) {
        String seen = r.seen() == 0 ? a.getString(R.string.not_seen) : a.getString(R.string.seen_at, Radio.moment(a, r.seen()));
        if (r.over) return a.getString(R.string.back_since, Radio.moment(a, r.told));
        long now = System.currentTimeMillis();
        return (r.late(now, 0) ? "\u26a0  " + a.getString(R.string.back_late, Radio.moment(a, r.due)) : a.getString(R.string.back_at, Radio.moment(a, r.due))) + "\n" + seen;
    }

    /** Is there somebody at the other end? */
    String guarded(Hearth h, Item i, Route r) {
        if (i.author != h.me || !r.on(System.currentTimeMillis())) return "";
        Set<Integer> can = new TreeSet<>(), cannot = new TreeSet<>(), none = new TreeSet<>();
        for (int p : i.list) if (p != h.me) (r.guards.get(p) == null ? none : r.guards.get(p) ? can : cannot).add(p);
        return "\n" + (can.isEmpty() ? "\u26a0  " + a.getString(R.string.guard_nobody) : "\u2713  " + a.getString(R.string.guard_can, a.names(can)))
                + (cannot.isEmpty() ? "" : "\n\u26a0  " + a.getString(R.string.guard_cannot, a.names(cannot)))
                + (none.isEmpty() || can.isEmpty() && cannot.isEmpty() ? "" : "\n\u2026  " + a.getString(R.string.guard_wait, a.names(none)));
    }

    void route(LinearLayout bubble, TextView text, Hearth h, Item i) {
        Route r = h.outings.walk(i);
        String name = i.text.isEmpty() ? a.getString(R.string.outing) : i.text;
        if (!r.points.isEmpty() || r.goal != null || r.plan != null) {
            MapView map = new MapView(a, true);
            map.show(r);
            bubble.addView(map, 0, new LinearLayout.LayoutParams(a.dp(240), a.dp(170)));
        }
        text.setText(name + "\n" + standing(r) + guarded(h, i, r));
        bubble.setOnClickListener(v -> map(i));
    }

    private Runnable path; // draws the open outing again

    /** One outing, as large as the screen. */
    void map(Item i) {
        Radio r = Radio.on;
        if (r == null) return;
        Set<Integer> to = new TreeSet<>(a.chosen);
        a.leaveAll();
        a.chosen.addAll(to);
        a.viewing = a.returnChat = true;
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(MainActivity.DEEP);
        root.setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12));
        root.addView(a.backArrow());
        TextView title = a.words(R.string.outing, 24, true), how = a.words(R.string.not_seen, 17, false);
        title.setText(r.called(i.author) + (i.text.isEmpty() ? "" : ": " + i.text));
        boolean[] large = {false, false}; // on our own way the map is what counts; and whether that has been decided
        root.addView(title);
        root.addView(how, a.wide(4));
        ProfileView hill = new ProfileView(a);
        TextView left = a.words(R.string.outing, 15, false);
        root.addView(left, a.wide(4));
        root.addView(hill, new LinearLayout.LayoutParams(MainActivity.FILL, a.dp(80)));
        Button again = a.button(R.string.strip_on, false, v -> {
            a.prefs.edit().remove("unstrip").apply();
            v.setVisibility(View.GONE);
        });
        MapView view = new MapView(a, false);
        view.setContentDescription(a.getString(R.string.outing));
        LinearLayout.LayoutParams rest = new LinearLayout.LayoutParams(MainActivity.FILL, 0, 1);
        rest.setMargins(0, a.dp(12), 0, a.dp(8));
        FrameLayout frame = new FrameLayout(a);
        frame.addView(view, new FrameLayout.LayoutParams(MainActivity.FILL, MainActivity.FILL));
        Button me = a.button(R.string.follow, true, null);
        me.setTextSize(14);
        me.setVisibility(View.GONE);
        FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(MainActivity.WRAP, a.dp(44), Gravity.TOP | Gravity.END);
        corner.setMargins(0, a.dp(8), a.dp(8), 0);
        frame.addView(me, corner);
        Button details = a.button(R.string.details, false, v -> {
            large[0] = !large[0];
            path.run();
        });
        details.setTextSize(14);
        details.setBackground(a.round(0xE6305468, 22));
        FrameLayout.LayoutParams other1 = new FrameLayout.LayoutParams(MainActivity.WRAP, a.dp(44), Gravity.TOP | Gravity.START);
        other1.setMargins(a.dp(8), a.dp(8), 0, 0);
        frame.addView(details, other1);
        Button buds = a.button(R.string.buds, false, v -> headset(r, i));
        buds.setTextSize(14);
        buds.setMinHeight(a.dp(48));
        FrameLayout.LayoutParams audio = new FrameLayout.LayoutParams(MainActivity.WRAP, MainActivity.WRAP, Gravity.BOTTOM | Gravity.END);
        audio.setMargins(0, 0, a.dp(8), a.dp(8));
        frame.addView(buds, audio);
        root.addView(frame, rest);
        LinearLayout ahead = new LinearLayout(a);
        ahead.setVisibility(View.GONE);
        root.addView(ahead, a.wide(0));
        Guide[] eyes = {null};
        Runnable stand = () -> {
            if (eyes[0] == null) return;
            view.stand(eyes[0].here, eyes[0].look);
            me.setVisibility(view.follow || eyes[0].here == null ? View.GONE : View.VISIBLE);
            ahead(ahead, view.spots, eyes[0]);
        };
        me.setOnClickListener(v -> {
            view.follow = true;
            stand.run();
        });
        view.let = () -> me.setVisibility(eyes[0] == null || eyes[0].here == null ? View.GONE : View.VISIBLE);
        Button longer = a.button(R.string.hour_more, false, v -> r.back(i, false)), home = a.button(R.string.im_back, true, v -> r.back(i, true));
        Button abroad = a.button(R.string.on_map, false, v -> {
            Route w = r.hearth.outings.walk(i);
            int[] p = w.points.isEmpty() ? w.goal : w.points.lastEntry().getValue();
            if (p == null) return;
            String at = String.format(java.util.Locale.ROOT, "%.6f,%.6f", p[0] / 1e6, p[1] / 1e6);
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + at + "?q=" + at)));
            } catch (android.content.ActivityNotFoundException e) {
                a.tell(R.string.no_map);
            }
        });
        root.addView(abroad, a.wide(8));
        root.addView(again, a.wide(8));
        LinearLayout mineOnly = new LinearLayout(a);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1), other = new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1);
        other.setMargins(a.dp(8), 0, 0, 0);
        mineOnly.addView(longer, half);
        mineOnly.addView(home, other);
        root.addView(mineOnly, a.wide(8));
        path = () -> {
            Route w = r.hearth.outings.walk(i);
            boolean mine = i.author == r.hearth.me && w.on(System.currentTimeMillis());
            how.setText(standing(w) + guarded(r.hearth, i, w));
            view.show(w);
            if (!large[1]) large[0] = large[1] = mine;
            if (!mine && eyes[0] != null) large[0] = false; // back: now it is about the whole way
            details.setText(large[0] ? R.string.details : R.string.large_map);
            for (View v : new View[]{title, abroad}) v.setVisibility(large[0] ? View.GONE : View.VISIBLE);
            how.setVisibility(large[0] && how.getText().toString().indexOf('\u26a0') < 0 ? View.GONE : View.VISIBLE); // a warning is never hidden
            if (mine && eyes[0] == null) {
                eyes[0] = guide = new Guide(a, stand);
                view.follow = true;
                guide.start();
            } else if (!mine && eyes[0] != null) {
                pause();
                eyes[0] = guide = null;
                view.stand(null, Float.NaN);
                me.setVisibility(View.GONE);
                ahead.setVisibility(View.GONE);
            }
            view.mates = mates(r.hearth, i.author);
            List<int[]> places = new ArrayList<>(w.points.values());
            for (int[] p : new int[][]{eyes[0] == null ? null : eyes[0].here, w.goal, w.end}) if (p != null) places.add(0, p);
            if (w.plan != null) places.addAll(java.util.Arrays.asList(w.plan.points));
            view.spots = Spots.of(a).around(places, 1500, () -> a.runOnUiThread(() -> {
                if (path != null) path.run();
            }));
            stand.run();
            boolean steep = !large[0] && w.plan != null && w.plan.steep();
            left.setVisibility(steep ? View.VISIBLE : View.GONE);
            hill.setVisibility(steep ? View.VISIBLE : View.GONE);
            again.setVisibility(steep && a.prefs.getLong("unstrip", 0) == i.id ? View.VISIBLE : View.GONE);
            if (steep) {
                int at = w.plan.at(w.points.values());
                left.setText(progress(w.plan, at));
                hill.show(w.plan, at);
            }
            mineOnly.setVisibility(mine ? View.VISIBLE : View.GONE);
            Headset h = r.headset;
            boolean armed = h != null && h.trip == i;
            buds.setVisibility(android.os.Build.VERSION.SDK_INT >= 31 && mine && r.now() < w.due && i.list.length > 1
                    && (armed || !large[0]) ? View.VISIBLE : View.GONE);
            buds.setText(!armed ? R.string.buds : h.live() ? R.string.buds_cut : R.string.buds_off);
            buds.setBackground(a.round(armed ? 0xFF9A2C22 : 0xE6305468, 24));
        };
        path.run();
        a.show(root, root);
    }

    private void headset(Radio r, Item trip) {
        if (r.headset != null) {
            r.headset.close();
            return;
        }
        if (r.hearth.outings.outing() != trip || r.out() != r.here) return;
        new AlertDialog.Builder(a).setTitle(R.string.buds)
                .setMessage(a.getString(R.string.buds_help, r.watchers(), Radio.moment(a, r.hearth.outings.walk(trip).due)))
                .setNegativeButton(R.string.later, null)
                .setNeutralButton(R.string.buds_test, (d, w) -> testButton())
                .setPositiveButton(R.string.buds_arm, (d, w) -> arm(r, trip)).show();
    }

    private void testButton() {
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle(R.string.buds_test)
                .setMessage(R.string.buds_test_help).setPositiveButton(android.R.string.ok, null).show();
        probe = dialog;
        android.media.session.MediaSession session = Headset.probe(a, dialog);
        dialog.setOnDismissListener(d -> {
            session.release();
            probe = null;
        });
    }

    private void arm(Radio r, Item trip) {
        android.media.AudioDeviceInfo device = Headset.find(a.getSystemService(android.media.AudioManager.class));
        if (device == null) {
            a.tell(R.string.buds_missing);
            return;
        }
        if (!a.allowed(Manifest.permission.RECORD_AUDIO)) {
            a.ask(3, R.string.buds_mic, Manifest.permission.RECORD_AUDIO);
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 && !a.allowed(Manifest.permission.POST_NOTIFICATIONS)) {
            a.ask(1, R.string.buds_notice, Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        if (!r.arm(trip, device)) a.tell(R.string.buds_failed);
    }

    /** Everybody else who is out there, on the same map. */
    private List<MapView.Mate> mates(Hearth h, int except) {
        List<MapView.Mate> out = new ArrayList<>();
        for (Outings.Mate o : h.outings.mates(except)) {
            MapView.Mate m = new MapView.Mate();
            m.animal = o.animal;
            m.at = o.at;
            m.awake = System.currentTimeMillis() - o.seen < 30 * 60_000;
            m.name = Radio.on.called(o.person) + (m.awake ? "" : " \u00b7 " + Radio.moment(a, o.seen));
            out.add(m);
        }
        return out;
    }

    /** The nearest water, hut and peak: how far, and which way from where we look. */
    private void ahead(LinearLayout row, List<Spot> all, Guide g) {
        String[] kinds = a.getResources().getStringArray(R.array.spots), winds = a.getResources().getStringArray(R.array.winds);
        java.text.NumberFormat km = java.text.NumberFormat.getInstance();
        km.setMaximumFractionDigits(1);
        int shown = 0;
        for (int kind : new int[]{Spot.WATER, Spot.HUT, Spot.PEAK}) {
            Spot best = null;
            if (g.here != null) for (Spot s : all) if (s.kind == kind && (best == null || Spot.metres(g.here, s.at()) < Spot.metres(g.here, best.at()))) best = s;
            if (best == null || Spot.metres(g.here, best.at()) > 10_000) continue;
            TextView t = (TextView) row.getChildAt(shown);
            if (t == null) {
                t = a.words(R.string.outing, 14, false);
                t.setGravity(Gravity.CENTER);
                t.setMaxLines(2);
                t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(t, new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1));
            }
            shown++;
            double far = Spot.metres(g.here, best.at()), way = Spot.way(g.here, best.at());
            String distance = far < 1000 ? Math.round(far / 10) * 10 + " m" : km.format(far / 1000) + " km";
            boolean blind = Float.isNaN(g.look);
            char arrow = "\u2191\u2197\u2192\u2198\u2193\u2199\u2190\u2196".charAt((int) Math.round((way - (blind ? 0 : g.look) + 360) % 360 / 45) % 8);
            String says = (kind == Spot.WATER ? "\ud83d\udca7 " : kind == Spot.HUT ? "\ud83c\udfe0 " : "\u26f0 ") + distance + " " + arrow + "\n" + best.name;
            if (says.contentEquals(t.getText())) continue;
            t.setText(says);
            t.setContentDescription(a.getString(R.string.near_far, kinds[kind], best.name, distance, winds[(int) Math.round(way / 45) % 8]));
        }
        while (row.getChildCount() > shown) row.removeViewAt(shown);
        row.setVisibility(shown > 0 ? View.VISIBLE : View.GONE);
    }

    private static final int BAR = 52;
    private LinearLayout sharing; // over every screen, while somebody sees where we are

    void drawSharing() {
        String who = Radio.on == null ? null : Radio.on.watchers();
        if (sharing == null && who == null) return;
        if (sharing == null) {
            LinearLayout bar = sharing = new LinearLayout(a);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setBackgroundColor(0xFFB3261E);
            bar.setVisibility(View.GONE);
            bar.setOnApplyWindowInsetsListener((v, i) -> {
                bar.setPadding(a.dp(14), i.getSystemWindowInsetTop(), a.dp(8), 0);
                return i;
            });
            a.addContentView(bar, new FrameLayout.LayoutParams(MainActivity.FILL, MainActivity.WRAP, Gravity.TOP));
        }
        boolean was = sharing.getVisibility() == View.VISIBLE;
        if (who == null) sharing.setVisibility(View.GONE);
        else if (!who.equals(sharing.getTag()) || !was) {
            sharing.removeAllViews();
            sharing.setTag(who);
            sharing.setVisibility(View.VISIBLE);
            TextView text = a.words(R.string.share_on, 15, true);
            text.setText("📍  " + a.getString(R.string.share_on, who));
            text.setGravity(Gravity.START);
            text.setGravity(Gravity.CENTER_VERTICAL);
            text.setMaxLines(2);
            sharing.addView(text, new LinearLayout.LayoutParams(0, a.dp(BAR), 1));
            Button stop = a.button(R.string.share_off, true, v -> new AlertDialog.Builder(a).setTitle(R.string.share_off).setMessage(R.string.share_sure)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setNeutralButton(R.string.im_back, (d, w) -> {
                        Camp c = Radio.on == null ? null : Radio.on.out();
                        if (c != null) Radio.on.go(c);
                        Item i = c == null ? null : c.hearth.outings.outing();
                        if (i != null) Radio.on.back(i, true);
                    })
                    .setPositiveButton(R.string.share_yes, (d, w) -> {
                        if (Radio.on != null) Radio.on.unshare();
                    }).show());
            stop.setTextSize(14);
            sharing.addView(stop, new LinearLayout.LayoutParams(MainActivity.WRAP, a.dp(BAR - 8)));
        }
        if (was != (who != null)) a.getWindow().getDecorView().requestApplyInsets();
    }
}
