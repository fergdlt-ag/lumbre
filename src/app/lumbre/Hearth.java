package app.lumbre;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Everything Lumbre knows and decides, without a word about Android, so that a whole tribe can be simulated in the tests.
 *
 * A message is sealed once for each person on its list. A recording travels once, sealed with its own key,
 * and that key goes in the envelopes. What a phone misses, any other phone hands over later.
 */
final class Hearth {
    /** What the phone does for us. */
    interface World {
        long now();

        void send(Packet p, byte[] stream, int seq);

        void later(Runnable r, long ms);

        void changed();

        void arrived(Item i);

        void piece(Item i, int n, byte[] audio);

        void over(Item i);

        void news(int what, Tribe.Person p);

        /** Is there a connection that costs nothing, good enough for a video? */
        boolean roomy();

        /** Starts or stops listening where the pieces of this photo or video pass. */
        void follow(byte[] media, boolean yes);
    }

    static final int JOINED = 1, MOVED = 2, REPLACED = 3, EXPELLED = 4, WELCOME = 5, APPROVED = 6; // news

    // What an envelope can hold, besides a message (Item.TEXT, Item.VOICE)
    private static final int CLAIM = 3, TRIBE = 4, OFFER = 5, ASK = 6, END = 7, UPDATE = 8;
    static final long TICKET = 10 * 60_000;
    private static final int BATCH = 20, KNOCKS = 24;
    private static final long LATE = 5 * 60_000;

    final Peers peers;
    final Tribe tribe = new Tribe();
    final Voices voices, media;
    private final Story story;
    private final Mail mail;
    private final World world;
    private final Disk disk;
    private final long inviter;
    private final byte[] ticket;

    int me;                 // our number in the tribe, 0 until an admin has let us in
    String name;
    int animal;
    volatile boolean forgotten; // this phone is being cleared: write nothing more
    boolean online, closed; // closed: this phone no longer speaks for anybody
    Approval approved;

    private final Set<Integer> doubts = new TreeSet<>();              // changed phones, and nobody here has said "it is them"
    private final Set<Long> trusted = new HashSet<>();                // new phones that may have their history back
    private final Map<Long, String> sources = new LinkedHashMap<>();  // who offers us our history, and how far we are
    private final Map<String, long[]> tickets = new HashMap<>();      // {person or 0, until}
    private final Set<Long> greeting = new HashSet<>(), got = new HashSet<>();
    private final Map<Long, Long> toldTribe = new HashMap<>();
    private boolean answering, saving, dirtyMail, dirtyTribe;
    private byte[] fetching, puzzle;
    private int knocks;

    /** What we could not get, and when it is worth asking again: after 1 minute, 10 minutes, an hour, then every 6 hours. */
    private static final long[] PAUSE = {60_000, 10 * 60_000, 60 * 60_000, 6 * 60 * 60_000};
    private final Map<Object, long[]> tries = new HashMap<>(); // {rounds without success, not before}
    private final Set<Long> asking = new HashSet<>();
    private final Map<Long, TreeSet<String>> batch = new HashMap<>(); // what has come of the page we asked for, over several tries
    private long asked;

    Hearth(World world, Disk disk, long inviter, byte[] ticket, String name, int animal) {
        this.world = world;
        this.disk = disk;
        this.inviter = inviter;
        this.ticket = ticket;
        this.name = name;
        this.animal = animal;
        peers = new Peers(disk.load("peers"));
        voices = new Voices(disk, "voice-", Packet.CHUNK, Ear.MAX);
        media = new Voices(disk, "media-", Packet.BIG, Item.MOST / Packet.BIG + 1);
        story = new Story(disk);
        mail = new Mail(peers.me);
        mail.fromBytes(disk.load("mail"));
        byte[] saved = disk.load("tribe");
        if (saved != null) recall(saved);
        else if (inviter == peers.me) { // we light the fire
            Tribe.Person p = tribe.draft(Tribe.number(peers.me), world.now());
            p.device = peers.me;
            p.admin = true;
            p.name = name;
            p.animal = animal;
            tribe.merge(p, world.now());
            me = p.id;
        }
        dirtyTribe = true;
        save();
        if (me == 0) world.later(this::knock, 3000);
    }

    /** Did nobody open the door? */
    boolean lockedOut() {
        return me == 0 && knocks >= KNOCKS;
    }

    /** Until an admin lets us in, we keep calling, but not for ever. */
    private synchronized void knock() {
        if (me != 0 || ++knocks > KNOCKS) return; // two minutes. Then the person decides
        hello();
        world.later(this::knock, 5000);
        if (knocks == KNOCKS) world.changed();
    }

    // ---------------------------------------------------------------- memory

    private void keep() {
        if (saving) return;
        saving = true;
        world.later(this::save, 400);
    }

    synchronized void save() {
        saving = false;
        if (forgotten) return;
        byte[] p = peers.changes();
        if (p != null) disk.save("peers", p);
        if (dirtyTribe) disk.save("tribe", remember());
        if (dirtyMail) disk.save("mail", mail.toBytes());
        dirtyTribe = dirtyMail = false;
        story.save();
    }

