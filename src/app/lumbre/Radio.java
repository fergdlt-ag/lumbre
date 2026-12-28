package app.lumbre;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The radio itself: networks, sound and notifications. What is said, and to whom, is decided in Hearth.
 * At rest it only waits: it tells you when somebody speaks or writes, and stays silent.
 * It plays voices once you choose to listen, and goes back to rest after ten quiet minutes.
 */
public final class Radio extends Service {
    private static final long BEAT = 4 * 60_000, QUIET = 10 * 60_000, FRESH = 2 * 60_000;

    static volatile Radio on;           // the running radio, or null
    static volatile Runnable watcher;   // the screen, told on the main thread when something changes
    static volatile boolean screen;     // is the app on the screen?

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService sender = worker();  // all network writing
    private final ExecutorService speaker = worker(); // one voice at a time
    private final Map<Long, Ear> ears = new HashMap<>(); // what is being said, by message
    private final Gate gate = new Gate();
    private Handler work;               // the memory of the tribe, away from the screen
    private volatile Lan lan;
    private volatile Blue blue;
    private volatile boolean blocked;   // Bluetooth is off, or not allowed
    private final Reach reach = new Reach(SystemClock.elapsedRealtime());
    private final Map<String, Relay> relays = new java.util.concurrent.ConcurrentHashMap<>(); // one, or two while the family moves: see Server
    private final Set<String> reached = java.util.concurrent.ConcurrentHashMap.newKeySet();    // those that answer now
    private Network network;
    private PowerManager.WakeLock wake, glancing;
    private WifiManager.MulticastLock nearby;
    private ConnectivityManager.NetworkCallback networks;
    private final java.util.concurrent.atomic.AtomicBoolean telling = new java.util.concurrent.atomic.AtomicBoolean();
    private int beats;
    private volatile long active;       // when somebody last used the channel
    private volatile boolean hush;      // stop the voice that is playing

    volatile boolean linked, held, recording, listening;
    volatile Ear speaking, air;         // playing now, and coming in now
    volatile Item last;                 // the latest voice
    private volatile Camp lastIn;       // and in which tribe
    final List<Camp> camps = new java.util.concurrent.CopyOnWriteArrayList<>(); // the tribes on this phone, the oldest first
    volatile Camp here;                 // the one on the screen
    volatile Hearth hearth;             // its memory
    volatile int entries;               // how often somebody came in, or came back
    volatile String entered = "";       // the last one

    // ---------------------------------------------------------------- life

    static void start(Context c) {
        Vault.prefs(c).edit().putBoolean("off", false).apply();
        c.startForegroundService(new Intent(c, Radio.class));
    }

    @Override
    public void onCreate() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        try {
            nm.deleteNotificationChannel("on"); // up to 1.39 the one that is always there was counted on the icon
        } catch (SecurityException e) {
            android.util.Log.w("lumbre", "channel", e);
        }
        NotificationChannel still = new NotificationChannel("still", getString(R.string.ch_on), NotificationManager.IMPORTANCE_LOW);
        still.setShowBadge(false);
        nm.createNotificationChannel(still);
        NotificationChannel quiet = new NotificationChannel("quiet", getString(R.string.ch_quiet), NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(quiet);
        nm.createNotificationChannel(new NotificationChannel("air", getString(R.string.ch_air), NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(new NotificationChannel("guard", getString(R.string.ch_guard), NotificationManager.IMPORTANCE_HIGH));
        NotificationChannel near = new NotificationChannel("near", getString(R.string.ch_near), NotificationManager.IMPORTANCE_DEFAULT);
        near.setShowBadge(false);
        nm.createNotificationChannel(near);
        nm.createNotificationChannel(new NotificationChannel("notes", getString(R.string.messages), NotificationManager.IMPORTANCE_HIGH));
        if (!foreground()) { // Android would not let us start from the background
            stopSelf();
            return;
        }
        if (!Vault.any(this)) {
            stopSelf();
            return;
        }
        android.os.HandlerThread t = new android.os.HandlerThread("hearth");
        t.start();
        work = new Handler(t.getLooper());
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lumbre:voice");
        wake.setReferenceCounted(false);
        glancing = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lumbre:look");
        glancing.setReferenceCounted(false);
        nearby = getApplicationContext().getSystemService(WifiManager.class).createMulticastLock("lumbre");
        nearby.setReferenceCounted(false);
        on = this;
        Loud.restore(this);
        adopt();
        if (getSystemService(ConnectivityManager.class).getActiveNetwork() == null) covered = false;
        tune();
        networks = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network n) {
                if (network != null && !network.equals(n)) sender.execute(() -> each(Relay::reconnect)); // Wi-Fi to mobile, or back
                boolean back = network == null;
                network = n;
                sender.execute(() -> {
                    covered = true;
                    each(r -> r.network(true));
                });
                openLan();
                if (back) beat();
            }

            @Override
            public void onLost(Network n) {
                network = null; // no coverage: hang up, and stop trying until Android finds some
                sender.execute(() -> {
                    covered = false;
                    each(r -> r.network(false));
                });
                openLan();
            }
        };
        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(networks, main);
        for (Camp c : camps) for (long circle : c.hearth.waiting()) notice(c, circle, false); // after a restart they would be gone
        main.postDelayed(this::look, Reach.CALM + 500);
        if (screen) visible(true);
        else beat();
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? null : i.getAction();
        if ("stop".equals(a)) stop();
        else if ("beat".equals(a) && on == this) beat();
        else if ("listen".equals(a) && on == this) listen(true);
        else if (a != null && a.startsWith("listen@") && on == this) listen(camp(Integer.parseInt(a.substring(7))));
        else if ("rest".equals(a) && on == this) listen(false);
        else if ("walk".equals(a) && on == this) walk(true);
        else if ("unshare".equals(a) && on == this) unshare();
        else if (("back".equals(a) || "longer".equals(a)) && on == this) {
            Camp c = out();
            if (c != null) back(c.hearth.outings.outing(), "back".equals(a));
        }
        else if (on == this) adopt();
        return on == this ? START_STICKY : START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (on != this) return;
        on = null;
        held = false;
        for (Camp c : camps) c.hearth.save();
        work.getLooper().quitSafely();
        getSystemService(AlarmManager.class).cancel(beatIntent());
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(networks);
        sender.execute(() -> {
            each(Relay::close);
            relays.clear();
            if (lan != null) lan.close();
            if (blue != null) blue.close();
        });
        sender.shutdown();
        speaker.shutdownNow();
        getSystemService(android.location.LocationManager.class).removeUpdates(steps);
        nearby.release();
        changed();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    void stop() {
        Vault.prefs(this).edit().putBoolean("off", true).apply();
        if (on == this) for (Camp c : camps) c.hearth.bye();
        stopSelf();
    }

    /** Lights the tribes that are on this phone and not here yet. A new one comes to the screen. */
    private void adopt() {
        boolean more = false;
        for (int id : Vault.camps(this)) {
            if (camp(id) != null) continue;
            Keys k = Vault.load(this, id);
            if (k == null) continue;
            Camp c = new Camp(this, id, k);
            camps.add(c);
            more = true;
        }
        if (!more) return;
        Camp c = camp(Vault.prefs(this).getInt("here", 0));
        go(c == null ? camps.get(0) : c);
        if (camps.size() < 2) return;
        tune();
        keys();
        for (Camp one : camps) one.hearth.hello();
    }

    Camp camp(int id) {
        for (Camp c : camps) if (c.id == id) return c;
        return null;
    }

    /** To another tribe. We hear the one where we are, and those that we always want to hear. */
    void go(Camp c) {
        if (c == null || c == here || recording) return;
        here = c;
        hearth = c.hearth;
        Vault.prefs(this).edit().putInt("here", c.id).apply();
        ears();
        changed();
    }

    /** The others see an ear above us, each tribe only if we hear it. */
    void ears() {
        for (Camp c : camps) {
            boolean yes = listening && c.audible();
            if (c.hearth.ears == yes) continue;
            c.hearth.ears = yes;
            work.post(c.hearth::hello);
        }
        if (listening) listen(true); // what was said there a moment ago
    }

    /** One tribe leaves this phone. False if it was the last one: then everything goes. */
    boolean leave(Camp c) {
        if (camps.size() < 2) return false;
        c.hearth.bye();
        c.hearth.forgotten = true;
        camps.remove(c);
        if (here == c) go(camps.get(0));
        Vault.forget(this, c.id);
        NotificationManager nm = getSystemService(NotificationManager.class);
        for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) if (n.getTag() != null && n.getTag().startsWith(c.id + " ")) nm.cancel(n.getTag(), n.getId());
        tune();
        keys();
        return true;
    }

