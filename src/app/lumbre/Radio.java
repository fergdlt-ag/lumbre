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
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * The radio itself. At rest it only waits: it tells you when somebody speaks or writes, and stays silent.
 * It plays voices once you choose to listen, and goes back to rest after ten quiet minutes.
 */
public final class Radio extends Service {
    static final class Member {
        long id, seen;
        int animal;
        String name;

        boolean awake() {
            return System.currentTimeMillis() - seen < 30 * 60_000;
        }
    }

    private static final long BEAT = 4 * 60_000, QUIET = 10 * 60_000, FRESH = 2 * 60_000;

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
    private final Map<Long, Integer> unread = new HashMap<>();
    private final Set<Long> greeting = new HashSet<>();
    private Peers peers;
    private long me;
    private int beats;
    private volatile long active;       // when somebody last used the channel
    private volatile boolean hush;      // stop the voice that is playing

    volatile boolean linked, held, recording, listening;
    volatile long target;               // whom we are talking to, 0 for everybody
    volatile Ear speaking, last, air;   // playing now, latest, and coming in now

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
        peers = new Peers(Vault.loadFile(this, "peers"));
        me = peers.me;
        remember(p.getString("members", ""));
        notes.fromBytes(Vault.loadFile(this, "notes"));
        store();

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
        else if ("listen".equals(a) && on == this) listen(true);
        else if ("rest".equals(a) && on == this) listen(false);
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
        Vault.prefs(this).edit().putBoolean("off", true).apply();
        if (on == this) say(Packet.BYE);
        stopSelf();
    }

    private PendingIntent service(int code, String action) {
        return PendingIntent.getService(this, code, new Intent(this, Radio.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent screen(int code, String action) {
        return PendingIntent.getActivity(this, code, new Intent(this, MainActivity.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
    }

    private static Notification.Action action(String text, PendingIntent does) {
        return new Notification.Action.Builder(null, text, does).build();
    }

    /** The small permanent notice that lets Android keep us alive. False if Android refuses. */
    private boolean foreground() {
        Notification n = new Notification.Builder(this, "on").setSmallIcon(R.drawable.bear).setOngoing(true)
                .setContentTitle(getString(listening ? R.string.listening : R.string.resting))
                .setContentIntent(screen(0, "open"))
                .addAction(listening ? action(getString(R.string.rest), service(5, "rest")) : action(getString(R.string.listen), service(4, "listen")))
                .addAction(action(getString(R.string.stop), service(1, "stop"))).build();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    | (listening ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK : 0));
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
        sender.execute(Keys.today() == topicsDay ? relay::beat : relay::reconnect); // new day, new meeting point
        openBlue();
        watch();
        if (beats++ % 3 == 0) say(Packet.HELLO);
        if (listening && !recording && SystemClock.elapsedRealtime() - active > QUIET) listen(false);
        getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + BEAT, beatIntent());
    }

    private PendingIntent beatIntent() {
        return service(2, "beat");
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

    /** Talks to everybody (0) or to one person, for as long as the button is held. Talking also opens our ears. */
    void talk(boolean yes, long to) {
        if (yes && to != 0 && !peers.ready(to)) return;
        held = yes;
        if (!yes || recording) return;
        recording = true;
        target = to;
        listen(true);
        new Thread(() -> {
            while (held) { // again, if the button was pressed anew while the last words were going out
                byte[] stream = Keys.random(16);
                int[] seq = {0};
                long limit = SystemClock.elapsedRealtime() + 60_000;
                try {
                    Voice.record(() -> held && SystemClock.elapsedRealtime() < limit, chunk -> send(Packet.TALK, chunk, stream, seq[0]++, to));
                    if (SystemClock.elapsedRealtime() >= limit) held = false;
                } catch (IOException | RuntimeException e) {
                    android.util.Log.w("lumbre", "microphone", e);
                    held = false;
                }
                send(Packet.OVER, null, stream, seq[0], to);
            }
            active = SystemClock.elapsedRealtime();
            recording = false;
            changed();
        }, "mic").start();
        changed();
    }

    private void say(int type) {
        send(type, null, Keys.random(16), 0, 0);
    }

    private void send(int type, byte[] audio, byte[] stream, int seq, long to) {
        SharedPreferences prefs = Vault.prefs(this);
        Packet p = new Packet();
        p.type = type;
        p.time = System.currentTimeMillis();
        p.member = me;
        p.animal = prefs.getInt("animal", 0);
        p.name = prefs.getString("name", "");
        p.offline = !linked;
        p.to = to;
        if (type == Packet.TALK && to != 0) { // sealed for that person, inside the family's own seal
            byte[] own = peers.crypt(true, to, about(me, stream, seq), audio);
            p.audio = Arrays.copyOf(own, Packet.CHUNK);
            p.tag = Arrays.copyOfRange(own, Packet.CHUNK, own.length);
        } else if (audio != null) p.audio = audio;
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

    /** Names one tenth of a second of private speech, for its own key. */
    private static byte[] about(long from, byte[] stream, int seq) {
        return ByteBuffer.allocate(29).put((byte) 'v').putLong(from).put(stream).putInt(seq).array();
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
        if (p.type == Packet.HELLO) greet(p.member, peers.ask(p.member));
        if (p.type == Packet.HELLO) handApproval(p.member, now);
        if (p.type == Packet.KEY) greet(p.member, peers.hear(p.audio, now));
        if (p.type == Packet.NOTE) keep(Note.unpack(p.audio), now);
        if (news || p.type == Packet.BYE) {
            StringBuilder s = new StringBuilder();
            for (Member x : members.values()) s.append(x.id).append('|').append(x.animal).append('|').append(x.name).append('\n');
            Vault.prefs(this).edit().putString("members", s.toString()).apply();
            changed();
        }

        // Another phone agrees on today's date, so older keys can go for good.
        if (p.day == Keys.today() && keys.day < p.day - 1) Vault.save(this, keys = keys.from(p.day - 1));

        if (p.to != 0 && p.to != me) return; // private, for somebody else: we could not open it anyway
        String id = Arrays.toString(p.stream);
        Ear ear = ears.get(id);
        if (p.type == Packet.TALK) {
            byte[] audio = p.audio;
            if (p.to == me) {
                audio = Arrays.copyOf(audio, Packet.CHUNK + Packet.TAG);
                System.arraycopy(p.tag, 0, audio, Packet.CHUNK, Packet.TAG);
                audio = peers.crypt(false, p.member, about(p.member, p.stream, p.seq), audio);
                if (audio == null) return;
            }
            active = SystemClock.elapsedRealtime();
            if (ear == null) {
                ears.values().removeIf(e -> e.age() > FRESH);
                if (ears.size() > 15) return;
                ears.put(id, air = ear = new Ear(p.member, p.to));
                if (listening) play(id, ear);
                else {
                    last = ear;
                    if (!screen) ring(ear, p.name);
                }
                changed();
            }
            ear.offer(p.seq, audio);
        } else if (p.type == Packet.OVER && ear != null) {
            ear.over(p.seq);
            changed();
        }
    }

    /** Exchanges the keys for private talk. Asks again for a while, since pieces can get lost. */
    private void greet(long id, List<byte[]> pieces) {
        for (byte[] x : pieces) send(Packet.KEY, x, Keys.random(16), 0, 0);
        byte[] news = peers.changes();
        if (news != null) {
            disk.execute(() -> Vault.saveFile(this, "peers", news));
            changed();
        }
        if (!peers.ask(id).isEmpty() && greeting.add(id)) main.postDelayed(() -> greetAgain(id, 8), 3000);
    }

    private synchronized void greetAgain(long id, int left) {
        List<byte[]> ask = peers.ask(id);
        if (ask.isEmpty() || left == 0 || on != this) {
            greeting.remove(id);
            return;
        }
        send(Packet.KEY, ask.get(0), Keys.random(16), 0, 0);
        main.postDelayed(() -> greetAgain(id, left - 1), 3000);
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

    /** Writes to everybody (0) or to one person. */
    void write(String text, long to) {
        long now = System.currentTimeMillis();
        SharedPreferences prefs = Vault.prefs(this);
        for (String piece : Note.split(text, to == 0 ? Note.TEXT : Note.PRIVATE)) {
            Note n = new Note();
            n.id = Keys.RANDOM.nextLong();
            n.author = me;
            n.to = to;
            n.time = now++;
            n.animal = prefs.getInt("animal", 0);
            n.name = prefs.getString("name", "");
            n.text = piece;
            if (to != 0) n.sealed = peers.crypt(true, to, n.about(), Arrays.copyOf(piece.getBytes(UTF_8), Note.PRIVATE));
            if (to != 0 && n.sealed == null) return;
            notes.add(n, now);
            send(Packet.NOTE, n.pack(), Keys.random(16), 0, 0);
        }
        store();
        changed();
    }

    /** The words of a message, or null if we hold no key for it yet. */
    String text(Note n) {
        if (n.to == 0 || !n.text.isEmpty()) return n.text;
        byte[] open = n.author != me && n.to != me ? null : peers.crypt(false, n.author == me ? n.to : n.author, n.about(), n.sealed);
        return open == null ? null : (n.text = Note.clean(open));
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
                send(Packet.NOTE, n.pack(), Keys.random(16), 0, 0);
            }
        }, 200 + Keys.RANDOM.nextInt(1500));
    }

    private void keep(Note n, long now) {
        if (!notes.add(n, now)) return;
        store();
        if (n.author != me && (n.to == 0 || n.to == me)) {
            unread.merge(n.to == 0 ? 0 : n.author, 1, Integer::sum);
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

    /** A private message never shows its words outside the app. */
    private void announce(Note n) {
        String text = n.to == 0 ? n.text : getString(approval(n) == null ? R.string.private_note : R.string.up_news);
        getSystemService(NotificationManager.class).notify(2, new Notification.Builder(this, "notes")
                .setSmallIcon(R.drawable.bear).setContentTitle(n.name).setContentText(text).setAutoCancel(true)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(screen(3, "notes " + (n.to == 0 ? 0 : n.author))).build());
    }

    /** Somebody opened the channel while we rest. The voice waits two minutes for you, in memory. */
    private void ring(Ear e, String name) {
        getSystemService(NotificationManager.class).notify(3, new Notification.Builder(this, "air")
                .setSmallIcon(R.drawable.bear).setContentTitle(getString(e.to == 0 ? R.string.speaks : R.string.speaks_private, name))
                .setContentText(getString(R.string.tap_listen)).setAutoCancel(true).setOnlyAlertOnce(true).setTimeoutAfter(FRESH)
                .setContentIntent(screen(6, "listen")).addAction(action(getString(R.string.listen), service(4, "listen"))).build());
    }

    private void store() {
        disk.execute(() -> {
            byte[] known = peers.changes();
            if (Vault.load(this) == null) return;
            if (known != null) Vault.saveFile(this, "peers", known);
            Vault.saveFile(this, "notes", notes.toBytes());
        });
    }

    /** One conversation: everybody's (0), or the one with a single person. */
    List<Note> notes(long who) {
        List<Note> out = new ArrayList<>();
        for (Note n : notes.all()) if (who == 0 ? n.to == 0 : n.author == who && n.to == me || n.author == me && n.to == who) out.add(n);
        return out;
    }

    synchronized int unread(long who) {
        return unread.getOrDefault(who, 0);
    }

    synchronized int unread() {
        int sum = 0;
        for (int n : unread.values()) sum += n;
        return sum;
    }

    synchronized void read(long who) {
        unread.remove(who);
    }

    /** Can we speak in private with this person yet? */
    boolean ready(long who) {
        return peers.ready(who);
    }

    String code(long who) {
        return peers.code(who);
    }

    boolean mine(Note n) {
        return n.author == me;
    }

    // ---------------------------------------------------------------- listening

    /** Opens our ears, and plays what was said in the last two minutes. Or closes them, at once. */
    synchronized void listen(boolean yes) {
        active = SystemClock.elapsedRealtime();
        hush = !yes;
        if (yes) {
            getSystemService(NotificationManager.class).cancel(3);
            for (Map.Entry<String, Ear> e : ears.entrySet())
                if (!e.getValue().queued && e.getValue().age() < FRESH) play(e.getKey(), e.getValue());
        }
        if (listening != yes) {
            listening = yes;
            foreground();
        }
        changed();
    }

    /** The person speaking at this moment, heard or not. */
    Ear air() {
        Ear e = air;
        return e != null && e.live() ? e : null;
    }

    /** Queues a voice. If two people speak at once, the second plays right after the first. */
    private void play(String id, Ear ear) {
        ear.queued = true;
        speaker.execute(() -> {
            try {
                while (recording) Thread.sleep(50);
                if (hush) return;
                wake.acquire(90_000);
                speaking = ear;
                changed();
                Voice.play(ear, () -> recording, () -> hush);
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("lumbre", "loudspeaker", e);
            } catch (InterruptedException e) {
                return;
            } finally {
                speaking = null;
                last = ear;
                active = SystemClock.elapsedRealtime();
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
        hush = false;
        e.rewind();
        play(null, e);
    }

    // ---------------------------------------------------------------- guarding the updates

    /** Is this the phone that lit the fire? */
    boolean guardian() {
        return keys.guardian == me;
    }

    /** An approval counts only if it reached us under the guardian's own private key. */
    private Approval approval(Note n) {
        return n.author == keys.guardian && n.to != 0 ? Approval.parse(text(n)) : null;
    }

    /** The newest approved version, if it is newer than ours. */
    Approval pending(int installed) {
        Approval best = null;
        if (!guardian()) for (Note n : notes(keys.guardian)) {
            Approval a = approval(n);
            if (a != null && a.version > (best == null ? installed : best.version)) best = a;
        }
        return best;
    }

    /** Tells the whole family that this exact file is good. */
    void approve(Approval a) {
        if (!guardian()) return;
        Vault.prefs(this).edit().putString("approved", a.toString()).apply();
        for (Member m : family()) handApproval(m.id, System.currentTimeMillis());
    }

    /** Members who were away, or joined later, get the approval when they show up. */
    private void handApproval(long who, long now) {
        String a = Vault.prefs(this).getString("approved", "");
        if (a.isEmpty() || !guardian() || !peers.ready(who)) return;
        for (Note n : notes(who)) if (n.author == me && a.equals(text(n)) && (n.reached.contains(who) || n.time > now - Notes.SHARE)) return;
        write(a, who);
    }

    /** Once a day, the guardian's phone looks for changes in the code and reports every one of them. */
    private void watch() {
        SharedPreferences p = Vault.prefs(this);
        long now = System.currentTimeMillis();
        if (!guardian() || !linked || Math.abs(now - p.getLong("looked", 0)) < Keys.DAY) return;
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
        for (Update.Change c : u.changes) {
            if (c.id.equals(seen)) break;
            strange |= c.strange;
            s.append(c.strange ? "\u26a0 " : "").append(c.who).append(": ").append(c.what).append('\n');
        }
        getSystemService(NotificationManager.class).notify(4, new Notification.Builder(this, "guard").setSmallIcon(R.drawable.bear)
                .setContentTitle(getString(strange ? R.string.guard_strange : R.string.guard_change)).setContentText(getString(R.string.guard_ask))
                .setStyle(new Notification.BigTextStyle().bigText(getString(R.string.guard_ask) + "\n" + s)).setAutoCancel(true)
                .setContentIntent(screen(7, "review")).build());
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