    private byte[] remember() {
        byte[] t = tribe.toBytes();
        ByteBuffer b = ByteBuffer.allocate(64 + t.length + 4 * doubts.size() + 8 * trusted.size() + 40 * sources.size() + 40);
        b.putInt(me).put((byte) (closed ? 1 : 0)).putInt(t.length).put(t).putInt(doubts.size());
        for (int d : doubts) b.putInt(d);
        b.putInt(trusted.size());
        for (long d : trusted) b.putLong(d);
        b.putInt(sources.size());
        for (Map.Entry<Long, String> e : sources.entrySet()) b.putLong(e.getKey()).put(e.getValue().getBytes(UTF_8));
        b.putInt(approved == null ? 0 : approved.version);
        if (approved != null) b.put(bytes(approved.hash));
        return Arrays.copyOf(b.array(), b.position());
    }

    private void recall(byte[] raw) {
        ByteBuffer b = ByteBuffer.wrap(raw);
        me = b.getInt();
        closed = b.get() == 1;
        byte[] t = new byte[b.getInt()], at = new byte[32];
        b.get(t);
        for (Tribe.Person p : Tribe.read(t)) tribe.merge(p, Long.MAX_VALUE / 2);
        for (int n = b.getInt(); n > 0; n--) doubts.add(b.getInt());
        for (int n = b.getInt(); n > 0; n--) trusted.add(b.getLong());
        for (int n = b.getInt(); n > 0; n--) {
            long d = b.getLong();
            b.get(at);
            sources.put(d, new String(at, UTF_8));
        }
        int v = b.getInt();
        if (v == 0) return;
        b.get(at);
        approved = new Approval(v, hex(at));
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }

    private static byte[] bytes(String hex) {
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    // ---------------------------------------------------------------- the tribe

    synchronized boolean admin() {
        Tribe.Person p = tribe.get(me);
        return !closed && p != null && p.admin && !p.gone;
    }

    /** Everybody else. */
    synchronized List<Tribe.Person> others() {
        List<Tribe.Person> out = tribe.people();
        out.removeIf(p -> p.id == me);
        return out;
    }

    /** A ticket for a QR: for a newcomer (0), or to give somebody their identity back on a new phone. */
    synchronized byte[] ticket(int person) {
        byte[] t = Keys.random(6);
        t[0] = (byte) (person == 0 ? t[0] & ~1 : t[0] | 1); // so that the new phone knows whether to ask for a name
        tickets.put(hex(t), new long[]{person, world.now() + TICKET});
        return t;
    }

    private boolean inviting() {
        tickets.values().removeIf(t -> t[1] < world.now());
        return admin() && !tickets.isEmpty();
    }

    synchronized void appoint(int person, boolean admin) {
        Tribe.Person p = tribe.draft(person, world.now());
        p.admin = admin;
        decide(p);
    }

    synchronized void expel(int person) {
        Tribe.Person p = tribe.draft(person, world.now());
        p.gone = true;
        p.admin = false;
        decide(p);
    }

    private void decide(Tribe.Person p) {
        if (!admin() || p.id == me) return;
        Tribe.Person before = tribe.get(p.id);
        long old = before == null ? 0 : before.device;
        absorb(p, true);
        for (Tribe.Person o : others()) tell(o.device);
        if (old != 0 && old != p.device || p.gone) tell(old); // so that the old phone learns it is over
    }

    /** Sends a phone the whole list, and the approved version. */
    private void tell(long device) {
        if (!admin() || !peers.ready(device)) return;
        toldTribe.put(device, world.now());
        byte[] all = tribe.toBytes();
        int most = 5 * Tribe.ENTRY;
        for (int at = 0; at < all.length; at += most)
            post(device, inside(TRIBE, Arrays.copyOfRange(all, at, Math.min(all.length, at + most))), 0);
        if (approved != null) post(device, inside(UPDATE, ByteBuffer.allocate(36).putInt(approved.version).put(bytes(approved.hash)).array()), 0);
    }

    /** One decision of an admin reaches this phone. */
    private void absorb(Tribe.Person p, boolean mine) {
        int id = p.id;
        int what = tribe.merge(p, world.now());
        if (what == Tribe.SAME) return;
        dirtyTribe = true;
        if (p.device == peers.me && !p.gone) {
            boolean first = me == 0;
            me = id;
            closed = false;
            if (first && !p.name.isEmpty()) {
                name = p.name;
                animal = p.animal;
            }
            if (first) world.news(WELCOME, p);
        } else if (id == me) {
            closed = true;
            world.news(p.gone ? EXPELLED : REPLACED, p);
        } else if (me != 0 && what == Tribe.MOVED) {
            if (mine) trust(p);
            else doubts.add(id);
            world.news(MOVED, p);
        } else if (me != 0 && what == Tribe.JOINED) world.news(JOINED, p);
        if (what == Tribe.LEFT) doubts.remove(id);
        keep();
        world.changed();
    }

    /** People who say they have a new phone. */
    synchronized List<Tribe.Person> doubts() {
        List<Tribe.Person> out = new ArrayList<>();
        for (int d : doubts) if (tribe.get(d) != null && !tribe.get(d).gone) out.add(tribe.get(d));
        return out;
    }

    /** "Yes, it is them": their new phone may have back what we said to each other. */
    synchronized void confirm(int person, boolean yes) {
        Tribe.Person p = tribe.get(person);
        if (!doubts.remove(person) || p == null) return;
        if (yes) trust(p);
        dirtyTribe = true;
        keep();
        world.changed();
    }

    private void trust(Tribe.Person p) {
        trusted.add(p.device);
        dirtyTribe = true;
        if (peers.ready(p.device)) post(p.device, inside(OFFER, new byte[0]), 0);
    }

    synchronized void approve(Approval a) {
        if (!admin()) return;
        approved = a;
        dirtyTribe = true;
        for (Tribe.Person o : others()) tell(o.device);
        keep();
    }

    // ---------------------------------------------------------------- saying something

    /** The people a message is for: some of them, or all if none is named. */
    private Item item(int kind, Set<Integer> to) {
        Item i = new Item();
        i.kind = kind;
        i.id = Keys.RANDOM.nextLong();
        i.author = me;
        // The time of our own clock, but never before something we have already heard: an answer always follows its question.
        i.time = Math.max(world.now(), Math.min(story.latest() + 1, world.now() + Keys.SKEW - 60_000));
        i.family = to.isEmpty();
        Set<Integer> list = new TreeSet<>(to);
        if (i.family) for (Tribe.Person p : tribe.people()) list.add(p.id);
        list.add(me);
        list.removeIf(p -> tribe.get(p) == null || tribe.get(p).gone);
        i.list = new int[list.size()];
        int n = 0;
        for (int p : list) i.list[n++] = p;
        return i;
    }

    synchronized boolean write(String text, Set<Integer> to) {
        if (me == 0 || closed || text.trim().isEmpty()) return false;
        int people = item(Item.TEXT, to).list.length, k = 0;
        for (String piece : Note.split(text, Item.room(people))) {
            Item i = item(Item.TEXT, to);
            i.time += k++;
            i.text = piece;
            story.add(i);
            deliver(i);
        }
        keep();
        world.changed();
        return true;
    }

    /** Starts a spoken message. The key goes first, so that it can be heard live. */
    synchronized Item speak(Set<Integer> to) {
        if (me == 0 || closed) return null;
        Item i = item(Item.VOICE, to);
        i.voice = Keys.random(16);
        i.key = Keys.random(32);
        story.add(i);
        deliver(i);
        keep();
        return i;
    }

    synchronized void piece(Item i, int n, byte[] audio, byte[] stream) {
        byte[] sealed = crypt(true, i.key, n, audio);
        voices.put(i.voice, n, sealed, world.now());
        world.send(spoken(i.voice, n, sealed), stream, n);
    }

    synchronized void over(Item i, int n, byte[] stream) {
        voices.end(i.voice, n);
        i.length = n;
        i.whole = true;
        story.touch(i);
        Packet p = packet(Packet.OVER);
        p.voice = i.voice;
        p.n = n;
        world.send(p, stream, n);
        keep();
        world.changed();
    }

    private Packet spoken(byte[] voice, int n, byte[] sealed) {
        Packet p = packet(Packet.TALK);
        p.voice = voice;
        p.n = n;
        p.audio = Arrays.copyOf(sealed, Packet.CHUNK);
        p.tag = Arrays.copyOfRange(sealed, Packet.CHUNK, sealed.length);
        return p;
    }

    /** Each recording has its own key, so the number of the piece is a nonce that never repeats. */
    private static byte[] crypt(boolean seal, byte[] key, int n, byte[] data) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(seal ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(8, n).array()));
            return c.doFinal(data);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    /** The sound of a recording, piece by piece; null where one is missing. */
    byte[] sound(Item i, int n) {
        byte[] sealed;
        synchronized (this) {
            sealed = voices.get(i.voice, n);
        }
        return sealed == null ? null : crypt(false, i.key, n, sealed);
    }

