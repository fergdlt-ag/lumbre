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
public final class Radio extends Service implements Hearth.World {
    private static final long BEAT = 4 * 60_000, QUIET = 10 * 60_000, FRESH = 2 * 60_000;

    static volatile Radio on;           // the running radio, or null
    static volatile Runnable watcher;   // the screen, told on the main thread when something changes
    static volatile boolean screen;     // is the app on the screen?

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService sender = worker();  // all network writing
    private final ExecutorService speaker = worker(); // one voice at a time
    private final Map<Long, Ear> ears = new HashMap<>(); // what is being said, by message
    private final Gate gate = new Gate();
    private volatile Keys keys;         // where to connect. The family key itself is in Hearth
    private Handler work;               // the memory of the tribe, away from the screen
    private volatile Lan lan;
    private volatile Blue blue;
    private volatile boolean blocked;   // Bluetooth is off, or not allowed
    private final Reach reach = new Reach(SystemClock.elapsedRealtime());
    private final Map<String, Relay> relays = new java.util.concurrent.ConcurrentHashMap<>(); // one, or two while the family moves: see Server
    private final Set<String> reached = java.util.concurrent.ConcurrentHashMap.newKeySet();    // those that answer now
    private volatile long mute = SystemClock.elapsedRealtime(), glance; // none of our own places answers since then, or 0. Looking at the spare until
    private final Roads roads = new Roads();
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
    volatile Hearth hearth;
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
        nm.createNotificationChannel(new NotificationChannel("on", getString(R.string.ch_on), NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("air", getString(R.string.ch_air), NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(new NotificationChannel("guard", getString(R.string.ch_guard), NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(new NotificationChannel("notes", getString(R.string.messages), NotificationManager.IMPORTANCE_HIGH));
        if (!foreground()) { // Android would not let us start from the background
            stopSelf();
            return;
        }
        keys = Vault.load(this);
        if (keys == null) {
            stopSelf();
            return;
        }
        SharedPreferences p = Vault.prefs(this);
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
        hearth = new Hearth(this, Vault.disk(this), keys, p.getString("name", ""), p.getInt("animal", 0));
        hearth.version = Update.version(this);
        if (!keys.isBlank() && hearth.holdsKeys()) Vault.save(this, keys = keys.blank()); // the secret lives on in the sealed files, and moves forward there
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
        else if ("rest".equals(a) && on == this) listen(false);
        else if ("walk".equals(a) && on == this) walk(true);
        else if ("unshare".equals(a) && on == this) unshare();
        else if (("back".equals(a) || "longer".equals(a)) && on == this) {
            Item o = hearth.outings.outing();
            if (o != null) back(o, "back".equals(a));
        }
        return keys == null ? START_NOT_STICKY : START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (on != this) return;
        on = null;
        held = false;
        hearth.save();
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
        if (on == this) hearth.bye();
        stopSelf();
    }

    // ---------------------------------------------------------------- an outing

    private static final long PACE = 5 * 60_000;
    private volatile boolean walking; // Android tells us where we are

    private final android.location.LocationListener steps = new android.location.LocationListener() {
        @Override
        public void onLocationChanged(android.location.Location l) {
            if (l.hasAccuracy() && l.getAccuracy() > 200) return;
            wake.acquire(3000);
            hearth.outings.here(l.getTime(), l.getLatitude(), l.getLongitude());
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

    /** Follows us only while we are on an outing, and only by satellite, which needs no coverage. "Seen": the person is looking, so Android lets us. */
    private void walk(boolean seen) {
        boolean want = hearth.outings.outing() != null && checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED;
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
        hearth.outings.back(i, over ? hearth.outings.walk(i).due : Math.max(now(), hearth.outings.walk(i).due) + 60 * 60_000, over);
        getSystemService(NotificationManager.class).cancel(9);
        walk(false);
        changed();
    }

    /** Perhaps it went to the wrong person. So what they already have goes away too. */
    void unshare() {
        Item i = hearth.outings.outing();
        if (i != null) hearth.delete(i);
        getSystemService(NotificationManager.class).cancel(9);
        walk(false);
        foreground();
        changed();
    }

    /** Who sees where we are now, or null if nobody does. */
    String watchers() {
        Item i = hearth == null ? null : hearth.outings.outing();
        if (i == null) return null;
        StringBuilder s = new StringBuilder();
        for (int id : i.list) if (id != hearth.me) s.append(s.length() > 0 ? ", " : "").append(called(id));
        return s.toString();
    }

    /** The one who is out may have no coverage, or no battery. So it is our phone that looks at the clock. */
    private void worry() {
        for (Item i : hearth.outings.late(canWarn())) {
            Route r = hearth.outings.walk(i);
            java.text.DateFormat clock = android.text.format.DateFormat.getTimeFormat(this);
            boolean mine = i.author == hearth.me;
            String text = mine ? getString(R.string.back_ask) : getString(R.string.late_text, clock.format(new java.util.Date(r.due)))
                    + "\n" + (r.seen() == 0 ? getString(R.string.not_seen) : getString(R.string.seen_at, when(this, r.seen())));
            Notification.Builder n = new Notification.Builder(this, "air").setSmallIcon(R.drawable.fire)
                    .setContentTitle(mine ? getString(R.string.back_title_ask) : getString(R.string.late, called(i.author)))
                    .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
                    .setContentIntent(screen(19, "notes " + i.circle()));
            if (mine) n.addAction(action(getString(R.string.im_back), service(6, "back"))).addAction(action(getString(R.string.hour_more), service(7, "longer")));
            getSystemService(NotificationManager.class).notify(mine ? null : String.valueOf(i.id), 9, n.build());
        }
    }

    @Override
    public boolean canWarn() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel c = nm.getNotificationChannel("air");
        return nm.areNotificationsEnabled() && c != null && c.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    /** The hour, and the day if it is not today. */
    static String when(Context c, long time) {
        return android.text.format.DateUtils.formatDateTime(c, time, android.text.format.DateUtils.FORMAT_SHOW_TIME
                | (android.text.format.DateUtils.isToday(time) ? 0 : android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_ABBREV_ALL));
    }

    @Override
    public void back(Item i) {
        getSystemService(NotificationManager.class).cancel(String.valueOf(i.id), 9);
        if (!screen) tell(5, "notes", getString(R.string.app_name), getString(R.string.is_back, called(i.author)), "notes " + i.circle());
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
        Notification.Builder b = new Notification.Builder(this, "on").setSmallIcon(R.drawable.fire).setOngoing(true)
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
        if (mute == 0 && beats % 3 == 0 && silent()) glance = SystemClock.elapsedRealtime() + 40_000; // the others may be waiting in the spare place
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
        if (beats++ % 3 == 0 && heard) work.post(hearth::hello);
        if (beats % 300 == 1) work.post(hearth::daily);
        rest();
        walk(false);
        worry();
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
        for (Tribe.Person p : hearth.others()) if (now() - p.heard > 17 * 60_000 && now() - p.heard < 12 * 3_600_000L) return true;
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

    /** Connects where the family meets now, and hangs up everywhere else. */
    private void tune() {
        sender.execute(() -> {
            if (on != this) return;
            Server s = hearth.server();
            List<String> wanted = s.places();
            long now = SystemClock.elapsedRealtime();
            if (!s.spare().isEmpty() && covered && (mute > 0 && now - mute > 3 * 60_000 || now < glance)) wanted.add(s.spare());
            for (String place : new ArrayList<>(relays.keySet())) if (!wanted.contains(place)) {
                relays.remove(place).close();
                answers(place, false);
            }
            for (String place : wanted) if (!relays.containsKey(place)) {
                Relay[] r = {null};
                r[0] = new Relay(place, this::topics, x -> hear(x, r[0]), up -> sender.execute(() -> {
                    if (relays.get(place) == r[0]) answers(place, up);
                }));
                relays.put(place, r[0]);
                if (!covered) r[0].network(false);
            }
        });
    }

    @Override
    public void places() {
        tune();
    }

    /** A server answers, or no longer does. We are connected while any of them does. */
    private void answers(String place, boolean up) {
        boolean before = !reached.isEmpty();
        if (up) reached.add(place);
        else reached.remove(place);
        boolean after = !reached.isEmpty();
        long now = SystemClock.elapsedRealtime();
        boolean ours = false;
        for (String p : hearth.server().places()) ours |= reached.contains(p);
        if (ours) mute = 0;
        else if (mute == 0) {
            mute = now;
            main.postDelayed(this::tune, 3 * 60_000 + 500);
        }
        if (before != after) {
            linked = after;
            reach.link(after, now);
            if (!after) wake.acquire(Reach.CALM + 3000);
            else told = false;
            main.postDelayed(this::look, (after ? Reach.STAY : Reach.CALM) + 500);
            hearth.online = after;
        }
        if (up) {
            hearth.reached(place);
            hearth.hello();
        }
        changed();
    }

    /** Moves the family, once the new place has answered. */
    void move(String place, java.util.function.Consumer<Boolean> told) {
        new Thread(() -> {
            java.util.concurrent.CountDownLatch up = new java.util.concurrent.CountDownLatch(1);
            Relay r = new Relay(place, this::topics, x -> { }, yes -> {
                if (yes) up.countDown();
            });
            boolean works = false;
            try {
                works = up.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                // Then it does not.
            }
            r.close();
            if (works) hearth.move(place);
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

    /** Opens, reopens or closes Bluetooth, whatever the moment calls for. */
    void openBlue() {
        sender.execute(() -> {
            Blue old = blue;
            boolean wanted = Build.VERSION.SDK_INT >= 29 && reach.blue(mode(), SystemClock.elapsedRealtime(), bridge());
            if (!wanted) blocked = false;
            List<java.util.UUID> names = new ArrayList<>();
            for (Keys k : hearth.ring()) names.add(k.beacon(Math.max(Keys.today(), k.day)));
            if (old == null ? !wanted : wanted && old.open() && old.names.equals(names)) return;
            blue = null;
            if (old != null) old.close();
            blocked = false;
            if (wanted) try {
                blue = new Blue(this, names, this::hear, () -> {
                    hearth.hello(); // a phone came or went: compare messages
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
        for (Tribe.Person p : hearth.others()) if ((roads(p.device) & (Roads.BLUE | Roads.NET)) == Roads.BLUE) return true;
        return false;
    }

    /** Is there anybody whom Bluetooth might bring closer? */
    private boolean apart() {
        if (hearth.me != 0) for (Tribe.Person p : hearth.others()) if ((roads(p.device) & (Roads.BLUE | Roads.WIFI)) == 0) return true;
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

    @Override
    public boolean near(long device) {
        if (roads.near(device, now())) return true;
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
            work.postDelayed(hearth::hello, 1000); // whoever is there will want to know
        });
    }

    /** Android says nothing when this phone becomes a hotspot: its own network stays as it was. So we look, while somebody is looking at us. */
    private final Runnable lookout = new Runnable() {
        @Override
        public void run() {
            main.removeCallbacks(this);
            if (on != Radio.this) return;
            refreshLan();
            if (screen && (near() || blueCount() > 0)) work.post(hearth::here);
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
        return roads.of(device, now()) & (blueCount() > 0 ? ~0 : ~Roads.BLUE);
    }

    boolean near() {
        Lan l = lan;
        return l != null && l.open();
    }

    private volatile int topicsDay = Keys.today();

    private List<String> topics() {
        List<String> t = new ArrayList<>();
        topicsDay = Keys.today();
        for (int d = topicsDay - 1; d <= topicsDay + 1; d++) for (Keys k : hearth.ring()) if (d >= k.day) t.add(k.topic(d));
        Keys now = hearth.ring().get(0);
        for (byte[] m : follows) t.add(now.topic(Math.max(topicsDay, now.day), m));
        return t;
    }

    // ---------------------------------------------------------------- talking

    /** Talks to some people, or to everybody if none is named, for as long as the button is held. It also opens our ears. */
    void talk(boolean yes, Set<Integer> to) {
        if (yes && hearth.me == 0) return;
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

    @Override
    public long now() {
        return System.currentTimeMillis();
    }

    @Override
    public void later(Runnable r, long ms) {
        work.postDelayed(() -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                android.util.Log.w("lumbre", "work", e); // better one thing undone than the whole radio gone
            }
        }, ms);
    }

    @Override
    public void keys() {
        sender.execute(() -> {
            each(Relay::reconnect); // to listen at the new meeting points
        });
        openBlue();
    }

    @Override
    public void send(Packet p, byte[] stream, int seq, Keys k) {
        refreshLan();
        if (p.time / Keys.DAY < k.day) return; // this phone's clock is wrong
        sender.execute(() -> {
            byte[] sealed = k.seal(p, stream, seq);
            int day = (int) (p.time / Keys.DAY);
            Lan l = lan;
            Blue b = blue;
            if (p.big() && !p.near) { // photos and videos take one road only
                each(r -> r.send(k.topic(day, p.voice), sealed));
                return;
            }
            if (l != null) l.send(sealed);
            if (b != null) b.send(sealed, null);
            if (!p.big() && p.type != Packet.HERE) each(r -> r.send(k.topic(day), sealed));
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
        List<Keys> ring = hearth.ring();
        synchronized (gate) {
            if (on != this) return;
            for (Keys k : ring) if ((p = (key = k).open(sealed, now())) != null) break;
            if (p == null || p.member == hearth.peers.me) return;
            Blue b = blue;
            if (b != null && b.prove(from)) changed();
            boolean far = from instanceof Relay;
            if (p.type == Packet.HERE) {
                if (!far && gate.fresh(p.stream, p.seq, now()) && roads.here(p.member, now())) changed();
                return;
            }
            // Versions up to 1.29 do not say it. But nobody else has the key of a door, so nobody has passed this on.
            if (!far && key.epoch == 0 && roads.here(p.member, now())) changed();
            int road = far ? Roads.NET : from == lan ? Roads.WIFI : Roads.BLUE; // counts even if another road was quicker
            if (!p.big() && p.type != Packet.BYE && roads.heard(p.member, road, now())) changed();
            if (!gate.fresh(p.stream, p.seq, now())) return;
            wake.acquire(3000);
            passOn(sealed, p, key, from);
        }
        if (p.day == Keys.today()) hearth.advance(p.day);
        hearth.hear(p, key);
    }

    /** Every phone is a bridge: from the internet to Bluetooth, from Bluetooth to more Bluetooth, and back. */
    private void passOn(byte[] sealed, Packet p, Keys key, Object from) {
        Blue b = blue;
        if (b != null && !(p.big() && from instanceof Relay)) b.send(sealed, from);
        if (!p.offline || p.big() || from instanceof Relay) return;
        sender.execute(() -> {
            Lan l = lan;
            if (l != null && from != l) l.send(sealed);
            each(r -> r.send(key.topic(p.day), sealed));
        });
    }

    // ---------------------------------------------------------------- what Hearth tells us

    private final List<byte[]> follows = new java.util.concurrent.CopyOnWriteArrayList<>();

    @Override
    public boolean roomy() {
        return linked && !getSystemService(ConnectivityManager.class).isActiveNetworkMetered();
    }

    @Override
    public void follow(byte[] media, boolean yes) {
        follows.removeIf(m -> java.util.Arrays.equals(m, media));
        if (yes) follows.add(media);
        Keys k = hearth.ring().get(0);
        sender.execute(() -> each(r -> r.follow(k.topic(Math.max(Keys.today(), k.day), media), yes)));
    }

    @Override
    public void arrived(Item i) {
        if (!i.fresh) return;
        if (i.kind != Item.VOICE) {
            if (!screen) announce(i);
        } else if (now() - i.time < FRESH) ear(i);
    }

    @Override
    public void piece(Item i, int n, byte[] audio) {
        if (i.author == hearth.me || now() - i.time > FRESH + 60_000) return; // an old recording being completed
        Ear e;
        synchronized (ears) {
            e = ears.get(i.id);
        }
        if (e == null) return;
        active = SystemClock.elapsedRealtime();
        e.offer(n, audio);
    }

    @Override
    public void over(Item i) {
        synchronized (ears) {
            Ear e = ears.get(i.id);
            if (e != null) e.over(i.length);
        }
    }

    /** Somebody opens the channel to us. */
    private void ear(Item i) {
        rest(); // the pulse may be late: a voice after a long silence must not burst out
        Ear e = new Ear(i);
        synchronized (ears) {
            ears.values().removeIf(x -> x.age() > FRESH);
            if (ears.size() > 15) return;
            ears.put(i.id, e);
        }
        air = e;
        last = i;
        active = SystemClock.elapsedRealtime();
        if (listening) play(e);
        else if (!screen) ring(i);
        changed();
    }

    @Override
    public void news(int what, Tribe.Person p) {
        if (what == Hearth.JOINED || what == Hearth.MOVED) {
            entered = p.name;
            entries++;
        }
        if (what == Hearth.WELCOME) Vault.prefs(this).edit().putString("name", p.name).putInt("animal", p.animal).apply();
        int text = what == Hearth.JOINED ? R.string.joined : what == Hearth.MOVED ? R.string.moved
                : what == Hearth.KNOCK ? R.string.knock : what == Hearth.APPROVED ? R.string.up_news : what == Hearth.REPLACED ? R.string.replaced : what == Hearth.EXPELLED ? R.string.expelled : 0;
        if (text != 0 && !screen) tell(what == Hearth.APPROVED ? 5 : 8, "notes", getString(R.string.app_name), getString(text, p.name), what == Hearth.APPROVED ? "update" : "open");
        changed();
    }

    String called(int person) {
        Tribe.Person p = hearth.tribe.get(person);
        return p == null || p.name.isEmpty() ? "?" : hearth.unproven(person) ? getString(R.string.maybe, p.name) : p.name;
    }

    private long announced, ringing; // what the notifications on the screen are about

    @Override
    public void removed(Item i) {
        synchronized (ears) { ears.remove(i.id); }
        if (last == i) last = null;
        if (air != null && air.item == i) air = null;
        Pictures.SMALL.remove(i.id);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (i.kind == Item.OUTING) nm.cancel(String.valueOf(i.id), 9);
        if (announced == i.id) nm.cancel(2);
        if (ringing == i.id) nm.cancel(3);
    }

    /** Words meant only for some never show outside the app. */
    private void announce(Item i) {
        announced = i.id;
        tell(2, "notes", called(i.author), !i.family ? getString(R.string.private_note) : i.kind == Item.PHOTO ? getString(R.string.photo) : i.kind == Item.VIDEO ? getString(R.string.video)
                : i.kind == Item.OUTING ? getString(R.string.outing_to, i.text) : i.text, "notes " + i.circle());
    }

    private void tell(int id, String channel, String title, String text, String action) {
        getSystemService(NotificationManager.class).notify(id, new Notification.Builder(this, channel).setSmallIcon(R.drawable.fire)
                .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
                .setContentIntent(screen(10 + id, action)).build());
    }

    /** Somebody speaks while we rest. */
    private void ring(Item i) {
        ringing = i.id;
        getSystemService(NotificationManager.class).notify(3, new Notification.Builder(this, "air")
                .setSmallIcon(R.drawable.fire).setContentTitle(getString(i.family ? R.string.speaks : R.string.speaks_private, called(i.author)))
                .setContentText(getString(R.string.tap_listen)).setAutoCancel(true).setOnlyAlertOnce(true).setTimeoutAfter(FRESH)
                .setContentIntent(screen(6, "listen")).addAction(action(getString(R.string.listen), service(4, "listen"))).build());
    }

    // ---------------------------------------------------------------- listening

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
            for (Ear e : waiting) if (!e.queued && e.age() < FRESH) play(e);
        }
        if (listening != yes) {
            listening = hearth.ears = yes;
            foreground();
            work.post(hearth::hello); // the others see an ear above us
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
        if (speaking != null || recording) return;
        hush = false;
        Ear e = new Ear(i);
        speaker.execute(() -> {
            for (int n = 0; n < i.length; n++) {
                byte[] audio = hearth.sound(i, n);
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
        if (last != null) play(last);
    }

    // ---------------------------------------------------------------- guarding the updates

    /** Once a day, the phone of an admin looks for changes in the code and reports every one of them. */
    private void watch() {
        SharedPreferences p = Vault.prefs(this);
        long now = System.currentTimeMillis();
        if (!hearth.admin() || !linked || Math.abs(now - p.getLong("looked", 0)) < Keys.DAY) return;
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

    @Override
    public void changed() {
        if (telling.getAndSet(true)) return; // many changes at once are painted once
        main.post(() -> {
            telling.set(false);
            Runnable w = watcher;
            if (w != null) w.run();
        });
    }
}
