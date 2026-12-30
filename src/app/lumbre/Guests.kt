package app.lumbre

/**
 * Who holds our few Bluetooth places. Anybody may connect, since there is no pairing, but only the family can make a packet that
 * opens. Whoever has not sent one yet is a stranger: they get few places, and for a short time, so that they cannot keep the family out.
 */
class Guests<L : Any> {
    private val strangers = LinkedHashMap<L, Long>() // since when, the oldest first
    private val family = ArrayList<L>()

    /** Is there a place, or a stranger who has had time enough? */
    @Synchronized
    fun room(now: Long) = strangers.size < STRANGERS && strangers.size + family.size < MOST ||
        strangers.isNotEmpty() && now - strangers.values.first() >= SOON

    /** Somebody connects. Returns whom to hang up on: nobody, a stranger who makes way, or the newcomer. Null means nobody. */
    @Synchronized
    fun enter(l: L, now: Long): L? {
        if (!room(now)) return l
        var out: L? = null
        if (strangers.size >= STRANGERS || strangers.size + family.size >= MOST) {
            out = strangers.keys.first()
            strangers.remove(out)
        }
        strangers[l] = now
        return out
    }

    /** They have sent something that only the family can make. True the first time. */
    @Synchronized
    fun prove(l: L) = strangers.remove(l) != null && family.add(l)

    @Synchronized
    fun stranger(l: L) = l in strangers

    @Synchronized
    fun leave(l: L) {
        strangers.remove(l)
        family.remove(l)
    }

    /** Strangers do not count. */
    @Synchronized
    fun count() = family.size

    companion object {
        const val MOST = 6 // the radio cannot hold many more
        const val STRANGERS = 3
        const val PROVE = 30_000L
        const val SOON = 5_000L
    }
}