    /** Seals our message for everybody on its list whose keys we have. The others get theirs when we meet. */
    private void deliver(Item i) {
        for (int id : i.list) {
            Tribe.Person p = tribe.get(id);
            if (id == me || i.sent.contains(id) || p == null || p.gone || !peers.ready(p.device)) continue;
            post(p.device, i.pack(), i.id);
            i.sent.add(id);
            story.touch(i);
        }
    }

    private static byte[] inside(int kind, byte[] data) {
        return ByteBuffer.allocate(Note.INSIDE).put((byte) kind).put(data).array();
    }

    private Note seal(long device, byte[] inside) {
        Note n = new Note();
        n.id = Keys.RANDOM.nextLong();
        n.from = peers.me;
        n.to = device;
        n.time = world.now();
        n.sealed = peers.crypt(true, device, n.about(), inside);
        return n.sealed == null ? null : n;
    }

    /** An envelope that other phones carry until it arrives. */
    private void post(long device, byte[] inside, long item) {
        Note n = seal(device, inside);
        if (n == null) return;
        n.item = item;
        mail.add(n, world.now());
        dirtyMail = true;
        send(Packet.NOTE, n.pack());
        keep();
    }

    /** An envelope for a phone that is right here. Nobody keeps it. */
    private void hand(long device, byte[] inside) {
        Note n = seal(device, inside);
        if (n != null) send(Packet.DIRECT, n.pack());
    }

    private Packet packet(int type) {
        Packet p = new Packet();
        p.type = type;
        p.time = world.now();
        p.member = peers.me;
        p.animal = animal;
        p.name = me == 0 ? "" : name; // a phone with no person yet has no name either
        p.offline = !online;
        return p;
    }

    private void send(int type, byte[] body) {
        Packet p = packet(type);
        if (body != null) p.audio = body;
        world.send(p, Keys.random(16), 0);
    }

    synchronized void hello() {
        if (closed) return;
        Packet p = packet(Packet.HELLO);
        p.audio = mail.describe();
        p.n = tribe.fingerprint();
        world.send(p, Keys.random(16), 0);
    }

    synchronized void bye() {
        send(Packet.BYE, null);
        save();
    }

    // ---------------------------------------------------------------- hearing something

