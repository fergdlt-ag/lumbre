package app.lumbre;

import java.nio.ByteBuffer;
import java.util.*;

import static app.lumbre.CoreTest.check;
import static app.lumbre.TribeTest.*;

/** What a stranger with an old key, a dishonest relative or plain bad luck could do. One test for each fault once found. */
final class AttackTest {
    static Packet forged(int type, Phone as, byte[] body) {
        Packet p = new Packet();
        p.type = type;
        p.time = now;
        p.member = as.h.peers.me;
        p.name = as.label;
        p.audio = body;
        return p;
    }

    /** Sends something under the family's present key. */
    static void tell(Phone to, Packet p) {
        Packet q = Packet.unpack(p.pack());
        if (q != null) to.h.hear(q, to.h.ring().get(0));
    }

    /** An envelope from a relative with a doctored app. */
    static Note envelope(Phone from, Phone to, byte[] inside) {
        Note n = new Note();
        n.salt = Keys.RANDOM.nextLong();
        n.from = from.h.peers.me;
        n.to = to.h.peers.me;
        n.time = now;
        n.sealed = from.h.peers.crypt(true, n.to, n.about(), inside);
        n.lock = Note.lock(from.h.peers.proof(n.to, n.about()));
        return n.named();
    }

    static byte[] inside(int kind, byte[] data) {
        return ByteBuffer.allocate(Note.INSIDE).put((byte) kind).put(data).array();
    }

    static Item words(Phone author, long time, String text, Phone... list) {
        Item i = new Item();
        i.kind = Item.TEXT;
        i.id = Keys.RANDOM.nextLong();
        i.author = author.number();
        i.time = time;
        i.list = to(list).stream().mapToInt(x -> x).toArray();
        i.text = text;
        return i;
    }

    static List<String> between(Phone reader, Phone other) {
        return reader.texts(reader.h.circle(to(other)));
    }

    static boolean hears(Phone p, Keys k) {
        String t = topic(k);
        for (Keys r : p.h.ring()) if (topic(r).equals(t)) return true;
        return false;
    }

    static void fresh() {
        air.clear();
        plans.clear();
        loss = .2;
        dead.clear();
    }

    static void run() throws Exception {
        keys();
        together();
        receipts();
        pairs();
        deletion();
        signs();
        again();
        moving();
        history();
        door();
        words();
        impostor();
        owners();
        givers();
        confirmed();
        pieces();
        approvals();
        nonsense();
        floods();
        backlog();
        fresh();
    }

    static void deletion() throws Exception {
        fresh();
        Phone ana = new Phone("Ana", null, 1), ben = join(ana, "Ben", 2, 0), eve = join(ana, "Eve", 3, 0);
        pass(300_000);
        ben.h.write("mine", to());
        pass(300_000);
        Item text = ben.h.circle(0, "mine").get(0);
        ana.h.delete(ana.h.circle(0, "mine").get(0));
        tell(eve, forged(Packet.DIRECT, ana, envelope(ana, eve, text.marker().pack()).pack()));
        check(ana.texts(0).contains("mine") && eve.texts(0).contains("mine"), "even an admin cannot delete another person's message");
        eve.on = false;
        ben.h.delete(text);
        pass(300_000);
        check(ana.texts(0).isEmpty() && ana.h.fresh() == 0, "withdrawn text is no longer unread");
        now += 3 * Keys.DAY;
        eve.on = true;
        eve.h.hello();
        pass(600_000);
        eve.restart();
        check(eve.h.circle(0, "").get(0).kind == Item.DELETED, "offline removal survives restart");
        Item late = words(ben, now, "late", ben, ana);
        tell(ana, forged(Packet.DIRECT, ben, envelope(ben, ana, late.marker().pack()).pack()));
        ana.restart();
        tell(ana, forged(Packet.DIRECT, ben, envelope(ben, ana, late.pack()).pack()));
        check(between(ana, ben).isEmpty() && ana.h.circle(late.circle(), "").size() == 1, "deletion wins even before delivery");
        Item sound = speak(ben, to(ana), 20);
        pass(300_000);
        java.io.File file = new Disk(ana.dir, ana.key).file("voice-" + Voices.name(sound.voice));
        check(file.exists(), "voice on disk before deletion");
        ben.h.delete(sound);
        pass(300_000);
        check(!file.exists() && eve.h.circles().size() == 1, "private voice removed without a third person's marker");
        Item photo = ben.h.share(Item.PHOTO, new java.io.ByteArrayInputStream(new byte[5000]), 5000, 100, 100, to(ana));
        pass(300_000);
        java.io.File image = new Disk(ana.dir, ana.key).file("media-" + Voices.name(photo.voice));
        check(image.exists(), "photo on disk before deletion");
        ben.h.delete(photo);
        pass(300_000);
        check(!image.exists(), "withdrawn photo removed from disk");
        ben.h.write("before moving", to());
        pass(300_000);
        ben.on = false;
        Phone next = join(ana, "new", 1, ben.number());
        pass(600_000);
        check(!next.texts(0).contains("mine"), "history does not restore withdrawn text");
        next.h.delete(next.h.circle(0, "before moving").get(0));
        pass(600_000);
        check(ana.h.circle(0, "before moving").isEmpty(), "new phone can withdraw previous words");
        ana.h.write("long absence", to(eve));
        pass(300_000);
        Item old = ana.h.circles().stream().filter(i -> i.text.equals("long absence")).findFirst().get();
        check(eve.h.circle(old.circle(), "long absence").size() == 1, "delivered before long absence");
        eve.on = false;
        ana.h.delete(old);
        now += Mail.KEEP + Keys.DAY;
        eve.on = true;
        eve.h.hello();
        pass(600_000);
        check(eve.h.circle(old.circle(), "").get(0).kind == Item.DELETED, "withdrawal outlives its first envelope");
        fresh();
    }

