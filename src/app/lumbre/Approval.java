package app.lumbre;

/**
 * "I have tried this version, and it is ours." Sent by an admin to each member in a sealed envelope.
 * It names the exact bytes, so nobody who breaks into GitHub, or steals the signing key, can slip in another file.
 */
final class Approval {
    final int version;
    final String hash;

    Approval(int version, String hash) {
        this.version = version;
        this.hash = hash;
    }

    boolean same(Approval a) {
        return a != null && a.version == version && a.hash.equals(hash);
    }

    /** The start of a hash, easy to read aloud. */
    static String code(String hash) {
        return hash.substring(0, 4) + " " + hash.substring(4, 8) + " " + hash.substring(8, 12) + " " + hash.substring(12, 16);
    }
}
