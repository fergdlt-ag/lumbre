package app.lumbre;

import java.util.Collections;

import static app.lumbre.CoreTest.check;
import static app.lumbre.TribeTest.Phone;
import static app.lumbre.TribeTest.pass;

/** One phone in several tribes: for Hearth they are simply two phones, and nothing may pass from one to the other. */
final class TribesTest {
    static void run() throws Exception {
        TribeTest.air.clear();
        TribeTest.plans.clear();
        Phone ana = new Phone("Ana", null, 0), ben = TribeTest.join(ana, "Ben", 1, 0);
        Phone ben2 = new Phone("Ben", null, 1), ana2 = TribeTest.join(ben2, "Ana", 0, 0);
        pass(120_000);
        check(ana.h.peers.me != ana2.h.peers.me && ana.h.me != ana2.h.me, "in each tribe we are somebody else, so nobody can tell that it is the same phone");
        check(ben2.h.admin() && !ben.h.admin(), "and an admin only where we are one");
        ana.h.write("casa", Hearth.nobody());
        ana2.h.write("futbol", Hearth.nobody());
        ana2.h.write("solo tu", Collections.singleton(ben2.h.me));
        pass(120_000);
        check(ben.texts(0).equals(Collections.singletonList("casa")) && ben2.texts(0).equals(Collections.singletonList("futbol")), "words stay in their tribe");
        check(ben.h.fresh(true) == 1 && ben.h.fresh(ana.h.me) == 0 && ben2.h.fresh(true) == 1 && ben2.h.fresh(ana2.h.me) == 1, "what is for all and what is private wait apart");
        // An envelope of one tribe, carried to the other by somebody who is in both.
        int before = ben.h.circles().size();
        for (Note n : ana2.h.mail.all()) {
            Packet p = new Packet();
            p.type = Packet.NOTE;
            p.member = ana.h.peers.me;
            p.time = ana.now();
            p.audio = n.pack();
            ana.send(p, Keys.random(16), 0, ana.h.ring().get(0));
        }
        pass(60_000);
        check(ben.h.circles().size() == before && ben.h.tribe.people().size() == 2, "nor can anybody carry an envelope across");
        ben.h.read(0);
        ben2.h.read(ben2.h.circle(Collections.singleton(ana2.h.me)));
        check(ben.h.fresh(true) == 0 && ben2.h.fresh(true) == 1 && ben2.h.fresh(ana2.h.me) == 0, "and each is read where it is");
    }
}