    static void keys() throws Exception {
        fresh();
        Phone ana = new Phone("Ana", null, 1), luna = join(ana, "Luna", 0, 0), ben = join(ana, "Ben", 5, 0), eva = join(ana, "Eva", 3, 0);
        pass(300_000);
        Keys family = ana.h.ring().get(0);
        check(luna.h.ring().size() == 1 && hears(ben, family) && hears(eva, family), "whoever comes in gets the family key, sealed");
        check(!topic(luna.first).equals(topic(family)) && !topic(ben.first).equals(topic(luna.first)), "and the QR never held it");
        eva.on = false;
        ana.h.expel(ben.number());
        pass(300_000);
        Keys after = ana.h.ring().get(0);
        check(!hears(ben, after) && ben.h.closed && hears(luna, after) && topic(luna.h.ring().get(0)).equals(topic(after)), "after somebody is removed the family has another key, and they do not");
        ana.h.write("sin Ben", to());
        pass(20 * Keys.DAY);
        eva.on = true;
        pass(900_000);
        check(topic(eva.h.ring().get(0)).equals(topic(after)) && eva.texts(0).contains("sin Ben"), "a phone that was off for twenty days gets the new key, and what was said");
        eva.h.write("ya estoy", to());
        pass(300_000);
        check(luna.texts(0).contains("ya estoy") && ana.texts(0).contains("ya estoy"), "and everybody hears it again");
        pass(31 * Keys.DAY);
        ana.h.hello();
        check(ana.h.ring().size() == 1, "after a month the older keys and the doors are forgotten");
        for (Phone p : Arrays.asList(ana, luna, eva)) p.restart();
        ana.h.write("tras reiniciar", to());
        pass(300_000);
        check(luna.texts(0).contains("tras reiniciar") && eva.texts(0).contains("tras reiniciar"), "the key survives a restart");

        // The family key is lost on the way in: the door stays open long enough.
        Phone dani = new Phone("Dani", ana.h.invite(0), 6);
        long until = now + 120_000; // how long a phone keeps knocking
        while (dani.h.me == 0 && now < until) pass(100);
        check(dani.h.me != 0, "a newcomer comes in while it still knocks, though one packet in five is lost");
        dani.on = false;
        pass(3 * 3_600_000L);
        dani.on = true;
        pass(600_000);
        check(dani.h.me != 0 && hears(dani, ana.h.ring().get(0)), "somebody cut off in the doorway still gets in hours later");
    }

    /** Two admins who cannot hear each other change the key at the same time. */
    static void together() throws Exception {
        for (int round = 0; round < 4; round++) {
            fresh();
            Phone ana = new Phone("Ana", null, 1), ben = join(ana, "Ben", 5, 0), luna = join(ana, "Luna", 0, 0), eva = join(ana, "Eva", 3, 0),
                    dani = join(ana, "Dani", 6, 0), leo = join(ana, "Leo", 7, 0);
            ana.h.appoint(ben.number(), true);
            pass(600_000);
            ana.can = new HashSet<>(Arrays.asList("Luna", "Dani"));
            ben.can = new HashSet<>(Arrays.asList("Eva", "Leo"));
            luna.can = new HashSet<>(Arrays.asList("Ana"));
            eva.can = new HashSet<>(Arrays.asList("Ben"));
            ana.h.expel(dani.number());
            if (round % 2 == 1) pass(3000);
            ben.h.expel(leo.number());
            pass(600_000);
            boolean apart = !topic(ana.h.ring().get(0)).equals(topic(ben.h.ring().get(0)));
            ana.can = ben.can = luna.can = eva.can = null;
            if (round > 1) ana.restart();
            pass(3 * 3_600_000L);
            Set<String> held = new HashSet<>();
            for (Phone p : Arrays.asList(ana, ben, luna, eva)) held.add(topic(p.h.ring().get(0)));
            luna.h.write("juntos", to());
            pass(600_000);
            check(apart && held.size() == 1 && eva.texts(0).contains("juntos") && ana.texts(0).contains("juntos") && ana.h.others().size() == 3 && ben.h.others().size() == 3,
                    "two admins apart change the key, and end up with the same one (" + (round + 1) + ")");
        }
        // An admin removed while away changes the key too. The family does not follow, and the phone finds its way back or out.
        fresh();
        Phone ana = new Phone("Ana", null, 1), ben = join(ana, "Ben", 5, 0), luna = join(ana, "Luna", 0, 0), dani = join(ana, "Dani", 6, 0);
        ana.h.appoint(ben.number(), true);
        pass(600_000);
        ben.can = new HashSet<>();
        ana.h.appoint(ben.number(), false);
        pass(60_000);
        ben.h.expel(dani.number());
        pass(600_000);
        ben.can = null;
        pass(4 * 3_600_000L);
        ben.h.write("he vuelto", to(ana));
        pass(600_000);
        check(!ben.h.admin() && ana.h.others().size() == 3 && between(ana, ben).contains("he vuelto") && topic(ben.h.ring().get(0)).equals(topic(luna.h.ring().get(0))),
                "a former admin who changed the key on his own comes back to the family's");
    }

    static void receipts() throws Exception {
        fresh();
        Phone ana = new Phone("Ana", null, 1), luna = join(ana, "Luna", 0, 0), ben = join(ana, "Ben", 5, 0);
        pass(300_000);
        luna.on = false;
        List<Note> seen = new ArrayList<>();
        ana.h.write("importante", to(luna));
        pass(900_000); // Ben carries it too
        for (Phone p : Arrays.asList(ana, ben)) {
            Mail m = new Mail(p.h.peers.me);
            p.h.save();
            m.fromBytes(new Disk(p.dir, p.key).load("mail"));
            for (Note n : m.all()) if (n.to == luna.h.peers.me && (p == ana ? n.item != 0 : seen.get(0).id == n.id)) seen.add(n);
        }
        check(seen.size() == 2 && seen.get(0).id == seen.get(1).id, "a relative carries an envelope for a phone that is off");
        for (Note n : seen) for (byte[] proof : new byte[][]{new byte[16], n.lock, Keys.random(16)}) for (Phone p : Arrays.asList(ana, ben))
            tell(p, forged(Packet.GOT, luna, ByteBuffer.allocate(Packet.CHUNK).putLong(n.id).put(proof).array()));
        byte[] full = new byte[Packet.CHUNK];
        Arrays.fill(full, (byte) -1);
        for (int k = 0; k < 30; k++) for (Phone p : Arrays.asList(ana, ben)) tell(p, forged(Packet.HELLO, luna, full)); // "I have everything"
        Note copy = Note.unpack(seen.get(0).pack()); // the same envelope with something else inside
        copy.sealed = Keys.random(Note.SEALED);
        pass(60_000);
        Item i = ana.h.circle(ana.h.circle(to(luna)), "").get(0);
        check(i.reached.isEmpty(), "a forged receipt does not count as delivered");
        luna.on = true;
        tell(luna, forged(Packet.NOTE, ana, copy.pack()));
        pass(3_600_000);
        check(between(luna, ana).contains("importante") && i.reached.contains(luna.number()), "and the message still arrives, with a true receipt");
    }