    synchronized void hear(Packet p) {
        long now = world.now();
        if (p.member == peers.me) return;
        Tribe.Person who = tribe.byDevice(p.member);
        // Strangers are ignored, except the admin who invited us, or somebody new while we show an invitation.
        if (who == null && !(me == 0 && p.member == inviter) && !inviting()) {
            if (p.type == Packet.NOTE) keepMail(Note.unpack(p.audio), now);
            if (p.type == Packet.HELLO) for (Note n : mail.all()) // a phone that was replaced still has to hear that it is over
                if (n.to == p.member && !Mail.has(p.audio, n.id)) send(Packet.NOTE, n.pack());
            return;
        }
        boolean away = who == null || now - who.seen > 30_000;
        if (who != null) {
            boolean news = !who.awake(now) || !p.name.isEmpty() && (who.animal != p.animal || !who.name.equals(p.name));
            who.seen = p.type == Packet.BYE ? 0 : now;
            if (!p.name.isEmpty() && !closed) {
                who.name = p.name;
                who.animal = p.animal;
            }
            if (news || p.type == Packet.BYE) {
                dirtyTribe = true;
                keep();
                world.changed();
            }
        }
        switch (p.type) {
            case Packet.HELLO:
                if (away) hello();
                greet(p.member, peers.ask(p.member));
                compare(p, now);
                settle(p.member);
                fetch();
                pull();
                break;
            case Packet.KEY:
                greet(p.member, peers.hear(p.audio, now));
                settle(p.member);
                break;
            case Packet.NOTE:
                keepMail(Note.unpack(p.audio), now);
                break;
            case Packet.DIRECT:
                Note d = Note.unpack(p.audio);
                if (d.to == peers.me) open(d);
                break;
            case Packet.TALK:
                listen(p, now);
                break;
            case Packet.OVER:
                voices.end(p.voice, p.n);
                finished(p.voice);
                break;
            case Packet.GOT:
                Set<Long> ids = new HashSet<>();
                for (ByteBuffer b = ByteBuffer.wrap(p.audio); b.remaining() >= 8; ) ids.add(b.getLong());
                for (Note n : mail.all()) if (ids.contains(n.id)) {
                    if (n.to == p.member) delivered(n, p.member);
                    else if (n.from != peers.me && n.to != peers.me) mail.done(n); // a carrier may trust another; the writer waits for the owner
                }
                break;
            case Packet.WANT:
                if (p.tag[8] == 1) lend(p, who);
                else serve(p, now);
                break;
            case Packet.PIECE:
                receive(p, now);
                break;
            default:
        }
    }

    /** Swaps keys with another phone. Asks again for a while, since pieces can get lost. */
    private void greet(long device, List<byte[]> pieces) {
        for (byte[] x : pieces) send(Packet.KEY, x);
        if (!peers.ask(device).isEmpty() && greeting.add(device)) world.later(() -> greetAgain(device, 8), 2500);
        keep();
    }

    private synchronized void greetAgain(long device, int left) {
        List<byte[]> ask = peers.ask(device);
        if (ask.isEmpty() || left == 0) {
            greeting.remove(device);
            return;
        }
        send(Packet.KEY, ask.get(0));
        world.later(() -> greetAgain(device, left - 1), 2500);
    }

    /** Whatever was waiting for the keys of this phone. */
    private void settle(long device) {
        if (!peers.ready(device)) return;
        for (Note n : mail.all()) if (n.to == peers.me && n.from == device && !n.opened) unseal(n);
        if (me == 0) {
            if (device == inviter && world.now() - asked > 4000) { // knock on the door
                asked = world.now();
                hand(device, inside(CLAIM, ByteBuffer.allocate(6 + 1 + Packet.NAME).put(ticket).put((byte) animal)
                        .put(Arrays.copyOf(name.getBytes(UTF_8), Packet.NAME)).array()));
                world.later(() -> {
                    synchronized (this) {
                        if (me == 0) settle(device);
                    }
                }, 4500);
            }
            return;
        }
        Tribe.Person p = tribe.byDevice(device);
        if (p == null || closed) return;
        for (Item i : story.since(world.now() - Mail.KEEP)) if (i.author == me && i.isFor(p.id)) deliver(i);
        if (sources.containsKey(device)) askHistory(device, 6);
    }

    /** Compares what the other phone has with what we have, and hands over the rest. */
    private void compare(Packet p, long now) {
        if (closed || me == 0) return;
        Long told = toldTribe.get(p.member);
        if (p.n != tribe.fingerprint() && (told == null || now - told > 5 * 60_000)) {
            if (admin() && tribe.byDevice(p.member) != null) tell(p.member);
        }
        boolean certain = Mail.certain(p.audio);
        List<Note> first = new ArrayList<>(), then = new ArrayList<>();
        for (Note n : mail.all()) {
            boolean has = Mail.has(p.audio, n.id);
            if (n.to == p.member && has && (certain || ++n.claims > 1)) {
                delivered(n, p.member);
            } else if (!has && n.to == p.member) first.add(n);
            else if (!has && n.from != p.member && n.to != peers.me && n.time < now - 60_000 && tribe.byDevice(n.to) != null) then.add(n); // it is taking long: more hands
        }
        first.addAll(then);
        if (first.isEmpty()) return;
        world.later(() -> {
            synchronized (this) {
                int sent = 0;
                for (Note n : first) if (n.heard < now && sent++ < 40) { // unless another phone was quicker
                    n.heard = world.now();
                    send(Packet.NOTE, n.pack());
                }
            }
        }, 200 + Keys.RANDOM.nextInt(1200));
    }