    /** Where we are out on an outing, or null. One at a time, in whatever tribe. */
    Camp out() {
        for (Camp c : camps) if (c.hearth.outings.outing() != null) return c;
        return null;
    }

    // ---------------------------------------------------------------- an outing

    private static final long PACE = 5 * 60_000;
    private volatile boolean walking; // Android tells us where we are

    private final android.location.LocationListener steps = new android.location.LocationListener() {
        @Override
        public void onLocationChanged(android.location.Location l) {
            if (l.hasAccuracy() && l.getAccuracy() > 200) return;
            wake.acquire(3000);
            Camp c = out();
            if (c != null) {
                c.hearth.outings.here(l.getTime(), l.getLatitude(), l.getLongitude());
                nearby(new int[]{(int) Math.round(l.getLatitude() * 1e6), (int) Math.round(l.getLongitude() * 1e6)});
            }
            main.post(() -> {
                if (on != Radio.this) return;
                walk(false); // it may have lasted too long
                worry();
            });
        }

        @Override
        public void onProviderEnabled(String p) { }

        @Override
        public void onProviderDisabled(String p) { }

        @Override
        @SuppressWarnings("deprecation")
        public void onStatusChanged(String p, int s, android.os.Bundle b) { }
    };

    private final java.util.Set<String> passed = new java.util.HashSet<>(); // what we have said on this outing
    private long passing;

    /** Water, a hut, a pass or a peak that we come close to: each is said once on an outing. */
    synchronized void nearby(int[] here) {
        Camp c = out();
        Item i = c == null ? null : c.hearth.outings.outing();
        if (i == null) return;
        if (passing != i.id) passed.clear();
        passing = i.id;
        java.util.List<Spot> some = Spot.near(Spots.of(this).around(java.util.Collections.singletonList(here), Spot.CLOSE, () -> work.post(() -> nearby(here))), here, Spot.CLOSE);
        some.removeIf(s -> !passed.add(s.id()));
        if (some.isEmpty()) return;
        boolean water = false;
        StringBuilder all = new StringBuilder();
        for (Spot s : some.subList(0, Math.min(4, some.size()))) {
            water |= s.kind == Spot.WATER;
            all.append(all.length() > 0 ? "\n" : "").append(whereabouts(s, here));
        }
        if (water) all.append("\n").append(getString(R.string.near_dry));
        getSystemService(NotificationManager.class).notify(10, new Notification.Builder(this, "near").setSmallIcon(R.drawable.fire)
                .setContentTitle(getString(R.string.near_title, some.get(0).name)).setContentText(all).setStyle(new Notification.BigTextStyle().bigText(all))
                .setAutoCancel(true).setContentIntent(screen(20, "outing@" + c.id)).build());
    }

    /** "Water: Fuente Fría, 350 m to the north". */
    private String whereabouts(Spot s, int[] here) {
        return getString(R.string.near_one, getResources().getStringArray(R.array.spots)[s.kind], s.name, Math.max(10, Math.round(Spot.metres(here, s.at()) / 10) * 10),
                getResources().getStringArray(R.array.winds)[(int) Math.round(Spot.way(here, s.at()) / 45) % 8]);
    }

