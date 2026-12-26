package app.lumbre;

import java.nio.ByteBuffer;

/**
 * One subject of its own, that lives in the family's memory and travels in its envelopes: outings, for example.
 * Hearth knows who everybody is and how to reach them. A part knows what it is about, and nothing of keys or roads.
 * Hearth calls these with its lock taken; what the screens call has to take it: synchronized (h).
 */
abstract class Part {
    final Hearth h;

    Part(Hearth h) {
        this.h = h;
    }

    /** Is an envelope of this kind for us? The numbers are never used twice. */
    abstract boolean knows(int kind);

    /** False if it has to wait, because something that comes before it is still on its way. */
    abstract boolean hear(int kind, Tribe.Person from, ByteBuffer b);

    /** A message has just been put in an envelope for that phone. Here goes what belongs with it. */
    void sent(long device, Item i) { }

    /** We hear this person, and could give them what they do not have yet. */
    void met(Tribe.Person p) { }

    /** A message has been deleted. Nothing of it stays. */
    void erased(Item i) { }

    /** Time to write down what has changed. */
    void save() { }
}