    private void keepMail(Note n, long now) {
        if (n.to != peers.me && tribe.byDevice(n.from) == null) return;
        boolean news = mail.add(n, now);
        if (news) {
            dirtyMail = true;
            keep();
        }
        if (n.to == peers.me && news) unseal(n);
        if (n.to != peers.me && !mail.finished(n.id)) return;
        got.add(n.id); // it has arrived. Say so even if we knew: whoever sent it did not
        if (answering) return;
        answering = true;
        world.later(() -> {
            synchronized (this) {
                answering = false;
                ByteBuffer b = null;
                for (long id : got) {
                    if (b == null) b = ByteBuffer.allocate(Packet.CHUNK);
                    b.putLong(id);
                    if (b.remaining() >= 8) continue;
                    send(Packet.GOT, b.array());
                    b = null;
                }
                if (b != null) send(Packet.GOT, b.array());
                got.clear();
            }
        }, 300 + Keys.RANDOM.nextInt(900));
    }

    /** An envelope is where it had to go: nobody needs to carry it any more. */
    private void delivered(Note n, long device) {
        mail.done(n);
        dirtyMail = true;
        keep();
        Item i = story.get(n.item);
        Tribe.Person who = tribe.byDevice(device);
        if (i == null || who == null || !i.reached.add(who.id)) return;
        story.touch(i);
        world.changed();
    }

    private void unseal(Note n) {
        n.opened = true; // before reading it: what it says may send us back here
        n.opened = open(n);
        if (!n.opened) return;
        dirtyMail = true;
        keep();
    }

    /** Reads what is inside. False if the keys are still on their way. */
    private boolean open(Note n) {
        byte[] raw = peers.crypt(false, n.from, n.about(), n.sealed);
        if (raw == null) return peers.ready(n.from); // with the keys in hand, it is a forgery
        Tribe.Person from = tribe.byDevice(n.from);
        boolean boss = from != null && from.admin || me == 0 && n.from == inviter;
        ByteBuffer b = ByteBuffer.wrap(raw);
        int kind = b.get();
        if (kind == CLAIM) letIn(n.from, b);
        else if (kind == TRIBE && boss) {
            byte[] list = new byte[b.remaining()];
            b.get(list);
            for (Tribe.Person p : Tribe.read(list)) absorb(p, false);
            settle(n.from);
            hello();
        } else if (closed) return true;
        else if (from == null || me == 0) return false; // not until an admin says who that is
        else if (kind == Item.TEXT || kind == Item.VOICE || kind == Item.PHOTO || kind == Item.VIDEO) take(Item.unpack(raw), from);
        else if (kind == OFFER && !sources.containsKey(n.from)) {
            sources.put(n.from, Story.place(0, 0));
            dirtyTribe = true;
            askHistory(n.from, 6);
        } else if (kind == ASK) giveHistory(from, b);
        else if (kind == END) nextHistory(n.from, b);
        else if (kind == UPDATE && boss) {
            byte[] hash = new byte[32];
            Approval a = new Approval(b.getInt(), hex(read(b, hash)));
            if (approved == null || a.version > approved.version) {
                approved = a;
                dirtyTribe = true;
                world.news(APPROVED, from);
            }
        }
        return true;
    }

    private static byte[] read(ByteBuffer b, byte[] into) {
        b.get(into);
        return into;
    }

    /** Somebody with one of our tickets is at the door. */
    private void letIn(long device, ByteBuffer b) {
        byte[] t = read(b, new byte[6]);
        int kind = b.get() & 255;
        String called = Packet.fit(Note.clean(read(b, new byte[Packet.NAME])).replace("\n", " "));
        if (tribe.byDevice(device) != null) { // already in, and the news got lost
            tell(device);
            return;
        }
        if (!inviting()) return;
        long[] good = tickets.remove(hex(t)); // it works once
        if (good == null) return;
        int id = good[0] == 0 ? Tribe.number(device) : (int) good[0];
        if (good[0] == 0 && (tribe.get(id) != null && !tribe.get(id).gone || tribe.people().size() >= Item.PEOPLE)) return;
        Tribe.Person p = tribe.draft(id, world.now());
        p.device = device;
        p.gone = false;
        if (good[0] == 0) {
            p.name = called;
            p.animal = kind;
        }
        p.seen = world.now();
        decide(p);
    }

    /** A message for us. */
    private void take(Item i, Tribe.Person from) {
        if (i == null || !i.isFor(me)) return;
        boolean history = i.author != from.id; // only someone who is giving us our past may hand us the words of others
        if (history && !sources.containsKey(from.device)) return;
        if (i.time > world.now() + Keys.SKEW) return;
        if (sources.containsKey(from.device)) batch.computeIfAbsent(from.device, k -> new TreeSet<>()).add(Story.place(i.time, i.id));
        history |= i.time < world.now() - Mail.KEEP || sources.containsKey(from.device);
        if (history) for (int p : i.list) { // long since delivered
            i.sent.add(p);
            i.reached.add(p);
        }
        i.fresh = !history;
        if (i.kind == Item.VOICE) i.length = Math.max(0, voices.clip(i.voice).end);
        if (!story.add(i)) return;
        keep();
        world.arrived(i);
        if (i.kind == Item.VOICE) { // pieces that came before the key
            Voices.Clip c = voices.clip(i.voice);
            for (int n = c.have.nextSetBit(0); n >= 0; n = c.have.nextSetBit(n + 1)) say(i, n);
            finished(i.voice);
        }
        if (i.media()) pull();
        world.changed();
    }

    // ---------------------------------------------------------------- recordings

