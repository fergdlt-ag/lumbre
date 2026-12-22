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
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** The radio itself. Runs while the family is listening, with or without the screen. */
public final class Radio extends Service {
    static final class Member {
        long id, seen;
        int animal;
        String name;

        boolean awake() {
            return System.currentTimeMillis() - seen < 30 * 60_000;
        }
    }

    private static final long BEAT = 4 * 60_000;

    static volatile Radio on;           // the running radio, or null
    static volatile Runnable watcher;   // the screen, told on the main thread when something changes
    static volatile boolean screen;     // is the app on the screen?

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService sender = worker();  // all network writing
    private final ExecutorService speaker = worker(); // one voice at a time
    private final Map<Long, Member> members = new LinkedHashMap<>();
    private final Map<String, Ear> ears = new HashMap<>();
    private final Gate gate = new Gate();
    private volatile Keys keys;
    private final ExecutorService disk = worker();
    private final Notes notes = new Notes();
    private volatile Lan lan;
    private volatile Blue blue;
    private volatile Relay relay;
    private Network network;
    private PowerManager.WakeLock wake;
    private WifiManager.MulticastLock nearby;
    private ConnectivityManager.NetworkCallback networks;
    private long me;
    private int beats;

    volatile boolean linked, held, recording;
    volatile int unread;
    volatile Ear speaking, last;

    // ---------------------------------------------------------------- life

    static void start(Context c) {
        c.startForegroundService(new Intent(c, Radio.class));
    }

