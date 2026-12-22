package app.lumbre;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "I have tried this version, and it is ours." Written by the guardian to each member as a private message.
 * It names the exact bytes, so nobody who breaks into GitHub, or steals the signing key, can slip in another file.
 */
final class Approval {
    private static final Pattern FORM = Pattern.compile("lumbre-update ([1-9][0-9]{0,8}) ([0-9a-f]{64})");

    final int version;
    final String hash;

    Approval(int version, String hash) {
        this.version = version;
        this.hash = hash;
    }

    static Approval parse(String text) {
        Matcher m = FORM.matcher(text == null ? "" : text);
        return m.matches() ? new Approval(Integer.parseInt(m.group(1)), m.group(2)) : null;
    }

    @Override
    public String toString() {
        return "lumbre-update " + version + " " + hash;
    }

    /** The start of a hash, easy to read aloud. */
    static String code(String hash) {
        return hash.substring(0, 4) + " " + hash.substring(4, 8) + " " + hash.substring(8, 12) + " " + hash.substring(12, 16);
    }
}