    private void listen(Packet p, long now) {
        byte[] sealed = Arrays.copyOf(p.audio, Packet.CHUNK + Packet.TAG);
        System.arraycopy(p.tag, 0, sealed, Packet.CHUNK, Packet.TAG);
        Item i = story.byVoice(p.voice);
        if (i != null && crypt(false, i.key, p.n, sealed) == null) return; // not genuine
        if (!voices.put(p.voice, p.n, sealed, now)) return;
        if (i != null) say(i, p.n);
        else if (!Arrays.equals(p.voice, puzzle)) { // perhaps the envelope with the key got lost: a hello brings it
            puzzle = p.voice;
            for (long wait : new long[]{400, 1800}) world.later(() -> {
                synchronized (this) {
                    if (story.byVoice(p.voice) == null) hello();
                }
            }, wait);
        }
    }

    private void say(Item i, int n) {
        byte[] audio = sound(i, n);
        if (audio != null) world.piece(i, n, audio);
    }

    private void finished(byte[] voice) {
        Item i = story.byVoice(voice);
        Voices.Clip c = voices.clip(voice);
        if (i == null || c.end < 0) return;
        if (i.length != c.end || i.whole != c.whole()) {
            i.length = c.end;
            i.whole = c.whole();
            story.touch(i);
            keep();
        }
        world.over(i);
        world.changed();
    }

    // ---------------------------------------------------------------- asking for what is missing, without wearing out the battery

    private boolean due(Object what) {
        long[] t = tries.get(what);
        return t == null || world.now() >= t[1];
    }

    private void failed(Object what) {
        long[] t = tries.computeIfAbsent(what, k -> new long[2]);
        t[1] = world.now() + PAUSE[(int) Math.min(t[0]++, PAUSE.length - 1)];
        world.changed();
    }

    /** Asks for the recordings we should have but do not, one at a time. Called only when another phone has just greeted us. */
    private void fetch() {
        long now = world.now();
        if (fetching != null || closed) return;
        for (Item i : story.since(now - Voices.KEEP)) if (i.kind == Item.VOICE && !i.whole && due(i.id)) {
            Voices.Clip c = voices.clip(i.voice);
            if (c.whole()) finished(i.voice);
            if (c.whole() || now - c.heard < 4000 || now - i.time < 4000) continue;
            fetching = i.voice;
            fetchMore(i, 3);
            return;
        }
    }

    private void fetchMore(Item i, int left) {
        Voices.Clip c = voices.clip(i.voice);
        int has = c.have.cardinality();
        if (c.whole()) {
            fetching = null;
            tries.remove(i.id);
            finished(i.voice);
            fetch();
            return;
        }
        if (left == 0) {
            fetching = null;
            failed(i.id);
            return;
        }
        Packet p = packet(Packet.WANT);
        p.voice = i.voice;
        p.n = c.end;
        byte[] map = c.have.toByteArray();
        System.arraycopy(map, 0, p.audio, 0, map.length);
        world.send(p, Keys.random(16), 0);
        world.later(() -> {
            synchronized (this) {
                fetchMore(i, voices.clip(i.voice).have.cardinality() > has ? 3 : left - 1);
            }
        }, 4000);
    }

    /** How many messages we know of and could not get. Nothing while we are still busy getting them. */
    synchronized int missing() {
        if (me == 0 || closed || fetching != null || pulling != null || !asking.isEmpty()) return 0;
        int n = 0;
        long now = world.now();
        for (Item i : story.since(now - Voices.KEEP)) if (i.kind == Item.VOICE && missing(i)) n++;
        for (Item i : story.partial()) if (missing(i)) n++;
        for (long device : sources.keySet()) if (tries.containsKey(device)) n++; // a history that stopped half way
        for (Note e : mail.all()) // sealed envelopes whose key never came
            if (e.to == peers.me && !e.opened && now - e.time > LATE && tribe.byDevice(e.from) != null) n++;
        return n;
    }

    synchronized boolean missing(Item i) {
        long age = world.now() - i.time;
        if (i.media()) return !i.whole && pulling != i && age > LATE && (i.kind == Item.PHOTO || age < Voices.KEEP && wished.contains(i.id));
        return i.kind == Item.VOICE && !i.whole && fetching == null && age > LATE && age < Voices.KEEP;
    }

    /** The person asks for one more try, now. */
    synchronized void retry() {
        tries.clear();
        hello();
        fetch();
        pull();
        for (long device : new ArrayList<>(sources.keySet())) askHistory(device, 6);
        world.changed();
    }

    // ---------------------------------------------------------------- photos and videos

    // Nobody is sent a photo without asking. The message says that it exists, and each phone fetches it from somebody
    // on the list: the author first, then the others. Photos come by themselves, videos only over a free connection or if tapped.
    private static final int LOAN = 48; // pieces per request, 55 KB

    private final Set<Long> wished = new HashSet<>();
    private Item pulling;
    private List<Long> lenders;
    private int silences, came, round;
    private long lastCame;