    /** Follows us only while we are on an outing, and only by satellite, which needs no coverage. "Seen": the person is looking, so Android lets us. */
    private void walk(boolean seen) {
        boolean want = out() != null && checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (want == walking && !(want && seen)) return;
        walking = want;
        android.location.LocationManager lm = getSystemService(android.location.LocationManager.class);
        lm.removeUpdates(steps);
        if (!foreground() && want) { // after a restart Android waits until Lumbre is opened
            walking = false;
            foreground();
        }
        if (walking) try {
            lm.requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER, PACE, 0, steps, work.getLooper());
        } catch (RuntimeException e) {
            walking = false;
            android.util.Log.w("lumbre", "location", e); // no satellites in this device
        }
    }

    /** From the screen: Android only follows somebody who has just asked for it. */
    static void walk(Context c) {
        c.startForegroundService(new Intent(c, Radio.class).setAction("walk"));
    }

    void back(Item i, boolean over) {
        Camp c = out();
        if (c == null) return;
        Outings o = c.hearth.outings;
        o.back(i, over ? o.walk(i).due : Math.max(now(), o.walk(i).due) + 60 * 60_000, over);
        getSystemService(NotificationManager.class).cancel(9);
        getSystemService(NotificationManager.class).cancel(10);
        walk(false);
        changed();
    }

    /** Perhaps it went to the wrong person. So what they already have goes away too. */
    void unshare() {
        Camp c = out();
        if (c != null) c.hearth.delete(c.hearth.outings.outing());
        getSystemService(NotificationManager.class).cancel(9);
        getSystemService(NotificationManager.class).cancel(10);
        walk(false);
        foreground();
        changed();
    }

    /** Who sees where we are now, or null if nobody does. */
    String watchers() {
        Camp c = out();
        Item i = c == null ? null : c.hearth.outings.outing();
        if (i == null) return null;
        StringBuilder s = new StringBuilder();
        for (int id : i.list) if (id != c.hearth.me) s.append(s.length() > 0 ? ", " : "").append(c.called(id));
        return s.toString();
    }

    /** The one who is out may have no coverage, or no battery. So it is our phone that looks at the clock. */
    private void worry() {
        for (Camp c : camps) worry(c);
    }

    private void worry(Camp c) {
        for (Item i : c.hearth.outings.late(canWarn())) {
            Route r = c.hearth.outings.walk(i);
            java.text.DateFormat clock = android.text.format.DateFormat.getTimeFormat(this);
            boolean mine = i.author == c.hearth.me;
            String text = mine ? getString(R.string.back_ask) : getString(R.string.late_text, clock.format(new java.util.Date(r.due)))
                    + "\n" + (r.seen() == 0 ? getString(R.string.not_seen) : getString(R.string.seen_at, when(this, r.seen())));
            Notification.Builder n = new Notification.Builder(this, "air").setSmallIcon(R.drawable.fire)
                    .setContentTitle(mine ? getString(R.string.back_title_ask) : getString(R.string.late, c.called(i.author)))
                    .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
                    .setContentIntent(screen(19, "notes " + i.circle() + "@" + c.id));
            if (mine) n.addAction(action(getString(R.string.im_back), service(6, "back"))).addAction(action(getString(R.string.hour_more), service(7, "longer")));
            getSystemService(NotificationManager.class).notify(mine ? null : String.valueOf(i.id), 9, n.build());
        }
    }

    boolean canWarn() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel c = nm.getNotificationChannel("air");
        return nm.areNotificationsEnabled() && c != null && c.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    /** The hour, and the day if it is not today. */
    static String when(Context c, long time) {
        return android.text.format.DateUtils.formatDateTime(c, time, android.text.format.DateUtils.FORMAT_SHOW_TIME
                | (android.text.format.DateUtils.isToday(time) ? 0 : android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_ABBREV_ALL));
    }

    /** Too much radon, for example. Also with the screen on. */
    void alarm(Camp c, Thing t) {
        tell(7, "notes", c.title(t.name), getString(R.string.radon_high, Math.round(t.says.get(Thing.RADON) / 100.0)), "things@" + c.id);
    }

    /** Something to do, for us. */
    void asked(Camp c, Tribe.Person by, Task t) {
        if (!screen) tell(6, "notes", c.title(getString(R.string.for_us, by.name)), t.text(), "plans " + t.circle() + "@" + c.id);
    }

    void back(Camp c, Item i) {
        getSystemService(NotificationManager.class).cancel(String.valueOf(i.id), 9);
        if (!screen) tell(5, "notes", c.title(getString(R.string.app_name)), getString(R.string.is_back, c.called(i.author)), "notes " + i.circle() + "@" + c.id);
    }

    private PendingIntent service(int code, String action) {
        return PendingIntent.getService(this, code, new Intent(this, Radio.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent screen(int code, String action) {
        return PendingIntent.getActivity(this, code, new Intent(this, MainActivity.class).setAction(action).putExtra("pass", MainActivity.pass(this)), PendingIntent.FLAG_IMMUTABLE);
    }

    private static Notification.Action action(String text, PendingIntent does) {
        return new Notification.Action.Builder(null, text, does).build();
    }

    /** The small permanent notice that lets Android keep us alive. False if Android refuses. */
    private boolean foreground() {
        String seen = watchers();
        Notification.Builder b = new Notification.Builder(this, "still").setSmallIcon(R.drawable.fire).setOngoing(true)
                .setContentTitle(seen == null ? getString(listening ? R.string.listening : R.string.resting) : getString(R.string.share_on, seen))
                .setContentIntent(screen(0, "open"));
        if (seen != null) b.addAction(action(getString(R.string.share_off), service(8, "unshare")));
        Notification n = b
                .addAction(listening ? action(getString(R.string.rest), service(5, "rest")) : action(getString(R.string.listen), service(4, "listen")))
                .addAction(action(getString(R.string.stop), service(1, "stop"))).build();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    | (listening ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK : 0) | (walking ? ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0));
            else startForeground(1, n);
            return true;
        } catch (RuntimeException e) {
            android.util.Log.w("lumbre", "foreground", e);
            return false;
        }
    }

    // ---------------------------------------------------------------- staying reachable

    /** A light pulse every few minutes. Between pulses the phone is free to sleep. */
    private void beat() {
        wake.acquire(3000);
        sender.execute(() -> each(Keys.today() == topicsDay ? Relay::beat : Relay::reconnect)); // new day, new meeting point
        if (beats % 3 == 0) for (Camp c : camps) if (c.mute == 0 && silent(c)) c.glance = SystemClock.elapsedRealtime() + 40_000; // the others may be waiting in the spare place
        tune();
        refreshLan();
        boolean lost = reach.lost(SystemClock.elapsedRealtime());
        if (linked && silent() && reach.peek(SystemClock.elapsedRealtime(), screen)) { // they may be near and without coverage
            // A phone that falls asleep would not switch Bluetooth off until it wakes, many minutes later.
            if (reach.blue(mode(), SystemClock.elapsedRealtime(), false)) glancing.acquire(Reach.PEEK + 3000);
            main.postDelayed(this::look, Reach.PEEK + 500);
        }
        openBlue();
        watch();
        changed();
        boolean heard = linked || blueCount() > 0 || (screen || lost) && near(); // is there anybody to talk to?
        if (beats++ % 3 == 0 && heard) hello();
        if (beats % 300 == 1) for (Camp c : camps) work.post(c.hearth::daily);
        rest();
        walk(false);
        worry();
        Plugin.beat(this);
        // Without coverage or Bluetooth there is no reason to wake the phone: Android calls us when the network is back.
        boolean reachable = network != null || blue != null || lost && near();
        getSystemService(AlarmManager.class).setAndAllowWhileIdle(reachable ? AlarmManager.ELAPSED_REALTIME_WAKEUP : AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + (reachable ? BEAT : 30 * 60_000), beatIntent());
    }

    /** After ten quiet minutes we go back to waiting in silence. */
    private void rest() {
        if (listening && !recording && speaking == null && SystemClock.elapsedRealtime() - active > QUIET) listen(false);
    }

    /** Is somebody missing who was here today? Phones greet each other every twelve minutes. */
    private boolean silent() {
        for (Camp c : camps) if (silent(c)) return true;
        return false;
    }

    private void hello() {
        for (Camp c : camps) work.post(c.hearth::hello);
    }

    private boolean silent(Camp c) {
        for (Tribe.Person p : c.hearth.others()) if (now() - p.heard > 17 * 60_000 && now() - p.heard < 12 * 3_600_000L) return true;
        return false;
    }

    private PendingIntent beatIntent() {
        return service(2, "beat");
    }

    /** Called when the screen shows or hides the app. */
    void visible(boolean yes) {
        sender.execute(() -> {
            Blue b = blue;
            if (b != null && b.open()) b.search(!yes);
        });
        if (!yes) {
            if (!reach.lost(SystemClock.elapsedRealtime())) nearby.release(); // listening for Wi-Fi multicast costs battery
            return;
        }
        nearby.acquire();
        openLan();
        main.postDelayed(lookout, 5000);
        beats = 0;
        beat();
        sender.execute(() -> each(Relay::hurry));
        main.postDelayed(() -> { // a dead line shows up as an unanswered pulse
            if (on == this) sender.execute(() -> each(Relay::beat));
        }, 6000); // Relay allows five seconds for the answer
    }

    private boolean covered = true; // is there any network? Only for "sender"

    private void each(java.util.function.Consumer<Relay> what) {
        for (Relay r : relays.values()) what.accept(r);
    }

    private void each(Camp c, java.util.function.Consumer<Relay> what) {
        for (Map.Entry<String, Relay> r : relays.entrySet()) if (c.meets(r.getKey())) what.accept(r.getValue());
    }

    /** Connects where the family meets now, and hangs up everywhere else. */
    void tune() {
        sender.execute(() -> {
            if (on != this) return;
            Set<String> wanted = new java.util.LinkedHashSet<>();
            long now = SystemClock.elapsedRealtime();
            for (Camp c : camps) {
                Server s = c.hearth.server();
                wanted.addAll(s.places());
                if (!s.spare().isEmpty() && covered && (c.mute > 0 && now - c.mute > 3 * 60_000 || now < c.glance)) wanted.add(s.spare());
            }
            for (String place : new ArrayList<>(relays.keySet())) if (!wanted.contains(place)) {
                relays.remove(place).close();
                answers(place, false);
            }
            for (String place : wanted) if (!relays.containsKey(place)) {
                Relay[] r = {null};
                r[0] = new Relay(place, () -> topics(place), x -> hear(x, r[0]), up -> sender.execute(() -> {
                    if (relays.get(place) == r[0]) answers(place, up);
                }));
                relays.put(place, r[0]);
                if (!covered) r[0].network(false);
            }
        });
    }

    /** A server answers, or no longer does. We are connected while any of them does. */
    private void answers(String place, boolean up) {
        boolean before = !reached.isEmpty();
        if (up) reached.add(place);
        else reached.remove(place);
        boolean after = !reached.isEmpty();
        long now = SystemClock.elapsedRealtime();
        for (Camp c : camps) {
            boolean ours = false, any = false;
            for (String p : c.hearth.server().places()) ours |= reached.contains(p);
            for (String p : reached) any |= c.meets(p);
            c.hearth.online = any;
            if (ours) c.mute = 0;
            else if (c.mute == 0) {
                c.mute = now;
                main.postDelayed(this::tune, 3 * 60_000 + 500);
            }
        }
        if (before != after) {
            linked = after;
            reach.link(after, now);
            if (!after) wake.acquire(Reach.CALM + 3000);
            else told = false;
            main.postDelayed(this::look, (after ? Reach.STAY : Reach.CALM) + 500);
        }
        if (up) {
            for (Camp c : camps) if (c.meets(place)) {
                c.hearth.reached(place);
                c.hearth.hello();
            }
        }
        changed();
    }

    /** Moves the family, once the new place has answered. */
    void move(String place, java.util.function.Consumer<Boolean> told) {
        new Thread(() -> {
            java.util.concurrent.CountDownLatch up = new java.util.concurrent.CountDownLatch(1);
            Camp c = here;
            Relay r = new Relay(place, () -> topics(c), x -> { }, yes -> {
                if (yes) up.countDown();
            });
            boolean works = false;
            try {
                works = up.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                // Then it does not.
            }
            r.close();
            if (works) c.hearth.move(place);
            boolean ok = works;
            main.post(() -> told.accept(ok));
        }, "move").start();
    }

    private void openLan() {
        sender.execute(() -> {
            Lan old = lan;
            lan = null;
            if (old != null) old.close();
            try {
                lan = new Lan(x -> hear(x, lan));
            } catch (IOException e) {
                // No local network. The relay carries everything.
            }
            changed();
        });
    }

    private int turns;

    /** Opens, reopens or closes Bluetooth, whatever the moment calls for. */
    void openBlue() {
        sender.execute(() -> {
            Blue old = blue;
            boolean wanted = Build.VERSION.SDK_INT >= 29 && reach.blue(mode(), SystemClock.elapsedRealtime(), bridge());
            if (!wanted) blocked = false;
            List<java.util.UUID> names = new ArrayList<>();
            // One name is called out and the others are only listened for. With several tribes they take turns, while nobody is here.
            int turn = blueCount() > 0 ? turns : camps.size() < 2 ? 0 : beats;
            turns = turn;
            for (int n = 0; n < camps.size(); n++) for (Keys k : camps.get((n + turn) % camps.size()).hearth.ring()) names.add(k.beacon(Math.max(Keys.today(), k.day)));
            if (old == null ? !wanted : wanted && old.open() && old.names.equals(names)) return;
            blue = null;
            if (old != null) old.close();
            blocked = false;
            if (wanted) try {
                blue = new Blue(this, names, this::hear, () -> {
                    for (Camp c : camps) c.hearth.hello(); // a phone came or went: compare messages
                    changed();
                }, !screen);
            } catch (IOException | RuntimeException e) {
                blocked = true;
                android.util.Log.w("lumbre", "bluetooth", e); // off, or not allowed. The next beat tries again
            }
            changed();
        });
    }

    /** What to do without coverage, as chosen in this phone. */
    int mode() {
        SharedPreferences p = Vault.prefs(this);
        return p.getInt("reach", p.getBoolean("blue", false) ? Reach.ALWAYS : Reach.ASK);
    }

    /** Somebody hears the family only through our Bluetooth. */
    private boolean bridge() {
        for (Camp c : camps) for (Tribe.Person p : c.hearth.others()) if ((roads(c, p.device) & (Roads.BLUE | Roads.NET)) == Roads.BLUE) return true;
        return false;
    }

    /** Is there anybody whom Bluetooth might bring closer? */
    private boolean apart() {
        for (Camp c : camps) if (c.hearth.me != 0) for (Tribe.Person p : c.hearth.others()) if ((roads(c, p.device) & (Roads.BLUE | Roads.WIFI)) == 0) return true;
        return false;
    }

    /** Coverage came or went a moment ago: is it time for Bluetooth, for Wi-Fi alone, or for a question? */
    private void look() {
        if (on != this) return;
        long now = SystemClock.elapsedRealtime();
        openBlue();
        boolean lost = reach.lost(now);
        if (lost) nearby.acquire(); // Wi-Fi without internet still joins those who are on it
        else if (!screen) nearby.release();
        if (!lost) getSystemService(NotificationManager.class).cancel(5);
        changed();
        if (!lost || screen || Build.VERSION.SDK_INT < 29 || !apart()) return;
        main.postDelayed(() -> { // a longer wait before disturbing somebody who is not looking
            if (on != this || screen || !reach.lost(SystemClock.elapsedRealtime())) return;
            SharedPreferences p = Vault.prefs(this);
            boolean ask = mode() == Reach.ASK && now() - p.getLong("reach.asked", 0) > Keys.DAY;
            if (!ask && !blocked || blueCount() > 0 || told) return;
            told = true;
            if (ask) p.edit().putLong("reach.asked", now()).apply();
            tell(5, "notes", getString(R.string.no_cover), getString(blocked ? R.string.blue_enable : R.string.reach_tap), "reach");
        }, 40_000);
    }

    private boolean told; // the notification, once for each time without coverage

    /** Should the screen ask now? */
    boolean offer(boolean sending) {
        return Build.VERSION.SDK_INT >= 29 && apart() && reach.ask(mode(), SystemClock.elapsedRealtime(), sending);
    }

    /** Bluetooth is wanted, and Android does not let us. */
    boolean blocked() {
        return blocked && blue == null && (mode() == Reach.ALWAYS || reach.lost(SystemClock.elapsedRealtime()));
    }

    void only() {
        reach.once();
        openBlue();
    }

    /** Bluetooth for a few minutes, so that two phones can tell that they are together. */
    void meet() {
        reach.meet(SystemClock.elapsedRealtime());
        openBlue();
        main.postDelayed(this::look, Reach.TRY + 1000);
    }

    boolean near(long device) {
        return near(here, device);
    }

    boolean near(Camp c, long device) {
        if (c.roads.near(device, now())) return true;
        refreshLan();
        return false;
    }

    private long looked;

    /** A Wi-Fi or a hotspot that has just come up must not go unnoticed. */
    private void refreshLan() {
        long now = SystemClock.elapsedRealtime();
        if (now - looked < 4000) return;
        looked = now;
        sender.execute(() -> {
            Lan l = lan;
            if (l != null && !l.stale()) return;
            openLan();
            main.postDelayed(this::hello, 1000); // whoever is there will want to know
        });
    }

    /** Android says nothing when this phone becomes a hotspot: its own network stays as it was. So we look, while somebody is looking at us. */
    private final Runnable lookout = new Runnable() {
        @Override
        public void run() {
            main.removeCallbacks(this);
            if (on != Radio.this) return;
            refreshLan();
            if (screen && (near() || blueCount() > 0)) for (Camp c : camps) work.post(c.hearth::here);
            if (screen) main.postDelayed(this, 5000);
        }
    };

    /** Something of ours went out. If somebody does not get it, they may be near and without coverage. */
    void wrote() {
        main.postDelayed(() -> {
            if (on != this || !linked || !hearth.unanswered(now() - 60_000)) return;
            reach.look(SystemClock.elapsedRealtime(), Reach.TRY);
            openBlue();
            main.postDelayed(this::look, Reach.TRY + 1000);
        }, 12_000);
    }

    boolean blueOn() {
        return blue != null;
    }

    int blueCount() {
        Blue b = blue;
        return b == null ? 0 : b.count();
    }

    /** How a phone of the family can be reached now. */
    int roads(long device) {
        return roads(here, device);
    }

    private int roads(Camp c, long device) {
        return c.roads.of(device, now()) & (blueCount() > 0 ? ~0 : ~Roads.BLUE);
    }

    boolean near() {
        Lan l = lan;
        return l != null && l.open();
    }

    private volatile int topicsDay = Keys.today();

    /** What our tribes that meet there listen to. One connection carries them all. */
    private List<String> topics(String place) {
        List<String> t = new ArrayList<>();
        for (Camp c : camps) if (c.meets(place)) t.addAll(topics(c));
        return t;
    }

    private List<String> topics(Camp c) {
        List<String> t = new ArrayList<>();
        topicsDay = Keys.today();
        for (int d = topicsDay - 1; d <= topicsDay + 1; d++) for (Keys k : c.hearth.ring()) if (d >= k.day) t.add(k.topic(d));
        Keys now = c.hearth.ring().get(0);
        for (byte[] m : c.follows) t.add(now.topic(Math.max(topicsDay, now.day), m));
        return t;
    }

    // ---------------------------------------------------------------- talking

    /** Talks to some people, or to everybody if none is named, for as long as the button is held. It also opens our ears. */
    void talk(boolean yes, Set<Integer> to) {
        if (yes && hearth.me == 0) return;
        Hearth hearth = this.hearth; // also if we go elsewhere meanwhile
        held = yes;
        if (!yes || recording) return;
        recording = true;
        listen(true);
        new Thread(() -> {
            while (held) { // again, if the button was pressed anew while the last words were going out
                Item i = hearth.speak(to);
                if (i == null) break;
                byte[] stream = Keys.random(16);
                int[] n = {0};
                long limit = SystemClock.elapsedRealtime() + 60_000;
                try {
                    Voice.record(() -> held && SystemClock.elapsedRealtime() < limit, chunk -> hearth.piece(i, n[0]++, chunk, stream));
                    if (SystemClock.elapsedRealtime() >= limit) held = false;
                } catch (IOException | RuntimeException e) {
                    android.util.Log.w("lumbre", "microphone", e);
                    held = false;
                }
                hearth.over(i, n[0], stream);
            }
            active = SystemClock.elapsedRealtime();
            recording = held = false;
            changed();
        }, "mic").start();
        changed();
    }

    // ---------------------------------------------------------------- the air

    long now() {
        return System.currentTimeMillis();
    }

    void later(Runnable r, long ms) {
        work.postDelayed(() -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                android.util.Log.w("lumbre", "work", e); // better one thing undone than the whole radio gone
            }
        }, ms);
    }

    void keys() {
        sender.execute(() -> {
            each(Relay::reconnect); // to listen at the new meeting points
        });
        openBlue();
    }

    void send(Camp c, Packet p, byte[] stream, int seq, Keys k) {
        refreshLan();
        if (p.time / Keys.DAY < k.day) return; // this phone's clock is wrong
        sender.execute(() -> {
            byte[] sealed = k.seal(p, stream, seq);
            int day = (int) (p.time / Keys.DAY);
            Lan l = lan;
            Blue b = blue;
            if (p.big() && !p.near) { // photos and videos take one road only
                each(c, r -> r.send(k.topic(day, p.voice), sealed));
                return;
            }
            if (l != null) l.send(sealed);
            if (b != null) b.send(sealed, null);
            if (!p.big() && p.type != Packet.HERE) each(c, r -> r.send(k.topic(day), sealed));
        });
    }

    private void hear(byte[] sealed, Object from) {
        try {
            take(sealed, from);
        } catch (RuntimeException e) {
            android.util.Log.w("lumbre", "strange packet", e); // whatever they send us, we go on
        }
    }

    private void take(byte[] sealed, Object from) {
        Packet p = null;
        Keys key = null;
        Camp c = null;
        synchronized (gate) {
            if (on != this) return;
            for (Camp one : camps) {
                for (Keys k : one.hearth.ring()) if ((p = (key = k).open(sealed, now())) != null) break;
                if (p == null) continue;
                c = one;
                break;
            }
            if (p == null || p.member == c.hearth.peers.me) return;
            Blue b = blue;
            if (b != null && b.prove(from)) changed();
            boolean far = from instanceof Relay;
            if (p.type == Packet.HERE) {
                if (!far && gate.fresh(p.stream, p.seq, now())) here(c, p.member);
                return;
            }
            // Versions up to 1.29 do not say it. But nobody else has the key of a door, so nobody has passed this on.
            if (!far && key.epoch == 0) here(c, p.member);
            int road = far ? Roads.NET : from == lan ? Roads.WIFI : Roads.BLUE; // counts even if another road was quicker
            if (!p.big() && p.type != Packet.BYE && c.roads.heard(p.member, road, now())) changed();
            if (!gate.fresh(p.stream, p.seq, now())) return;
            wake.acquire(3000);
            passOn(c, sealed, p, key, from);
        }
        if (p.day == Keys.today()) c.hearth.advance(p.day);
        c.hearth.hear(p, key);
    }

    /** This phone is next to us. */
    private void here(Camp c, long device) {
        work.post(() -> c.hearth.days.seen(device)); // not under the lock of the gate
        if (c.roads.here(device, now())) changed();
    }

    /** Every phone is a bridge: from the internet to Bluetooth, from Bluetooth to more Bluetooth, and back. */
    private void passOn(Camp c, byte[] sealed, Packet p, Keys key, Object from) {
        Blue b = blue;
        if (b != null && !(p.big() && from instanceof Relay)) b.send(sealed, from);
        if (!p.offline || p.big() || from instanceof Relay) return;
        sender.execute(() -> {
            Lan l = lan;
            if (l != null && from != l) l.send(sealed);
            each(c, r -> r.send(key.topic(p.day), sealed));
        });
    }

    // ---------------------------------------------------------------- what Hearth tells us

    boolean roomy() {
        return linked && !getSystemService(ConnectivityManager.class).isActiveNetworkMetered();
    }

    void follow(Camp c, byte[] media, boolean yes) {
        c.follows.removeIf(m -> java.util.Arrays.equals(m, media));
        if (yes) c.follows.add(media);
        Keys k = c.hearth.ring().get(0);
        sender.execute(() -> each(c, r -> r.follow(k.topic(Math.max(Keys.today(), k.day), media), yes)));
    }

    void arrived(Camp c, Item i) {
        if (!i.fresh) return;
        if (i.kind == Item.VOICE && now() - i.time < FRESH) ear(c, i);
        else announce(c, i, true); // also a voice that comes late
    }

    void piece(Camp c, Item i, int n, byte[] audio) {
        if (i.author == c.hearth.me || now() - i.time > FRESH + 60_000) return; // an old recording being completed
        Ear e;
        synchronized (ears) {
            e = ears.get(i.id);
        }
        if (e == null) return;
        active = SystemClock.elapsedRealtime();
        e.offer(n, audio);
    }

    void over(Camp c, Item i) {
        Ear e;
        synchronized (ears) {
            e = ears.get(i.id);
        }
        if (e == null) return;
        e.over(i.length);
        if (!e.queued) announce(c, i, false); // it rang when it began. Now it waits like any other message
    }

    /** Somebody opens the channel to us. */
    private void ear(Camp c, Item i) {
        rest(); // the pulse may be late: a voice after a long silence must not burst out
        Ear e = new Ear(i);
        e.camp = c;
        synchronized (ears) {
            ears.values().removeIf(x -> x.age() > FRESH);
            if (ears.size() > 15) return;
            ears.put(i.id, e);
        }
        air = e;
        last = i;
        lastIn = c;
        active = SystemClock.elapsedRealtime();
        if (listening && c.audible()) play(e);
        else {
            if (!screen) ring(c, i);
            main.postDelayed(() -> { // if the end of it never comes
                if (!e.queued) notice(c, i.circle(), false);
            }, FRESH);
        }
        changed();
    }

    void news(Camp c, int what, Tribe.Person p) {
        if (what == Hearth.JOINED || what == Hearth.MOVED) {
            entered = p.name;
            entries++;
        }
        if (what == Hearth.WELCOME) Vault.prefs(this).edit().putString("name", p.name).putInt("animal", p.animal).apply();
        int text = what == Hearth.JOINED ? R.string.joined : what == Hearth.MOVED ? R.string.moved
                : what == Hearth.KNOCK ? R.string.knock : what == Hearth.APPROVED ? R.string.up_news : what == Hearth.REPLACED ? R.string.replaced : what == Hearth.EXPELLED ? R.string.expelled : 0;
        if (text != 0 && !screen) tell(what == Hearth.APPROVED ? 5 : 8, "notes", c.title(getString(R.string.app_name)), getString(text, p.name), what == Hearth.APPROVED ? "update" : "open@" + c.id);
        changed();
    }

    String called(int person) {
        return here.called(person);
    }

    /** Who speaks into it. In another tribe than ours, also which one. */
    String called(Ear e) {
        Camp c = (Camp) e.camp;
        return c == null || c == here ? called(e.item.author) : c.title(c.called(e.item.author));
    }

    /** Is it our own voice? */
    boolean ours(Ear e) {
        Camp c = e.camp == null ? here : (Camp) e.camp;
        return e.item.author == c.hearth.me;
    }

    private long ringing; // what the notifications on the screen are about

    void removed(Camp c, Item i) {
        synchronized (ears) { ears.remove(i.id); }
        if (last == i) last = null;
        if (air != null && air.item == i) air = null;
        Pictures.SMALL.remove(i.id);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (i.kind == Item.OUTING) nm.cancel(String.valueOf(i.id), 9);
        announce(c, i, false); // what is left
        if (ringing == i.id) nm.cancel(3);
    }

    /** Words meant only for some never show outside the app. */
    static volatile String reading = ""; // the conversation that somebody has before their eyes

    static String place(Camp c, long circle) {
        return c.id + " " + circle;
    }

    /** Each conversation has one notification, with all that waits in it. It goes when it has been read, wherever that was. */
    private void announce(Camp c, Item i, boolean aloud) {
        main.post(() -> notice(c, i.circle(), aloud));
    }

    void notice(Camp c, long circle, boolean aloud) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        String place = place(c, circle);
        List<Item> all = c.hearth.unread(circle);
        if (all.isEmpty() || !camps.contains(c) || screen && reading.equals(place)) {
            nm.cancel(place, 2);
            return;
        }
        if (!aloud && screen) return; // it is already seen inside
        Notification.InboxStyle lines = new Notification.InboxStyle();
        for (Item i : all.subList(Math.max(0, all.size() - 6), all.size())) lines.addLine(i.family ? c.called(i.author) + ": " + words(i) : words(i));
        Item last = all.get(all.size() - 1);
        nm.notify(place, 2, new Notification.Builder(this, screen ? "quiet" : "notes").setSmallIcon(R.drawable.fire).setContentTitle(c.title(c.called(last.author)))
                .setContentText(words(last)).setStyle(lines).setNumber(all.size()).setWhen(last.time).setShowWhen(true).setCategory(Notification.CATEGORY_MESSAGE)
                .setAutoCancel(true).setOnlyAlertOnce(!aloud).setContentIntent(screen(1000 + (place.hashCode() & 0xFFFF), "notes " + circle + "@" + c.id)).build());
        if (screen && aloud && !recording && speaking == null) chime();
    }

    /** With Lumbre open nothing should jump over what one is doing. A short sound is enough. */
    private void chime() {
        android.media.Ringtone r = android.media.RingtoneManager.getRingtone(this, android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION));
        if (r == null) return;
        r.setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION).build());
        r.play();
    }

    /** What may be said on a locked screen. */
    private String words(Item i) {
        String what = i.kind == Item.VOICE ? getString(R.string.voice_note) : i.kind == Item.PHOTO ? getString(R.string.photo) : i.kind == Item.VIDEO ? getString(R.string.video)
                : i.kind == Item.OUTING ? getString(R.string.outing_to, i.text) : i.text;
        return i.family ? what : getString(i.kind == Item.VOICE ? R.string.private_voice : R.string.private_note);
    }

    private void tell(int id, String channel, String title, String text, String action) {
        getSystemService(NotificationManager.class).notify(id, new Notification.Builder(this, channel).setSmallIcon(R.drawable.fire)
                .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
                .setContentIntent(screen(10 + id, action)).build());
    }

    /** Somebody speaks while we rest. */
    private void ring(Camp c, Item i) {
        ringing = i.id;
        getSystemService(NotificationManager.class).notify(3, new Notification.Builder(this, "air")
                .setSmallIcon(R.drawable.fire).setContentTitle(c.title(getString(i.family ? R.string.speaks : R.string.speaks_private, c.called(i.author))))
                .setContentText(getString(R.string.tap_listen)).setAutoCancel(true).setTimeoutAfter(FRESH)
                .setContentIntent(screen(6, "listen@" + c.id)).addAction(action(getString(R.string.listen), service(4, "listen@" + c.id))).build());
    }

    // ---------------------------------------------------------------- listening

    /** Somebody speaks there, and we want to hear it. */
    void listen(Camp c) {
        if (c == null) return;
        go(c);
        if (!c.audible()) c.hear(Camp.HERE);
        listen(true);
    }

    /** Opens our ears, and plays what was said in the last two minutes. Or closes them, at once. */
    void listen(boolean yes) {
        active = SystemClock.elapsedRealtime();
        hush = !yes;
        if (yes) {
            getSystemService(NotificationManager.class).cancel(3);
            List<Ear> waiting;
            synchronized (ears) {
                waiting = new ArrayList<>(ears.values());
            }
            for (Ear e : waiting) if (!e.queued && e.age() < FRESH && ((Camp) e.camp).audible()) play(e);
        }
        if (listening != yes) {
            listening = yes;
            foreground();
            for (Camp c : camps) c.hearth.ears = yes && c.audible();
            hello(); // the others see an ear above us
        }
        changed();
    }

    /** The person speaking at this moment, heard or not. */
    Ear air() {
        Ear e = air;
        return e != null && e.live() ? e : null;
    }

    /** Queues a voice. If two people speak at once, the second plays right after the first. */
    private void play(Ear ear) {
        ear.queued = true;
        speaker.execute(() -> {
            try {
                while (recording) Thread.sleep(50);
                if (hush || ear.item.withdrawn) return;
                wake.acquire(90_000);
                speaking = ear;
                changed();
                Loud.begin(this);
                try {
                    Voice.play(ear, () -> recording, () -> hush || ear.item.withdrawn);
                    if (!hush && ear.camp != null) {
                        ((Camp) ear.camp).hearth.listened(ear.item);
                        announce((Camp) ear.camp, ear.item, false);
                    }
                } finally {
                    Loud.end(this);
                }
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("lumbre", "loudspeaker", e);
            } catch (InterruptedException e) {
                return;
            } finally {
                speaking = null;
                active = SystemClock.elapsedRealtime();
                synchronized (ears) {
                    ears.values().remove(ear);
                }
                wake.acquire(1000);
                changed();
            }
        });
    }

    byte[] invitation(int person) {
        return hearth.invite(person).toBytes();
    }

    /** Plays a recording from the last month. */
    void play(Item i) {
        play(here, i);
    }

    private void play(Camp c, Item i) {
        if (speaking != null || recording) return;
        hush = false;
        Ear e = new Ear(i);
        e.camp = c;
        speaker.execute(() -> {
            for (int n = 0; n < i.length; n++) {
                byte[] audio = c.hearth.sound(i, n);
                if (audio != null) e.offer(n, audio);
            }
            e.over(i.length);
            play(e);
        });
    }

    /** Two short notes, to choose the volume. */
    void taste() {
        if (speaking != null || recording) return;
        speaker.execute(() -> {
            Loud.begin(this);
            try {
                Voice.notes();
            } catch (IOException | InterruptedException e) {
                android.util.Log.w("lumbre", "loudspeaker", e);
            } finally {
                Loud.end(this);
            }
        });
    }

    void replay() {
        if (last != null && lastIn != null) play(lastIn, last);
    }

    // ---------------------------------------------------------------- guarding the updates

    /** Once a day, the phone of an admin looks for changes in the code and reports every one of them. */
    private void watch() {
        SharedPreferences p = Vault.prefs(this);
        long now = System.currentTimeMillis();
        boolean admin = false;
        for (Camp c : camps) admin |= c.hearth.admin();
        if (!admin || !linked || Math.abs(now - p.getLong("looked", 0)) < Keys.DAY) return;
        p.edit().putLong("looked", now).apply();
        new Thread(() -> {
            try {
                report(Update.look());
            } catch (IOException | RuntimeException e) {
                p.edit().putLong("looked", now - Keys.DAY * 23 / 24).apply(); // try again in an hour
            }
        }, "watch").start();
    }

    private void report(Update u) {
        SharedPreferences p = Vault.prefs(this);
        String seen = p.getString("seen", "");
        if (u.changes.isEmpty() || seen.equals(u.changes.get(0).id)) return;
        p.edit().putString("seen", u.changes.get(0).id).apply();
        if (seen.isEmpty()) return; // first look: nothing to compare with
        StringBuilder s = new StringBuilder();
        boolean strange = false;
        if (!u.knows(seen)) strange = true; // too many to show, or somebody has rewritten the past
        for (Update.Change c : u.changes) {
            if (c.id.equals(seen)) break;
            strange |= c.strange;
            s.append(c.strange ? "\u26a0 " : "").append(c.who).append(": ").append(c.what).append('\n');
        }
        getSystemService(NotificationManager.class).notify(4, new Notification.Builder(this, "guard").setSmallIcon(R.drawable.fire)
                .setContentTitle(getString(strange ? R.string.guard_strange : R.string.guard_change)).setContentText(getString(R.string.guard_ask))
                .setStyle(new Notification.BigTextStyle().bigText(getString(R.string.guard_ask) + "\n" + s)).setAutoCancel(true)
                .setContentIntent(screen(7, "review")).build());
    }

    /** One background thread that quietly ignores work after it has been shut down. */
    private static ExecutorService worker() {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), new ThreadPoolExecutor.DiscardPolicy());
    }

    void changed() {
        if (telling.getAndSet(true)) return; // many changes at once are painted once
        main.post(() -> {
            telling.set(false);
            Runnable w = watcher;
            if (w != null) w.run();
        });
    }
}
