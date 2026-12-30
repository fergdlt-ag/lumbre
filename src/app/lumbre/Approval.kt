package app.lumbre

/**
 * "I have tried this version, and it is ours." Sent by an admin to each member in a sealed envelope.
 * It names the exact bytes, so nobody who breaks into GitHub, or steals the signing key, can slip in another file.
 */
class Approval(@JvmField val version: Int, @JvmField val hash: String) {
    @JvmField var by = 0  // the admin who approved it, 0 if it was kept by version 1.23
    @JvmField var at = 0L // when they said so

    fun same(a: Approval?) = a != null && a.version == version && a.hash == hash

    companion object {
        /** The start of a hash, easy to read aloud. */
        @JvmStatic
        fun code(hash: String) = hash.substring(0, 4) + " " + hash.substring(4, 8) + " " + hash.substring(8, 12) + " " + hash.substring(12, 16)
    }
}
