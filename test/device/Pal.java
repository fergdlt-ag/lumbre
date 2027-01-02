package app.lumbre;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Another phone of the family, without a screen: the same code as the real one, over the same sockets. */
final class Pal implements Hearth.World {
    final String label;
    final Hearth h;
    final List<String> news = new CopyOnWriteArrayList<>();
    final Map<Long, List<byte[]>> heard = new ConcurrentHashMap<>();
    private final ScheduledExecutorService work = Executors.newSingleThreadScheduledExecutor();
    private final Gate gate = new Gate();
    private final List<byte[]> follows = new CopyOnWriteArrayList<>();
    final Relay relay;
    Lan lan;
    volatile byte[] here;     // what it has said last to whoever is next to it

    /** With somebody's QR, or none to light a fire. */
    Pal(File dir, String label, String at, Keys qr) {
        this.label = label;
        Disk disk = new Disk(dir, Keys.random(32));
        if (qr == null) {
            Peers mine = new Peers(null);
            disk.save("peers", mine.changes());
            qr = Keys.create(at, Keys.today(), mine.me);
        }
        h = new Hearth(this, disk, qr, label, 2);
        relay = new Relay(at, this::topics, this::hear, up -> {
            h.online = up;
            if (up) work.execute(h::hello);
        });
        work.scheduleWithFixedDelay(() -> {
            try {
                if (lan != null && lan.stale()) {
                    leaves();
                    nearby();
                }
            } catch (java.io.IOException e) {
                android.util.Log.w("lumbretest", label, e);
            }
            h.hello();
        }, 5, 5, TimeUnit.SECONDS);
    }

    private List<String> topics() {
        List<String> t = new ArrayList<>();
        for (Keys k : h.ring()) for (int d = Keys.today() - 1; d <= Keys.today() + 1; d++) if (d >= k.day) t.add(k.topic(d));
        for (byte[] m : follows) t.add(h.ring().get(0).topic(Keys.today(), m));
        if (calls != null && calls.topic != null) t.add(calls.topic);
        return t;
    }

    private void hear(byte[] sealed) {
        if (sealed.length == Wire.SIZE && calls != null) {
            calls.hear(sealed, null);
            return;
        }
        for (Keys k : h.ring()) {
            Packet p = k.open(sealed, now());
            if (p == null) continue;
            synchronized (gate) {
                if (!gate.fresh(p.stream, p.seq, now())) return;
            }
            h.hear(p, k);
            return;
        }
    }

    void nearby() throws java.io.IOException {
        lan = new Lan(this::hear);
    }

    void leaves() {
        lan.close();
        lan = null;
    }

    void close() {
        if (calls != null) calls.close();
        relay.close();
        if (lan != null) lan.close();
        work.shutdownNow();
    }

    List<String> texts() {
        List<String> t = new ArrayList<>();
        for (Item c : h.circles()) for (Item i : h.circle(c.circle(), "")) if (i.kind == Item.TEXT) t.add(i.text);
        return t;
    }

    /** The latest message of a kind, or null. */
    Item latest(int kind) {
        Item last = null;
        for (Item c : h.circles()) for (Item i : h.circle(c.circle(), "")) if (i.kind == kind && i.author != h.me && (last == null || i.time > last.time)) last = i;
        return last;
    }

    @Override
    public long now() {
        return System.currentTimeMillis();
    }

    @Override
    public void send(Packet p, byte[] stream, int seq, Keys k) {
        byte[] sealed = k.seal(p, stream, seq);
        int day = (int) (p.time / Keys.DAY);
        if (p.type == Packet.HERE) here = sealed;
        else relay.send(p.big() ? k.topic(day, p.voice) : k.topic(day), sealed);
        if (lan != null && (!p.big() || p.near)) lan.send(sealed);
    }

    @Override
    public void keys() {
        work.execute(() -> {
            if (relay != null) relay.reconnect();
        });
    }

