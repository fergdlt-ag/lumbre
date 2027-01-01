package app.lumbre

import java.nio.ByteBuffer

/**
 * One subject of its own, that lives in the family's memory and travels in its envelopes: outings, for example.
 * Hearth knows who everybody is and how to reach them. A part knows what it is about, and nothing of keys or roads.
 * Hearth calls these with its lock taken; what the screens call has to take it: synchronized(h).
 */
abstract class Part(@JvmField protected val h: Hearth) {
    /** Is an envelope of this kind for us? The numbers are never used twice. */
    abstract fun knows(kind: Int): Boolean

    /** False if it has to wait, because something that comes before it is still on its way. */
    abstract fun hear(kind: Int, from: Tribe.Person?, b: ByteBuffer): Boolean

    /** A message has just been put in an envelope for that phone. Here goes what belongs with it. */
    open fun sent(device: Long, i: Item) {}

    /** An envelope of ours is in the hands of whoever it was for. */
    open fun delivered(n: Note) {}

    /** We hear this person, and could give them what they do not have yet. */
    open fun met(p: Tribe.Person) {}

    /** A message has been deleted. Nothing of it stays. */
    open fun erased(i: Item) {}

    /** Time to write down what has changed. */
    open fun save() {}

    /** Only to somebody else who is in the tribe, whose phone we know, and with whom we share a key. */
    protected fun trusted(p: Tribe.Person?) = p != null && p.id != h.me && !p.gone && !h.unproven.contains(p.device) && h.peers.ready(p.device)
}