    /** Seals a photo or a video, keeps it, and tells the others that it is here. Null if there is no room for it. */
    Item share(int kind, java.io.InputStream in, int size, int wide, int high, Set<Integer> to) throws java.io.IOException {
        Item i;
        synchronized (this) {
            if (me == 0 || closed || size < 1 || size > Item.MOST) return null;
            i = item(kind, to);
        }
        i.voice = Keys.random(16);
        i.key = Keys.random(32);
        i.size = size;
        i.wide = wide;
        i.high = high;
        for (int n = 0; n < i.pieces(); n++) {
            byte[] piece = new byte[Packet.BIG];
            int want = Math.min(Packet.BIG, size - n * Packet.BIG);
            for (int at = 0, r; at < want; at += r) if ((r = in.read(piece, at, want - at)) < 0) throw new java.io.EOFException();
            byte[] sealed = crypt(true, i.key, n, piece);
            synchronized (this) {
                if (!media.put(i.voice, n, sealed, world.now())) {
                    media.delete(i.voice);
                    return null;
                }
            }
        }
        synchronized (this) {
            media.end(i.voice, i.pieces());
            i.whole = true;
            story.add(i);
            deliver(i);
            keep();
        }
        world.changed();
        return i;
    }

    /** Part of a photo or video, opened. For players, which jump about. Returns how many bytes, or -1 at the end. */
    int read(Item i, long at, byte[] into, int offset, int size) {
        int done = 0;
        while (size > 0 && at < i.size) {
            int n = (int) (at / Packet.BIG), from = (int) (at % Packet.BIG);
            byte[] sealed;
            synchronized (this) {
                sealed = media.get(i.voice, n);
            }
            byte[] piece = sealed == null ? null : crypt(false, i.key, n, sealed);
            if (piece == null) break;
            int k = Math.min(size, Math.min(Packet.BIG - from, (int) (i.size - at)));
            System.arraycopy(piece, from, into, offset, k);
            done += k;
            offset += k;
            size -= k;
            at += k;
        }
        return done == 0 && size > 0 ? -1 : done;
    }

    /** How much of it is here, in percent. */
    synchronized int progress(Item i) {
        return i.whole ? 100 : media.clip(i.voice).have.cardinality() * 100 / i.pieces();
    }

    /** "Yes, bring me that video, whatever it costs." */
    synchronized void wish(Item i) {
        wished.add(i.id);
        tries.remove(i.id);
        pull();
        world.changed();
    }

    private void pull() {
        if (pulling != null || closed || me == 0) return;
        long now = world.now();
        for (Item i : story.partial()) {
            boolean video = i.kind == Item.VIDEO;
            if (video && now - i.time > Voices.KEEP || video && !wished.contains(i.id) && !world.roomy() || !due(i.id)) continue;
            lenders = new ArrayList<>();
            for (int id : i.list) {
                Tribe.Person p = tribe.get(id);
                if (id == me || p == null || p.gone || !p.awake(now)) continue;
                lenders.add(id == i.author ? 0 : lenders.size(), p.device);
            }
            if (lenders.isEmpty()) continue;
            pulling = i;
            silences = 0;
            world.follow(i.voice, true);
            borrow();
            return;
        }
    }

    private void borrow() {
        Item i = pulling;
        Voices.Clip c = media.clip(i.voice);
        media.end(i.voice, i.pieces());
        if (c.whole()) {
            i.whole = true;
            story.touch(i);
            tries.remove(i.id);
            wished.remove(i.id);
            stop();
            return;
        }
        if (silences >= 3 * lenders.size()) { // everybody was asked three times
            failed(i.id);
            stop();
            return;
        }
        int base = c.have.nextClearBit(0);
        Packet p = packet(Packet.WANT);
        p.voice = i.voice;
        p.n = base;
        ByteBuffer.wrap(p.tag).putLong(lenders.get(silences % lenders.size())).put((byte) 1);
        byte[] map = c.have.get(base, base + 8 * Packet.CHUNK).toByteArray();
        System.arraycopy(map, 0, p.audio, 0, map.length);
        came = 0;
        lastCame = world.now();
        world.send(p, Keys.random(16), 0);
        watch(++round);
    }

    /** Asks again as soon as the pieces stop coming: soon if some came, later if nobody answered. */
    private void watch(int mine) {
        world.later(() -> {
            synchronized (this) {
                if (round != mine || pulling == null) return;
                long quiet = world.now() - lastCame;
                if (came > 0 && quiet > 600) {
                    silences = 0;
                    borrow();
                } else if (came == 0 && quiet > 3000) {
                    silences++; // somebody else, next time
                    borrow();
                } else watch(mine);
            }
        }, 400);
    }

    private void stop() {
        world.follow(pulling.voice, false);
        pulling = null;
        round++;
        keep();
        world.changed();
        world.later(() -> {
            synchronized (this) {
                pull();
            }
        }, 50);
    }

    /** Somebody asks us for pieces. Only people on the list get them. */
    private void lend(Packet p, Tribe.Person who) {
        if (who == null || closed || ByteBuffer.wrap(p.tag).getLong() != peers.me) return;
        Item i = story.byVoice(p.voice);
        if (i == null || !i.media() || !i.isFor(who.id)) return;
        java.util.BitSet has = java.util.BitSet.valueOf(p.audio);
        Voices.Clip c = media.clip(i.voice);
        byte[] stream = Keys.random(16);
        int sent = 0;
        for (int n = c.have.nextSetBit(Math.max(0, p.n)); n >= 0 && sent < LOAN && n < p.n + 8 * Packet.CHUNK; n = c.have.nextSetBit(n + 1)) {
            if (has.get(n - p.n)) continue;
            byte[] sealed = media.get(i.voice, n);
            if (sealed == null) continue;
            Packet out = packet(Packet.PIECE);
            out.voice = i.voice;
            out.n = n;
            out.audio = Arrays.copyOf(sealed, Packet.BIG);
            out.tag = Arrays.copyOfRange(sealed, Packet.BIG, sealed.length);
            out.near = p.offline || !online;
            world.send(out, stream, sent++);
        }
    }