    @Override
    public void later(Runnable r, long ms) {
        work.schedule(() -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                android.util.Log.e("lumbretest", label, e);
            }
        }, ms, TimeUnit.MILLISECONDS);
    }

    @Override
    public void changed() { }

    /** All the names that the tests use lead to the same server. */
    @Override
    public void places() {
        later(() -> h.reached(h.server().now), 1000);
    }

    @Override
    public void arrived(Item i) { }

    @Override
    public void piece(Item i, int n, byte[] audio) {
        heard.computeIfAbsent(i.id, x -> new CopyOnWriteArrayList<>()).add(audio);
    }

    @Override
    public void over(Item i) { }

    @Override
    public void news(int what, Tribe.Person p) {
        news.add(what + " " + p.name);
        long device = p.device;
        if (what == Hearth.KNOCK) work.schedule(() -> h.letIn(device, true), 1, TimeUnit.SECONDS); // the admin looks up, and taps
    }

    volatile Calling calls;   // only who needs them

    @Override
    public void live(long device, byte[] body) {
        if (calls != null) calls.board.hear(new Peer(0, device), body);
    }

    /** Its telephone: it says the same words again and again, and counts what it hears. */
    final class Calling implements Switchboard.World {
        final Switchboard board = new Switchboard(this);
        final List<byte[]> words;
        volatile String topic;
        volatile boolean far;      // nothing goes straight to it, nor comes from it
        volatile int heard, missed;
        private final java.net.DatagramSocket door;
        private volatile boolean over;

        /** Words: each 100 ms, as the walkie keeps them. */
        Calling(List<byte[]> words) throws java.io.IOException {
            this.words = words;
            door = new java.net.DatagramSocket();
            new Thread(() -> {
                java.net.DatagramPacket d = new java.net.DatagramPacket(new byte[2048], 2048);
                while (!door.isClosed()) try {
                    door.receive(d);
                    if (!far) hear(java.util.Arrays.copyOf(d.getData(), d.getLength()), (java.net.InetSocketAddress) d.getSocketAddress());
                } catch (java.io.IOException e) {
                    return;
                }
            }, label + "-door").start();
            new Thread(this::talk, label + "-talks").start();
        }

        private void talk() {
            long next = System.nanoTime();
            for (int n = 0; !over; n++) {
                next += 20_000_000;
                try {
                    Thread.sleep(Math.max(0, (next - System.nanoTime()) / 1_000_000));
                } catch (InterruptedException e) {
                    return;
                }
                Call c = board.getCalls().getNow();
                Wire w = board.getWire();
                if (c == null || w == null || c.getState() != Call.State.TALKING && c.getState() != Call.State.RECONNECTING) continue;
                w.say(java.util.Arrays.copyOfRange(words.get(n / 5 % words.size()), n % 5 * 61, n % 5 * 61 + 61));
                if (w.getSound().take() != null) heard++;
            }
        }

        void hear(byte[] raw, java.net.InetSocketAddress from) {
            Wire w = board.getWire();
            if (w != null) w.hear(raw, from);
        }

        void close() {
            over = true;
            door.close();
        }

        Call call() { return board.getCalls().getNow(); }

        boolean is(Call.State s) { return call() != null && call().getState() == s; }

        void call(long device) { board.getCalls().call(new Peer(0, device)); }

        void answer() { board.getCalls().answer(call().number); }

        void end() { board.getCalls().end(call().number); }

        @Override public long now() { return android.os.SystemClock.elapsedRealtime(); }

        @Override public void later(long ms, Runnable what) { Pal.this.later(what, ms); }

        @Override public long me(int tribe) { return h.peers.me; }

        @Override public void live(Peer to, byte[] body) { h.live(to.device, body); }

        @Override public byte[] secret(Peer with, byte[] about) { return h.peers.call(with.device, about); }

        @Override public boolean relays() { return true; }

        @Override public void follow(int tribe, String t, boolean yes) {
            topic = yes ? t : null;
            relay.follow(t, yes);
        }

        @Override public void relay(int tribe, String t, byte[] packet) { relay.send(t, packet); }

        @Override public void straight(byte[] packet, java.net.InetSocketAddress to) {
            if (!far) try {
                door.send(new java.net.DatagramPacket(packet, packet.length, to));
            } catch (java.io.IOException e) {
                // not there
            }
        }

        @Override public List<java.net.InetSocketAddress> places() {
            List<java.net.InetSocketAddress> all = new ArrayList<>();
            if (!far) try {
                for (java.net.NetworkInterface n : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces()))
                    for (java.net.InetAddress a : java.util.Collections.list(n.getInetAddresses())) if (!a.isLoopbackAddress() && !a.isLinkLocalAddress()) all.add(new java.net.InetSocketAddress(a, door.getLocalPort()));
            } catch (java.io.IOException e) {
                android.util.Log.w("lumbretest", label, e);
            }
            return all;
        }

        @Override public void sound(long number, boolean capture, boolean play) { }

        @Override public void changed() { }

        @Override public void missed(Call c) { missed++; }
    }

    boolean near = true;     // does it take the others to be next to it?

    @Override
    public boolean near(long device) {
        return near;
    }

    @Override
    public boolean roomy() {
        return true;
    }

    @Override
    public void follow(byte[] media, boolean yes) {
        if (yes) follows.add(media);
        else follows.removeIf(m -> java.util.Arrays.equals(m, media));
        relay.follow(h.ring().get(0).topic(Keys.today(), media), yes);
    }
}