    @Override
    public void onCreate() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("on", getString(R.string.listening), NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("notes", getString(R.string.messages), NotificationManager.IMPORTANCE_HIGH));
        int fixed = PendingIntent.FLAG_IMMUTABLE;
        Notification n = new Notification.Builder(this, "on").setSmallIcon(R.drawable.flame)
                .setContentTitle(getString(R.string.listening)).setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), fixed))
                .addAction(new Notification.Action.Builder(null, getString(R.string.stop),
                        PendingIntent.getService(this, 1, new Intent(this, Radio.class).setAction("stop"), fixed)).build())
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    | ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(1, n);
        } catch (RuntimeException e) { // Android would not let us restart from the background
            stopSelf();
            return;
        }
        keys = Vault.load(this);
        if (keys == null) {
            stopSelf();
            return;
        }
        SharedPreferences p = Vault.prefs(this);
        me = p.getLong("me", 0);
        if (me == 0) p.edit().putLong("me", me = Keys.RANDOM.nextLong() | 1).apply();
        remember(p.getString("members", ""));
        notes.fromBytes(Vault.loadNotes(this));

        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lumbre:voice");
        wake.setReferenceCounted(false);
        nearby = getApplicationContext().getSystemService(WifiManager.class).createMulticastLock("lumbre");
        nearby.setReferenceCounted(false);
        on = this;
        relay = new Relay(keys.relay, this::topics, x -> hear(x, relay), up -> {
            linked = up;
            if (up) say(Packet.HELLO);
            changed();
        });
        networks = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network n) {
                if (network != null && !network.equals(n)) sender.execute(relay::reconnect); // Wi-Fi to mobile, or back
                else if (!linked) sender.execute(relay::beat);
                network = n;
                openLan();
            }
        };
        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(networks, main);
        if (screen) visible(true);
        else beat();
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? null : i.getAction();
        if ("stop".equals(a)) stop();
        else if ("beat".equals(a) && on == this) beat();
        return keys == null ? START_NOT_STICKY : START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (on != this) return;
        on = null;
        held = false;
        getSystemService(AlarmManager.class).cancel(beatIntent());
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(networks);
        Relay r = relay;
        sender.execute(() -> {
            r.close();
            if (lan != null) lan.close();
            if (blue != null) blue.close();
        });
        disk.shutdown();
        sender.shutdown();
        speaker.shutdownNow();
        nearby.release();
        changed();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    void stop() {
        if (on == this) say(Packet.BYE);
        stopSelf();
    }

    // ---------------------------------------------------------------- staying reachable

    /** A light pulse every few minutes. Between pulses the phone is free to sleep. */
    private void beat() {
        wake.acquire(3000);
        sender.execute(Keys.today() == topicsDay ? relay::beat : relay::reconnect); // new day, new meeting point
        openBlue();
        if (beats++ % 3 == 0) say(Packet.HELLO);
        getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + BEAT, beatIntent());
    }

    private PendingIntent beatIntent() {
        return PendingIntent.getService(this, 2, new Intent(this, Radio.class).setAction("beat"), PendingIntent.FLAG_IMMUTABLE);
    }

    /** Called when the screen shows or hides the app. */
    void visible(boolean yes) {
        if (!yes) {
            nearby.release(); // listening for Wi-Fi multicast costs battery
            return;
        }
        nearby.acquire();
        openLan();
        beats = 0;
        beat();
        main.postDelayed(() -> { // a dead line shows up as an unanswered pulse
            if (on == this) sender.execute(relay::beat);
        }, 5000);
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
            boolean wanted = Vault.prefs(this).getBoolean("blue", false);
            if (old != null && wanted && old.open() && old.day == Keys.today()) return;
            blue = null;
            if (old != null) old.close();
            int day = Math.max(Keys.today(), keys.day);
            if (wanted && Build.VERSION.SDK_INT >= 29) try {
                blue = new Blue(this, keys.beacon(day), day, this::hear, () -> {
                    say(Packet.HELLO); // a phone came or went: compare messages
                    changed();
                });
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("lumbre", "bluetooth", e); // off, or not allowed. The next beat tries again
            }
            changed();
        });
    }

    boolean blueOn() {
        return blue != null;
    }

    int blueCount() {
        Blue b = blue;
        return b == null ? 0 : b.count();
    }

    boolean near() {
        Lan l = lan;
        return l != null && l.open();
    }

    private volatile int topicsDay = Keys.today();

    private List<String> topics() {
        List<String> t = new ArrayList<>();
        topicsDay = Keys.today();
        for (int d = topicsDay - 1; d <= topicsDay + 1; d++) if (d >= keys.day) t.add(keys.topic(d));
        return t;
    }

    // ---------------------------------------------------------------- talking

    void talk(boolean yes) {
        held = yes;
        if (!yes || recording) return;
        recording = true;
        new Thread(() -> {
            while (held) { // again, if the button was pressed anew while the last words were going out
                byte[] stream = Keys.random(16);
                int[] seq = {0};
                long limit = SystemClock.elapsedRealtime() + 60_000;
                try {
                    Voice.record(() -> held && SystemClock.elapsedRealtime() < limit, chunk -> send(Packet.TALK, chunk, stream, seq[0]++));
                    if (SystemClock.elapsedRealtime() >= limit) held = false;
                } catch (IOException | RuntimeException e) {
                    android.util.Log.w("lumbre", "microphone", e);
                    held = false;
                }
                send(Packet.OVER, null, stream, seq[0]);
            }
            recording = false;
            changed();
        }, "mic").start();
        changed();
    }

    private void say(int type) {
        send(type, null, Keys.random(16), 0);
    }

    private void send(int type, byte[] audio, byte[] stream, int seq) {
        SharedPreferences prefs = Vault.prefs(this);
        Packet p = new Packet();
        p.type = type;
        p.time = System.currentTimeMillis();
        p.member = me;
        p.animal = prefs.getInt("animal", 0);
        p.name = prefs.getString("name", "");
        p.offline = !linked;
        if (audio != null) p.audio = audio;
        else if (type == Packet.HELLO) p.audio = notes.list(p.time);
        Keys k = keys;
        if (p.time / Keys.DAY < k.day) return; // this phone's clock is wrong
        sender.execute(() -> {
            byte[] sealed = k.seal(p, stream, seq);
            Lan l = lan;
            if (l != null) l.send(sealed);
            Blue b = blue;
            if (b != null) b.send(sealed, null);
            Relay r = relay;
            if (r != null) r.send(k.topic((int) (p.time / Keys.DAY)), sealed);
        });
    }

    // ---------------------------------------------------------------- hearing

    private synchronized void hear(byte[] sealed, Object from) {
        if (on != this) return;
        long now = System.currentTimeMillis();
        Packet p = keys.open(sealed, now);
        if (p == null || p.member == me || !gate.fresh(p.stream, p.seq, now)) return;
        wake.acquire(3000);
        passOn(sealed, p, from);

        Member m = members.get(p.member);
        boolean news = m == null || !m.awake() || m.animal != p.animal || !m.name.equals(p.name);
        boolean reply = p.type == Packet.HELLO && (m == null || now - m.seen > 30_000);
        if (m == null) members.put(p.member, m = new Member());
        m.id = p.member;
        m.animal = p.animal;
        m.name = p.name;
        m.seen = p.type == Packet.BYE ? 0 : now;
        if (reply) say(Packet.HELLO);
        if (p.type == Packet.HELLO) share(p, now);
        if (p.type == Packet.NOTE) keep(Note.unpack(p.audio), now);
        if (news || p.type == Packet.BYE) {
            StringBuilder s = new StringBuilder();
            for (Member x : members.values()) s.append(x.id).append('|').append(x.animal).append('|').append(x.name).append('\n');
            Vault.prefs(this).edit().putString("members", s.toString()).apply();
            changed();
        }

        // Another phone agrees on today's date, so older keys can go for good.
        if (p.day == Keys.today() && keys.day < p.day - 1) Vault.save(this, keys = keys.from(p.day - 1));

        String id = Arrays.toString(p.stream);
        Ear ear = ears.get(id);
        if (p.type == Packet.TALK) {
            if (ear == null) {
                if (ears.size() > 15) return;
                ears.put(id, ear = new Ear(p.member));
                listen(id, ear);
            }
            ear.offer(p.seq, p.audio);
        } else if (p.type == Packet.OVER && ear != null) ear.over(p.seq);
    }

    /** Every phone is a bridge: from the internet to Bluetooth, from Bluetooth to more Bluetooth, and back. */
    private void passOn(byte[] sealed, Packet p, Object from) {
        Blue b = blue;
        if (b != null) b.send(sealed, from);
        if (!p.offline || from == relay) return;
        sender.execute(() -> {
            Lan l = lan;
            if (l != null && from != l) l.send(sealed);
            relay.send(keys.topic(p.day), sealed);
        });
    }

    // ---------------------------------------------------------------- writing

    void write(String text) {
        long now = System.currentTimeMillis();
        SharedPreferences prefs = Vault.prefs(this);
        for (String piece : Note.split(text)) {
            Note n = new Note();
            n.id = Keys.RANDOM.nextLong();
            n.author = me;
            n.time = now++;
            n.animal = prefs.getInt("animal", 0);
            n.name = prefs.getString("name", "");
            n.text = piece;
            notes.add(n, now);
            send(Packet.NOTE, n.pack(), Keys.random(16), 0);
        }
        store();
        changed();
    }

    /** A hello tells us what that phone has. Hand over the rest, unless another phone is quicker. */
    private void share(Packet p, long now) {
        if (notes.reached(p.audio, p.member)) {
            store();
            changed();
        }
        List<Note> lacks = notes.missing(p.audio, now);
        if (!lacks.isEmpty()) main.postDelayed(() -> {
            for (Note n : lacks) if (n.heard < now) {
                n.heard = System.currentTimeMillis();
                send(Packet.NOTE, n.pack(), Keys.random(16), 0);
            }
        }, 200 + Keys.RANDOM.nextInt(1500));
    }

    private void keep(Note n, long now) {
        if (!notes.add(n, now)) return;
        store();
        if (n.author != me) {
            unread++;
            if (!screen) announce(n);
        }
        if (!answering) { // one hello says "got it" for everything that just arrived
            answering = true;
            main.postDelayed(() -> {
                answering = false;
                say(Packet.HELLO);
            }, 500 + Keys.RANDOM.nextInt(1500));
        }
        changed();
    }

    private volatile boolean answering;

    private void announce(Note n) {
        getSystemService(NotificationManager.class).notify(2, new Notification.Builder(this, "notes")
                .setSmallIcon(R.drawable.flame).setContentTitle(n.name).setContentText(n.text).setAutoCancel(true)
                .setStyle(new Notification.BigTextStyle().bigText(n.text))
                .setContentIntent(PendingIntent.getActivity(this, 3, new Intent(this, MainActivity.class).setAction("notes"), PendingIntent.FLAG_IMMUTABLE))
                .build());
    }

    private void store() {
        disk.execute(() -> {
            if (Vault.load(this) != null) Vault.saveNotes(this, notes.toBytes());
        });
    }

    List<Note> notes() {
        return notes.all();
    }

    boolean mine(Note n) {
        return n.author == me;
    }

    // ---------------------------------------------------------------- listening

    /** Queues a message. If two people speak at once, the second plays right after the first. */
    private void listen(String id, Ear ear) {
        speaker.execute(() -> {
            try {
                while (recording) Thread.sleep(50);
                wake.acquire(90_000);
                speaking = ear;
                changed();
                Voice.play(ear, () -> recording);
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("lumbre", "loudspeaker", e);
            } catch (InterruptedException e) {
                return;
            } finally {
                speaking = null;
                last = ear;
                if (id != null) forget(id);
                wake.acquire(1000);
                changed();
            }
        });
    }

    private synchronized void forget(String id) {
        ears.remove(id);
    }

    /** Plays the last message again. It lives in memory only and is never written down. */
    void replay() {
        Ear e = last;
        if (e == null || speaking != null) return;
        e.rewind();
        listen(null, e);
    }

    // ---------------------------------------------------------------- the family

    synchronized List<Member> family() {
        return new ArrayList<>(members.values());
    }

    synchronized Member member(long id) {
        return members.get(id);
    }

    byte[] invitation() {
        return keys.from(Keys.today()).toBytes(); // recordings of earlier days stay closed to a newcomer
    }

    void renamed() {
        say(Packet.HELLO);
        changed();
    }

    private void remember(String saved) {
        for (String line : saved.split("\n")) {
            String[] f = line.split("\\|", 3);
            if (f.length < 3) continue;
            Member m = new Member();
            m.id = Long.parseLong(f[0]);
            m.animal = Integer.parseInt(f[1]);
            m.name = f[2];
            members.put(m.id, m);
        }
    }

    /** One background thread that quietly ignores work after it has been shut down. */
    private static ExecutorService worker() {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), new ThreadPoolExecutor.DiscardPolicy());
    }

    private void changed() {
        main.post(() -> {
            Runnable w = watcher;
            if (w != null) w.run();
        });
    }
}