    /** Who listens, and what waits from whom. The family knows, and nobody else. */
    static void signs() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), luna = join(ana, "Luna", 0, 0), ben = join(ana, "Ben", 5, 0);
        luna.h.ears = true;
        luna.h.hello();
        pass(1000);
        check(ana.h.tribe.get(luna.number()).ears && ben.h.tribe.get(luna.number()).ears && !ana.h.tribe.get(ben.number()).ears, "the family sees who is listening");
        luna.h.ears = false;
        luna.h.hello();
        pass(1000);
        check(!ana.h.tribe.get(luna.number()).ears, "and who has stopped");
        luna.h.write("a todos", to());
        luna.h.write("a ti", to(ana));
        ben.h.write("yo también", to());
        pass(60_000);
        check(ana.h.waiting(luna.number())[1] == 2 && ana.h.waiting(ben.number())[1] == 1 && ana.h.waiting(luna.number())[0] == 0 && ben.h.waiting(luna.number())[1] == 1, "each face shows what waits from that person");
        ana.h.read(0);
        check(ana.h.waiting(luna.number())[1] == 1 && ana.h.waiting(ben.number())[1] == 0, "until it is read");
        int[] told = {0, 0};
        fresh();
        Phone eva = new Phone("Eva", null, 1) {
            @Override
            public void send(Packet p, byte[] stream, int seq, Keys key) {
                if (p.type == Packet.HELLO) told[key.epoch == 0 ? 0 : 1] += p.voice[0];
                super.send(p, stream, seq, key);
            }
        };
        eva.h.ears = true;
        join(eva, "Dani", 2, 0);
        check(told[0] == 0 && told[1] > 0, "somebody at the door is not told");
    }

    /** The family changes server, and nobody has to do anything. */
    static void moving() throws Exception {
        fresh();
        String old = "a.b:8883", next = "relay.lumbre.example:8883", third = "c.d:8883";
        Phone ana = new Phone("Ana", null, 1), luna = join(ana, "Luna", 0, 0), ben = join(ana, "Ben", 5, 0);
        pass(300_000);
        check(ana.h.server().places().equals(Arrays.asList(old)), "one server, one connection");
        luna.h.move(third);
        pass(120_000);
        check(ana.h.server().number == 0 && luna.h.server().number == 0, "only an admin can move the family");
        tell(ana, forged(Packet.DIRECT, luna, envelope(luna, ana, ByteBuffer.allocate(Note.INSIDE).put((byte) 13).put(new Server(9, third, "", now).pack()).array()).pack()));
        check(ana.h.server().number == 0, "nor with a forged order");
        dead.add(next);
        ana.h.move(next);
        pass(3 * Keys.DAY);
        ana.h.write("¿seguimos?", to());
        pass(600_000);
        check(luna.texts(0).contains("¿seguimos?") && ben.texts(0).contains("¿seguimos?") && !ana.h.server().done, "a new server that does not work breaks nothing");
        ben.on = false;
        dead.remove(next);
        for (Phone p : Arrays.asList(ana, luna)) p.places();
        pass(3_600_000);
        check(luna.h.server().now.equals(next) && luna.h.server().arrived && ana.h.server().places().size() == 2, "both places, until the last one has moved");
        ana.restart();
        ana.h.write("mientras no estabas", to());
        for (int day = 0; day < 12; day++) pass(Keys.DAY);
        ben.on = true;
        ben.restart();
        pass(2 * 3_600_000);
        check(ben.texts(0).contains("mientras no estabas") && ben.h.server().now.equals(next), "a phone that was off for twelve days finds the family in the old place");
        pass(3_600_000);
        check(ana.h.server().places().equals(Arrays.asList(next)) && luna.h.server().places().equals(Arrays.asList(next)) && ben.h.server().places().equals(Arrays.asList(next)),
                "and then one connection is enough again");
        dead.add(old);
        Phone eva = join(ana, "Eva", 3, 0);
        luna.h.write("aquí se está bien", to());
        pass(600_000);
        check(ben.texts(0).contains("aquí se está bien") && eva.texts(0).contains("aquí se está bien"), "the old server can go, and newcomers never knew it");
        dead.clear();
        dead.add(next);
        ben.h.write("se ha caído", to());
        pass(600_000);
        check(luna.texts(0).contains("se ha caído") && ana.h.server().spare().equals(old), "if the new one falls, they meet again in the old one");
        dead.clear();
        ana.h.move(third);
        ana.h.move(next);
        pass(3_600_000);
        check(luna.h.server().now.equals(next) && luna.h.server().number == 3 && ben.h.server().number == 3, "a change of mind reaches everybody");
        fresh();
    }

    /** A message that falls into a broken line goes out again by itself, without waiting for the next greeting. */
    static void again() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), luna = join(ana, "Luna", 0, 0);
        pass(300_000);
        ana.on = false;
        luna.h.write("¿me oyes?", to(ana));
        ana.on = true;
        silence(10_000);
        check(ana.texts(luna.h.circle(to(ana))).contains("¿me oyes?"), "a message lost on the way comes again in seconds");
        ana.on = false;
        pass(60_000);
        luna.said.clear();
        luna.h.write("¿sigues ahí?", to(ana));
        silence(600_000);
        check(luna.said.getOrDefault(Packet.NOTE, 0) <= 3, "but nobody shouts at a phone that is off");
    }

    /** Time goes by, and nobody greets. */
    static void silence(long ms) {
        long end = now + ms;
        while (!plans.isEmpty() && (long) plans.peek()[0] <= end) {
            Object[] e = plans.poll();
            now = Math.max(now, (long) e[0]);
            ((Runnable) e[2]).run();
        }
        now = end;
    }

    static void pairs() throws Exception {
        fresh();
        Phone ana = new Phone("Ana", null, 1), luna = join(ana, "Luna", 0, 0), ben = new Phone("Ben", ana.h.invite(0), 5);
        for (long at = 0; at < 90_000; at += 500) plans.add(new Object[]{now + at, count++, (Runnable) () -> {
            byte[] junk = Keys.random(Kem.CIPHER);
            int most = Packet.CHUNK - 26;
            for (Phone[] ab : new Phone[][]{{luna, ben}, {ben, luna}}) for (int n = 0; n * most < junk.length; n++)
                tell(ab[1], forged(Packet.KEY, ab[0], ByteBuffer.allocate(Packet.CHUNK).put((byte) 3).put((byte) n).putLong(ab[0].h.peers.me).putLong(ab[1].h.peers.me)
                        .putLong(Peers.id(junk)).put(Arrays.copyOfRange(junk, n * most, Math.min(junk.length, (n + 1) * most))).array()));
        }});
        pass(900_000);
        luna.h.write("hola Ben", to(ben));
        ben.h.write("hola Luna", to(luna));
        pass(600_000);
        check(between(ben, luna).contains("hola Ben") && between(luna, ben).contains("hola Luna"), "forged pieces of a key do not keep two people apart");

        // The same without any luck: the forged half is always the first to arrive.
        Peers one = new Peers(null), two = new Peers(null);
        for (byte[] x : one.ask(two.me)) for (byte[] y : two.hear(x, now)) one.hear(y, now);
        byte[] false1 = Keys.random(Kem.CIPHER);
        int size = Packet.CHUNK - 26;
        for (int n = 0; n * size < false1.length; n++)
            one.hear(ByteBuffer.allocate(Packet.CHUNK).put((byte) 3).put((byte) n).putLong(two.me).putLong(one.me).putLong(Peers.id(false1))
                    .put(Arrays.copyOfRange(false1, n * size, Math.min(false1.length, (n + 1) * size))).array(), now);
        for (int round = 0; round < 20; round++) {
            now += 3000;
            Deque<byte[]> out = new ArrayDeque<>(one.ask(two.me));
            out.addAll(two.ask(one.me));
            while (!out.isEmpty()) {
                byte[] x = out.poll();
                now += 20;
                out.addAll(one.hear(x, now));
                out.addAll(two.hear(x, now));
            }
        }
        check(one.ready(two.me) && two.ready(one.me), "not even when the forged one always comes first");

        // A phone dies at any moment of the exchange, with whatever it had written down until then.
        int moments = 0;
        for (boolean more = true; more; ) {
            int cut = moments + 1;
            Peers a = new Peers(null), b = new Peers(null);
            byte[] kept = a.changes();
            int step = 0;
            boolean died = false;
            for (int round = 0; round < 30; round++) {
                now += 3000;
                Deque<byte[]> out = new ArrayDeque<>(a.ask(b.me));
                out.addAll(b.ask(a.me));
                while (!out.isEmpty()) {
                    byte[] x = out.poll();
                    now += 20;
                    if (++step == cut) {
                        a = new Peers(kept);
                        died = true;
                    }
                    if (step % 9 == 0) {
                        byte[] c = a.changes();
                        if (c != null) kept = c;
                    }
                    out.addAll(a.hear(x, now));
                    out.addAll(b.hear(x, now));
                }
            }
            byte[] about = {7}, text = {1, 2, 3};
            if (died) moments++;
            more = died;
            if (!a.ready(b.me) || !b.ready(a.me) || !Arrays.equals(b.crypt(false, a.me, about, a.crypt(true, b.me, about, text)), text)) throw new AssertionError("apart after dying at step " + cut);
        }
        check(moments > 20, "nor does a phone that dies at any of the " + moments + " moments of the exchange");
    }

    static void history() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), luna = join(ana, "Luna", 0, 0), ben = join(ana, "Ben", 5, 0);
        pass(300_000);
        Item lie = words(ana, now - 3_600_000, "nunca lo dije", ana, luna, ben);
        for (int kind : new int[]{Packet.DIRECT, Packet.NOTE}) {
            tell(ben, forged(kind, luna, envelope(luna, ben, inside(5, new byte[0])).pack()));
            tell(ben, forged(kind, luna, envelope(luna, ben, lie.pack()).pack()));
        }
        pass(60_000);
        check(ben.h.circles().isEmpty() && !ben.h.returning(), "nobody can hand a history to somebody who has lost nothing");
        Phone ben2 = join(ana, "", 0, ben.number());
        pass(300_000);
        pass(31 * Keys.DAY);
        tell(ben2, forged(Packet.DIRECT, luna, envelope(luna, ben2, inside(5, new byte[0])).pack()));
        tell(ben2, forged(Packet.DIRECT, luna, envelope(luna, ben2, lie.pack()).pack()));
        check(ben2.h.circles().isEmpty(), "nor to somebody who came back more than a month ago");
    }

    /** A QR is a ticket for whoever holds it, or a photo of it: the admin says who may come in. */
    static void door() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), luna = join(ana, "Luna", 0, 0);
        luna.h.write("lo que nos dijimos", to(ana));
        pass(300_000);
        ana.opens = false;
        Phone mallory = new Phone("Luna", ana.h.invite(0), 4); // a photo of the QR, used first
        pass(600_000);
        check(mallory.h.me == 0 && ana.h.knocking().size() == 1 && ana.h.knocking().get(0).name.equals("Luna"), "a QR alone lets nobody in: the admin is asked");
        ana.h.letIn(ana.h.knocking().get(0).device, false);
        pass(600_000);
        check(mallory.h.me == 0 && ana.h.others().size() == 1, "and whoever the admin does not recognise stays out");
        Phone eva = new Phone("Eva", ana.h.invite(0), 3);
        pass(120_000);
        ana.h.letIn(ana.h.knocking().get(0).device, true);
        pass(300_000);
        check(eva.h.me != 0 && ana.h.others().size() == 2, "whoever the admin recognises comes in");

        // The admin is busy, and the phone restarts meanwhile.
        Phone leo = new Phone("Leo", ana.h.invite(0), 7);
        pass(20_000);
        ana.restart();
        pass(240_000);
        check(!leo.h.lockedOut() && ana.h.knocking().size() == 1 && ana.h.knocking().get(0).name.equals("Leo"), "the question waits, and survives a restart");
        ana.h.letIn(leo.h.peers.me, true);
        pass(300_000);
        check(leo.h.me != 0 && ana.h.tribe.get(leo.h.me).animal == 7, "and a late yes is still a yes");
        ana.restart();
        check(ana.h.knocking().isEmpty(), "answered once, it is not asked again");

        // Luna's new phone: whoever scans the QR first is not Luna, and gets nothing of hers.
        Phone thief = new Phone("", ana.h.invite(luna.number()), 0);
        pass(600_000);
        check(thief.h.me == 0 && ana.h.tribe.get(luna.number()).device == luna.h.peers.me && thief.h.circles().isEmpty(),
                "a QR to give somebody their place back gives nothing until the admin says it is them");
        ana.h.letIn(ana.h.knocking().get(0).device, false);
        ana.opens = true;
        Phone luna2 = join(ana, "", 0, luna.number());
        pass(900_000);
        check(luna2.texts(luna2.h.circle(to(ana))).contains("lo que nos dijimos") && thief.h.me == 0, "and then Luna has her place and her past back");
    }

    /** Somebody calls with Clara's voice: "I have a new phone, send me the QR". */
    static void words() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), clara = join(ana, "Clara", 0, 0), ben = join(ana, "Ben", 2, 0);
        clara.h.write("just between us", to(ben));
        clara.h.write("for both", to());
        pass(300_000);
        int id = clara.number();
        byte[] good = Words.key(Words.clean("Farol, TRIGO  áncla nube"), id), bad = Words.key("farol trigo ancla nota", id);
        ana.opens = false;
        ana.apart = true;

        Phone thief = new Phone("Clara", ana.h.invite(0), 0); // as somebody new
        pass(60_000);
        long who = thief.h.peers.me;
        ana.h.letIn(who, true);
        pass(60_000);
        check(thief.h.me == 0 && ana.h.knocking().size() == 1 && !ana.h.sure(who), "somebody new cannot come in from far away, whatever the admin says");
        check(thief.h.wanted() != null && thief.h.wanted()[1] == 0, "and is told to come closer");
        ana.h.letIn(who, false);
        thief.on = false;

        thief = new Phone("", ana.h.invite(id), 0); // before Clara has any words
        pass(60_000);
        ana.h.letIn(thief.h.peers.me, true);
        thief.h.type(good);
        pass(60_000);
        check(thief.h.me == 0 && !ana.h.sure(thief.h.peers.me), "without words that the family knows, nobody comes back from far away");
        ana.h.letIn(thief.h.peers.me, false);
        thief.on = false;

        check(!clara.h.hasWords(), "Clara has no words yet");
        clara.h.words(good);
        pass(300_000);
        tell(ana, forged(Packet.DIRECT, ben, envelope(ben, ana, inside(15, ByteBuffer.allocate(44).putInt(id).putLong(now).put(bad).array())).pack()));
        ana.restart();
        Phone guess = new Phone("", ana.h.invite(id), 0);
        pass(60_000);
        long g = guess.h.peers.me;
        check(guess.h.wanted() != null && guess.h.wanted()[0] == id && guess.h.wanted()[1] == 1, "from far away, her words are asked for");
        for (int n = 1; n <= Hearth.GUESSES; n++) {
            check(ana.h.knocking().size() == 1, "try " + n);
            guess.h.type(n == 1 ? bad : Words.key("a b c " + (char) ('a' + n), id)); // the first is what a relative tried to plant
            pass(30_000);
            ana.h.letIn(g, true);
            check(guess.h.wanted() != null && guess.h.wanted()[2] == n, "a wrong try is counted once");
        }
        check(ana.h.knocking().isEmpty(), "after five, the QR is worth nothing");
        guess.h.type(good);
        pass(300_000);
        check(guess.h.me == 0 && !ana.h.sure(g), "not even with the right words");
        guess.on = false;

        // What a cheat gets Clara to type at another door does not open this one.
        Phone cheat = new Phone("", ana.h.invite(id), 0);
        pass(60_000);
        byte[] stolen = Hearth.proof(good, clara.h.peers.me, 12345);
        ana.receive(forged(Packet.DIRECT, cheat, envelope(cheat, ana, inside(17, stolen)).pack()).pack(), topic(cheat.h.ring().get(0))); // at the door
        pass(30_000);
        check(!ana.h.sure(cheat.h.peers.me), "a proof made for somebody else proves nothing");
        ana.h.letIn(cheat.h.peers.me, false);
        cheat.on = false;

        clara.on = false; // stolen
        Phone clara2 = new Phone("", ana.h.invite(id), 0);
        pass(60_000);
        clara2.h.type(bad);
        pass(30_000);
        clara2.h.type(good);
        pass(30_000);
        check(clara2.h.me == 0 && ana.h.proven(clara2.h.peers.me), "her words prove who she is, also after a mistake");
        ana.h.letIn(clara2.h.peers.me, true);
        pass(900_000);
        check(clara2.number() == id && clara2.h.hasWords(), "the admin says yes, and she is back");
        check(!ben.h.doubts().isEmpty(), "but everybody else decides for themselves");
        ben.h.confirm(id, true);
        pass(900_000);
        check(clara2.texts(Item.circle(new int[]{Math.min(id, ben.number()), Math.max(id, ben.number())})).contains("just between us"),
                "and gives her their conversations back");

        ana.apart = false;
        ana.opens = true;
        Phone eva = join(ana, "Eva", 4, 0); // comes later, and hears Clara's words from Clara
        pass(600_000);
        ana.h.appoint(eva.number(), true);
        pass(300_000);
        eva.opens = false;
        eva.apart = true;
        clara2.on = false;
        Phone clara3 = new Phone("", eva.h.invite(id), 0);
        pass(60_000);
        clara3.h.type(good);
        pass(30_000);
        check(eva.h.proven(clara3.h.peers.me), "any admin can tell, also one who came later");
    }

    /** An admin gives somebody's place to another phone of their own, and knows all that an admin's phone is told. */
    static void impostor() throws Exception {
        fresh();
        loss = 0;
        Phone bad = new Phone("Ana", null, 1), clara = join(bad, "Clara", 0, 0), ben = join(bad, "Ben", 2, 0);
        pass(300_000);
        int id = clara.number();
        byte[] key = Words.key("farol trigo ancla nube", id);
        clara.h.write("just between us", to(ben));
        clara.h.words(key);
        pass(300_000);
        Phone fake = join(bad, "", 0, id);
        fake.h.type(key);
        tell(ben, forged(Packet.DIRECT, fake, envelope(fake, ben, inside(17, Hearth.proof(key, fake.h.peers.me, ben.h.peers.me))).pack()));
        pass(900_000);
        check(fake.number() == id && !ben.h.doubts().isEmpty(), "whatever an admin does, each one is asked whether it is really them");
        check(find(fake, "just between us") == null, "and until they say yes, their conversation stays where it was");
        ben.h.write("a new secret", to(clara));
        ben.h.write("for everybody", to());
        Item said = speak(ben, to(clara), 12);
        pass(900_000);
        check(find(fake, "a new secret") == null && !fake.h.circles().stream().anyMatch(i -> i.id == said.id), "nor does it get anything new that is private");
        check(find(fake, "for everybody") != null, "though it is in the family, which is for the admin to decide");
        fake.h.write("it is me", to(ben));
        fake.h.words(Words.key("four words of mine", id));
        pass(300_000);
        check(ben.h.unproven(id) && find(ben, "it is me").guest, "what it says is marked");
        ben.h.confirm(id, false);
        ben.restart();
        pass(900_000);
        check(ben.h.unproven(id) && ben.h.doubts().isEmpty() && find(ben, "it is me").guest && find(fake, "a new secret") == null, "after a no it stays so, and is not asked again");

        // The other way round: out she goes, and back in on another phone, or as somebody new with the same name.
        bad.h.expel(id);
        pass(300_000);
        Phone fake2 = join(bad, "", 0, id);
        pass(900_000);
        check(fake2.number() == id && ben.h.doubts().size() == 1 && ben.h.unproven(id), "putting somebody out and in again does not get round the question");
        ben.h.write("another secret", to(fake2));
        Phone twin = join(bad, "clara", 0, 0);
        pass(900_000);
        check(find(fake2, "another secret") == null && ben.h.unproven(twin.number()), "nor does somebody new with her name");
        Phone eva = join(bad, "Eva", 5, 0);
        pass(300_000);
        check(!ben.h.unproven(eva.number()), "somebody with a name of their own needs no question");

        // It was really her, after all.
        ben.h.confirm(id, true);
        pass(900_000);
        check(find(fake2, "another secret") != null && find(fake2, "just between us") != null && !ben.h.unproven(id), "one yes, and all that was waiting goes");
        check(!find(ben, "it is me").guest && find(ben, "it is me").unsure, "what an earlier phone said in her name does not become hers");
    }

    /** A recording belongs to the message that named it first. */
    static void owners() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), ben = join(ana, "Ben", 2, 0), luna = join(ana, "Luna", 3, 0);
        pass(300_000);
        Item talk = speak(ana, to(ben, luna), 12);
        pass(300_000);
        Item mine = Item.unpack(talk.pack());
        mine.id = Keys.RANDOM.nextLong();
        mine.author = ben.number();
        tell(luna, forged(Packet.DIRECT, ben, envelope(ben, luna, mine.pack()).pack()));
        tell(luna, forged(Packet.DIRECT, ben, envelope(ben, luna, mine.marker().pack()).pack()));
        pass(300_000);
        check(whole(luna, talk), "nobody can claim the recording of another, and delete it with their own message");
        Item gone = luna.h.circle(talk.circle(), "").stream().filter(i -> i.id == mine.id).findFirst().orElse(null);
        check(gone == null || gone.kind == Item.DELETED, "the borrowed claim is not even shown");

        Item later = ana.h.speak(to(ben, luna));
        Item first = Item.unpack(later.pack());
        first.id = Keys.RANDOM.nextLong();
        first.author = ben.number();
        Item marker = first.marker();
        tell(luna, forged(Packet.DIRECT, ben, envelope(ben, luna, marker.pack()).pack())); // a deletion that names it, before it exists
        speak(ana, later, 12);
        pass(300_000);
        check(whole(luna, later), "nor keep it from its own message by deleting it in advance");

        ana.h.delete(ana.h.circle(talk.circle(), "").stream().filter(i -> i.id == talk.id).findFirst().get());
        pass(300_000);
        mine.id = Keys.RANDOM.nextLong();
        tell(luna, forged(Packet.DIRECT, ben, envelope(ben, luna, mine.pack()).pack()));
        luna.restart();
        check(luna.h.circle(talk.circle(), "").stream().anyMatch(i -> i.id == talk.id && i.kind == Item.DELETED), "nor make a withdrawal disappear");

        // Pieces of somebody else's making, sent before the message with the key.
        luna.on = false;
        Item real = speak(ana, to(ben, luna), 12);
        pass(1000);
        for (int n = 0; n < 12; n++) {
            Packet p = forged(Packet.TALK, ben, Keys.random(Packet.CHUNK));
            p.voice = real.voice;
            p.n = n;
            tell(luna, p);
        }
        tell(luna, forged(Packet.DIRECT, ana, envelope(ana, luna, real.pack()).pack()));
        check(luna.h.voices.clip(real.voice).have.isEmpty(), "false pieces are thrown away as soon as the key comes");
        luna.on = true;
        luna.h.hello();
        pass(900_000);
        check(whole(luna, real), "false pieces that come before the key make way for the real ones");
    }

    /** Whoever gives a history back gives what they were told, and only what came before. */
    static void givers() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), ben = join(ana, "Ben", 2, 0), luna = join(ana, "Luna", 3, 0);
        pass(300_000);
        Item ours = words(ana, now - 60_000, "entre Ana y Ben", ana, ben);
        Item all = words(ana, now - 50_000, "para todos", ana, ben, luna);
        ben.on = false;
        Phone ben2 = join(ana, "", 0, ben.number());
        pass(300_000);
        Item after = words(ana, now + 1_000, "después de volver", ana, ben, luna);
        now += 2 * Keys.SKEW;
        for (Item x : new Item[]{ours, all, after}) {
            tell(ben2, forged(Packet.DIRECT, luna, envelope(luna, ben2, inside(5, new byte[0])).pack()));
            tell(ben2, forged(Packet.DIRECT, luna, envelope(luna, ben2, x.pack()).pack()));
        }
        pass(60_000);
        List<String> back = new ArrayList<>(ben2.texts(all.circle()));
        back.addAll(ben2.texts(ours.circle()));
        check(back.contains("para todos"), "a history brings back what its giver was told");
        check(!back.contains("entre Ana y Ben"), "but not what was said where the giver was not");
        check(!back.contains("después de volver"), "nor anything newer than the return: that comes from its author");
    }

    static Item find(Phone p, String text) {
        for (Item c : p.h.circles()) for (Item i : p.h.circle(c.circle(), "")) if (i.text.equals(text)) return i;
        return null;
    }

    /** What others hand back in somebody's name waits for that person's word. */
    static void confirmed() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), ben = join(ana, "Ben", 2, 0), eve = join(ana, "Eve", 3, 0), mum = join(ana, "Mum", 4, 0);
        pass(300_000);
        mum.h.write("true words", to(ben, eve));
        mum.h.write("other words", to(ben, eve));
        pass(300_000);
        ben.on = mum.on = ana.on = false;
        ana.on = true;
        Phone ben2 = join(ana, "", 0, ben.number());
        ana.on = false;
        tell(ben2, forged(Packet.DIRECT, eve, envelope(eve, ben2, inside(5, new byte[0])).pack()));
        Item good = Item.unpack(find(eve, "true words").pack()), changed = Item.unpack(find(eve, "other words").pack());
        changed.text = "changed words";
        Item invented = words(mum, now - 60_000, "invented words", ben, eve, mum);
        for (Item i : new Item[]{good, changed, invented}) for (int twice = 0; twice < 2; twice++)
            tell(ben2, forged(Packet.DIRECT, eve, envelope(eve, ben2, i.pack()).pack()));
        for (String s : new String[]{"true words", "changed words", "invented words"})
            check(find(ben2, s) != null && find(ben2, s).unsure, "what somebody else hands back is not confirmed yet: " + s);
        ben2.restart();
        check(find(ben2, "true words").unsure, "and that is remembered");
        mum.on = ana.on = true;
        mum.h.hello();
        pass(300_000);
        mum.h.confirm(ben.number(), true); // "yes, it is him"
        pass(900_000);
        check(!find(ben2, "true words").unsure, "the author confirms their words by themselves");
        check(find(ben2, "changed words") == null && find(ben2, "other words") != null && !find(ben2, "other words").unsure, "and puts right what was changed");
        check(find(ben2, "invented words").unsure, "but never confirms what they did not say");
    }

    /** A piece of a recording or photo as any listener could make it: they all have the key. */
    static Packet piece(Phone as, Item i, int n) throws Exception {
        int size = i.media() ? Packet.BIG : Packet.CHUNK;
        javax.crypto.Cipher c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        c.init(javax.crypto.Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(i.key, "AES"),
                new javax.crypto.spec.GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(8, n).array()));
        byte[] fill = new byte[size];
        Arrays.fill(fill, (byte) 99);
        byte[] sealed = c.doFinal(fill);
        Packet p = forged(i.media() ? Packet.PIECE : Packet.TALK, as, Arrays.copyOf(sealed, size));
        p.voice = i.voice;
        p.n = n;
        p.tag = Arrays.copyOfRange(sealed, size, sealed.length);
        return p;
    }

    /** A listener puts words in the mouth of whoever is speaking. */
    static void pieces() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), eve = join(ana, "Eve", 2, 0), luna = join(ana, "Luna", 3, 0);
        pass(300_000);
        for (int early = 0; early < 2; early++) { // before the author's fingerprint, or after it
            Item talk = ana.h.speak(to());
            pass(2000);
            check(piece(eve, talk, 0).audio.length == Packet.CHUNK && luna.h.voices.clip(talk.voice).have.isEmpty(), "nothing has come yet");
            if (early == 1) luna.on = false;
            else {
                for (int n = 0; n < 12; n++) tell(luna, piece(eve, talk, n));
                check(luna.h.sound(talk, 3)[0] == 99, "false pieces come first");
            }
            speak(ana, talk, 12);
            pass(20_000);
            if (early == 1) {
                for (int n = 0; n < 12; n += 2) tell(luna, piece(eve, talk, n));
                luna.on = true;
                luna.h.hello();
            }
            Packet end = forged(Packet.OVER, eve, new byte[Packet.CHUNK]);
            end.voice = talk.voice;
            end.n = 3;
            pass(900_000);
            tell(luna, end);
            pass(900_000);
            check(whole(luna, talk), "and make way for what the author said (" + early + ")");
            tell(luna, forged(Packet.DIRECT, eve, envelope(eve, luna, inside(14, ByteBuffer.allocate(52).put(talk.voice).putInt(3).put(new byte[32]).array())).pack()));
            pass(60_000);
            check(whole(luna, talk), "nobody else can say which pieces are the true ones");
        }
        Item open = ana.h.speak(to());
        pass(2000);
        tell(luna, forged(Packet.DIRECT, eve, envelope(eve, luna, inside(14, ByteBuffer.allocate(52).put(open.voice).putInt(3).put(new byte[32]).array())).pack()));
        speak(ana, open, 12);
        pass(900_000);
        check(whole(luna, open), "not even before the author does");

        for (boolean told : new boolean[]{false, true}) { // whether the fingerprint comes before the false pieces, or after them
            luna.on = false;
            byte[] data = new byte[9000];
            Item photo = ana.h.share(Item.PHOTO, new java.io.ByteArrayInputStream(data), 9000, 100, 100, to());
            pass(60_000);
            tell(luna, forged(Packet.DIRECT, ana, envelope(ana, luna, photo.pack()).pack()));
            if (told) tell(luna, forged(Packet.DIRECT, ana, envelope(ana, luna, inside(14, ByteBuffer.allocate(52).put(photo.voice)
                    .put(ana.h.media.clip(photo.voice).seal).array())).pack()));
            for (int n = 0; n < photo.pieces(); n++) tell(luna, piece(eve, photo, n));
            luna.on = true;
            luna.h.hello();
            pass(3_600_000);
            byte[] seen = new byte[9000];
            Item got = luna.h.circle(0, "").stream().filter(i -> i.id == photo.id).findFirst().get();
            check(got.whole && luna.h.read(got, 0, seen, 0, 9000) == 9000 && Arrays.equals(seen, data), "the same for a photo");
            luna.restart();
            check(luna.h.circle(0, "").stream().anyMatch(i -> i.id == photo.id && i.whole && !i.unsure), "and it stays so");
        }
    }

    /** An approval holds while whoever made it is an admin. */
    static void approvals() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), ben = join(ana, "Ben", 2, 0), luna = join(ana, "Luna", 3, 0);
        ana.h.appoint(ben.number(), true);
        pass(300_000);
        ben.h.approve(new Approval(Integer.MAX_VALUE, "ab".repeat(32)));
        pass(300_000);
        check(luna.h.approved() != null && luna.h.approved().version == Integer.MAX_VALUE, "an admin's approval reaches everybody");
        ana.h.approve(new Approval(124, "cd".repeat(32)));
        pass(300_000);
        check(luna.h.approved().version == Integer.MAX_VALUE, "a lower version does not undo another admin's");
        Phone eva = join(ana, "Eva", 4, 0);
        pass(600_000);
        check(eva.h.approved() != null && eva.h.approved().version == Integer.MAX_VALUE, "whoever comes in later hears it from the admin who made it");
        ana.h.appoint(ben.number(), false);
        pass(300_000);
        check(luna.h.approved() != null && luna.h.approved().version == 124 && ben.h.approved().version == 124,
                "once that admin is not one, their approval counts no more, not even one for a version that will never exist");
        ana.h.approve(new Approval(123, "ef".repeat(32)));
        pass(300_000);
        check(luna.h.approved().version == 123, "an admin can step back from their own approval");
        Approval forged = new Approval(999, "00".repeat(32));
        tell(luna, forged(Packet.DIRECT, ben, envelope(ben, luna, inside(8, ByteBuffer.allocate(36).putInt(forged.version).put(new byte[32]).array())).pack()));
        pass(60_000);
        check(luna.h.approved().version == 123, "and somebody who is no longer an admin cannot approve anything");
        luna.restart();
        check(luna.h.approved() != null && luna.h.approved().version == 123 && luna.h.approved().by == ana.number(), "it is remembered with its maker");
        ben.on = false;
        ana.h.appoint(ben.number(), true);
        pass(300_000);
        check(luna.h.approved().version != 999, "what they sent while they were not an admin does not count once they are one again");
    }

    static void nonsense() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), luna = join(ana, "Luna", 0, 0), ben = join(ana, "Ben", 5, 0);
        Phone ben2 = join(ana, "", 0, ben.number()); // one who accepts histories
        pass(300_000);
        for (int size : new int[]{Packet.CHUNK, Packet.BIG}) for (int n = 0; n < 6; n++)
            tell(ana, forged(Packet.KEY, luna, ByteBuffer.allocate(size).put((byte) 2).put((byte) n).putLong(12345).putLong(0).putLong(9).array()));
        for (int type = 0; type < 64; type++) check2(Packet.unpack(forged(type, luna, new byte[Packet.BIG]).pack()) != null == (type == Packet.PIECE));
        check(true, "only pieces of photos may be large");
        for (long time : new long[]{Long.MIN_VALUE, -40 * Keys.DAY, -1, 0, Long.MAX_VALUE, now + Keys.DAY})
            tell(ana, forged(Packet.DIRECT, luna, envelope(luna, ana, words(luna, time, "x", luna, ana).pack()).pack()));
        ana.h.save();
        check(ana.h.circles().isEmpty(), "messages from impossible times are refused");
        String zero = Story.place(0, 0);
        tell(ben2, forged(Packet.DIRECT, ana, envelope(ana, ben2, inside(5, new byte[0])).pack()));
        for (String to : new String[]{String.join("", Collections.nCopies(32, "!")), String.join("", Collections.nCopies(16, "\u00ff\u00fe")), zero.replace('0', 'G')}) for (int count : new int[]{-1, 0})
            tell(ben2, forged(Packet.DIRECT, ana, envelope(ana, ben2, inside(7, ByteBuffer.allocate(68).put(zero.getBytes()).put(to.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)).putInt(count).array())).pack()));
        ben2.restart();
        Random r = new Random(11);
        for (int n = 0; n < 60_000; n++) {
            byte[] body = new byte[r.nextInt(8) == 0 ? Packet.BIG : Packet.CHUNK];
            r.nextBytes(body);
            Packet p = forged(r.nextInt(12), luna, body);
            r.nextBytes(p.voice);
            r.nextBytes(p.tag);
            p.n = r.nextInt(3) == 0 ? r.nextInt(20) : r.nextInt();
            if (p.type == Packet.KEY) ByteBuffer.wrap(body).put((byte) r.nextInt(7)).put((byte) r.nextInt(8)).putLong(luna.h.peers.me).putLong(r.nextBoolean() ? 0 : ben2.h.peers.me);
            if (p.type == Packet.DIRECT || p.type == Packet.NOTE) {
                byte[] in = new byte[Note.INSIDE];
                r.nextBytes(in);
                in[0] = (byte) r.nextInt(13);
                Phone from = r.nextBoolean() ? ana : luna; // an admin with a broken app, too
                if (in[0] == 4 || in[0] == 11 || in[0] == 8) from = luna; // but a real admin's orders are orders
                p.audio = envelope(from, ben2, in).pack();
            }
            tell(ben2, p);
            if (n % 5000 == 0) pass(2000);
        }
        ben2.restart();
        pass(300_000);
        luna.h.confirm(ben2.number(), true);
        luna.h.write("sigues ahí", to(ben2));
        pass(300_000);
        check(between(ben2, luna).contains("sigues ahí"), "sixty thousand packets of rubbish later, everything works");
        byte[] qr = ana.h.invite(0).toBytes();
        ByteBuffer.wrap(qr).putInt(4, -2_000_000_000);
        check(Keys.fromBytes(qr) == null, "a QR with a silly date is refused");
    }

    private static void check2(boolean yes) {
        if (!yes) throw new AssertionError("size");
    }

    static void floods() throws Exception {
        fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1), luna = join(ana, "Luna", 0, 0), ben = join(ana, "Ben", 5, 0);
        pass(300_000);
        luna.on = false;
        ben.h.write("para Luna", to(luna));
        for (int n = 0; n < 5000; n++) {
            Note e = new Note();
            e.salt = n;
            e.from = n % 2 == 0 ? 999 : ana.h.peers.me;
            e.to = n % 3 == 0 ? luna.h.peers.me : ben.h.peers.me;
            e.time = now;
            tell(ben, forged(Packet.NOTE, ana, e.named().pack()));
            Packet p = forged(Packet.TALK, ana, Keys.random(Packet.CHUNK));
            p.voice = Keys.random(16);
            if (n < 1000) tell(ben, p);
        }
        ben.h.save();
        int voices = new Disk(ben.dir, ben.key).names("voice-").length, mail = new Disk(ben.dir, ben.key).load("mail").length;
        check(voices <= 100 && mail < 1_000_000, "a flood fills neither memory nor disk (" + voices + " recordings, " + mail / 1000 + " KB of envelopes)");
        ana.on = false;
        luna.on = true;
        pass(1_200_000);
        check(between(luna, ben).contains("para Luna"), "nor does it push out what we have to say");
    }

    static void backlog() throws Exception {
        fresh();
        Phone ana = new Phone("Ana", null, 1), luna = join(ana, "Luna", 0, 0), ben = join(ana, "Ben", 5, 0);
        pass(300_000);
        luna.on = false;
        for (int n = 0; n < 3000; n++) {
            ana.h.write("m" + n, to(luna));
            if (n % 50 == 0) pass(1000);
        }
        ana.h.write("para todos", to());
        pass(300_000);
        check(ben.texts(0).contains("para todos"), "somebody who is off does not hold up the others" + (ben.texts(0).contains("para todos") ? "" : " (Ben is " + ben.h.me + ", knows " + ben.h.others().size() + ", pair " + ana.h.peers.ready(ben.h.peers.me) + ben.h.peers.ready(ana.h.peers.me) + ", keys " + ana.h.ring().size() + ben.h.ring().size() + ", same " + ana.h.ring().get(0).same(ben.h.ring().get(0)) + ")"));
        ana.restart();
        check(new Disk(ana.dir, ana.key).load("mail").length < 300_000, "and does not fill this phone with envelopes");
        ben.on = false;
        luna.on = true;
        long t = now;
        while (between(luna, ana).size() < 3000 && now - t < 4 * 3_600_000L) pass(10_000);
        long took = (now - t) / 60_000;
        pass(600_000);
        List<String> got = between(luna, ana);
        List<String> all3000 = new ArrayList<>();
        for (int n = 0; n < 3000; n++) all3000.add("m" + n);
        check(got.equals(all3000) && luna.texts(0).contains("para todos"),
                "three thousand messages for a phone that was off all arrive, in order, in " + took + " minutes");
        pass(3_600_000);
        boolean all = true;
        for (Item i : ana.h.circle(ana.h.circle(to(luna)), "")) all &= i.reached.contains(luna.number());
        check(all, "and the writer knows");
    }
}