    private void receive(Packet p, long now) {
        Item i = p.big() ? story.byVoice(p.voice) : null;
        if (i == null || !i.media() || i.whole || p.n < 0 || p.n >= i.pieces()) return;
        byte[] sealed = Arrays.copyOf(p.audio, Packet.BIG + Packet.TAG);
        System.arraycopy(p.tag, 0, sealed, Packet.BIG, Packet.TAG);
        if (crypt(false, i.key, p.n, sealed) == null || !media.put(i.voice, p.n, sealed, now) || pulling != i) return;
        came++;
        lastCame = now;
        silences = 0;
        int left = i.pieces() - media.clip(i.voice).have.cardinality();
        if (came >= LOAN || left == 0) borrow();
        if (left % 64 == 0) world.changed();
    }

    private void serve(Packet p, long now) {
        if (tribe.byDevice(p.member) == null || closed) return;
        Voices.Clip c = voices.clip(p.voice);
        java.util.BitSet has = java.util.BitSet.valueOf(Arrays.copyOf(p.audio, (Ear.MAX + 7) / 8));
        java.util.BitSet lacks = (java.util.BitSet) c.have.clone();
        lacks.andNot(has);
        if (lacks.isEmpty() && (c.end < 0 || p.n == c.end)) return;
        world.later(() -> {
            synchronized (this) {
                if (c.heard > now) return; // another phone is already answering
                byte[] stream = Keys.random(16);
                int sent = 0;
                for (int n = lacks.nextSetBit(0); n >= 0 && sent < 60; n = lacks.nextSetBit(n + 1)) {
                    byte[] sealed = voices.get(p.voice, n);
                    if (sealed != null) world.send(spoken(p.voice, n, sealed), stream, sent++);
                }
                if (c.end < 0) return;
                Packet end = packet(Packet.OVER);
                end.voice = p.voice;
                end.n = c.end;
                world.send(end, stream, sent);
            }
        }, 200 + Keys.RANDOM.nextInt(1000));
    }

    // ---------------------------------------------------------------- giving a history back

    private void askHistory(long device, int left) {
        String at = sources.get(device);
        if (at == null || !peers.ready(device) || !due(device) || left == 6 && !asking.add(device)) return;
        if (left == 0) {
            asking.remove(device);
            failed(device);
            return;
        }
        hand(device, inside(ASK, at.getBytes(UTF_8)));
        world.later(() -> {
            synchronized (this) {
                if (at.equals(sources.get(device))) askHistory(device, left - 1);
            }
        }, 5000);
    }

    private void giveHistory(Tribe.Person p, ByteBuffer b) {
        if (!trusted.contains(p.device)) return;
        String at = new String(read(b, new byte[32]), UTF_8);
        List<Item> some = story.with(p.id, at, BATCH);
        for (Item i : some) hand(p.device, i.pack());
        Item last = some.isEmpty() ? null : some.get(some.size() - 1);
        hand(p.device, inside(END, ByteBuffer.allocate(64 + 4).put(at.getBytes(UTF_8))
                .put((last == null ? at : Story.place(last.time, last.id)).getBytes(UTF_8)).putInt(some.size()).array()));
    }

    private void nextHistory(long device, ByteBuffer b) {
        String from = new String(read(b, new byte[32]), UTF_8), to = new String(read(b, new byte[32]), UTF_8);
        int count = b.getInt();
        TreeSet<String> came = batch.getOrDefault(device, new TreeSet<>());
        if (!from.equals(sources.get(device)) || came.subSet(from, false, to, true).size() < count) return; // some got lost: the timer asks again
        dirtyTribe = true;
        batch.remove(device);
        asking.remove(device);
        tries.remove(device);
        if (count == 0) sources.remove(device);
        else {
            sources.put(device, to);
            askHistory(device, 6);
        }
        keep();
        fetch();
        world.changed();
    }

    // ---------------------------------------------------------------- looking back

    synchronized List<Item> circle(long circle, String search) {
        return story.circle(circle, search);
    }

    synchronized List<Item> circles() {
        return story.circles();
    }

    synchronized int fresh() {
        return story.fresh(null);
    }

    synchronized int fresh(long circle) {
        return story.fresh(circle);
    }

    synchronized void read(long circle) {
        boolean any = false;
        for (Item i : story.circle(circle, "")) if (i.fresh) {
            i.fresh = false;
            story.touch(i);
            any = true;
        }
        if (any) keep();
    }

    synchronized void delete(Item i) {
        story.delete(i);
        tries.remove(i.id);
        if (i.kind == Item.VOICE) voices.delete(i.voice);
        if (i.media()) media.delete(i.voice);
        keep();
        world.changed();
    }

    synchronized boolean returning() {
        return !sources.isEmpty();
    }

    /** The conversation with these people: what Item.circle() will say of a message to them. */
    synchronized long circle(Set<Integer> to) {
        if (to.isEmpty()) return 0;
        Set<Integer> list = new TreeSet<>(to);
        list.add(me);
        int[] a = new int[list.size()];
        int n = 0;
        for (int p : list) a[n++] = p;
        return Item.circle(a);
    }

    synchronized void daily() {
        long old = world.now() - Voices.KEEP;
        voices.forgetOld(world.now());
        for (Item i : story.since(old - 10 * Keys.DAY)) if (i.kind == Item.VIDEO && i.time < old) media.delete(i.voice);
    }

    static Set<Integer> nobody() {
        return Collections.emptySet();
    }
}
