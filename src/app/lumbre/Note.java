package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * One written message, for everybody or for one person. It fits in a single packet, so any phone can carry it for
 * any other. Private ones stay sealed on the way and on the phones that carry them.
 */
final class Note {
    static final int TEXT = Packet.CHUNK - 8 - 8 - 8 - 1 - Packet.NAME; // 256 bytes
    static final int SEALED = TEXT - 8, PRIVATE = SEALED - 16;                  // 232 of them if private
    private static final int TO_ONE = 128;

    long id, author, time, to; // to: 0 for everybody
    byte[] sealed;             // only if private
    int animal;
    String name = "", text = "";
    final Set<Long> reached = new TreeSet<>(); // members known to have it
    long heard;                                // when it was last in the air

    byte[] pack() {
        ByteBuffer b = ByteBuffer.allocate(Packet.CHUNK).putLong(id).putLong(author).putLong(time)
                .put((byte) (to == 0 ? animal : animal | TO_ONE)).put(Arrays.copyOf(name.getBytes(UTF_8), Packet.NAME));
        if (to == 0) b.put(Arrays.copyOf(text.getBytes(UTF_8), TEXT));
        else b.putLong(to).put(sealed);
        return b.array();
    }

    /** Names this note, and nothing else, for its own private key. */
    byte[] about() {
        return ByteBuffer.allocate(33).put((byte) 'n').putLong(author).putLong(to).putLong(id).putLong(time).array();
    }

    static String clean(byte[] text) {
        return new String(text, UTF_8).replaceAll("[\\p{Cc}&&[^\n]]", "");
    }

    static Note unpack(byte[] raw) {
        ByteBuffer b = ByteBuffer.wrap(raw);
        Note n = new Note();
        n.id = b.getLong();
        n.author = b.getLong();
        n.time = b.getLong();
        int kind = b.get();
        n.animal = kind & ~TO_ONE & 255;
        byte[] name = new byte[Packet.NAME];
        b.get(name);
        n.name = new String(name, UTF_8).replaceAll("\\p{Cc}", "");
        if ((kind & TO_ONE) != 0) {
            n.to = b.getLong();
            b.get(n.sealed = new byte[SEALED]);
        } else {
            byte[] text = new byte[TEXT];
            b.get(text);
            n.text = clean(text);
        }
        return n;
    }

    /** Cuts a long text into pieces that fit, at a space where possible. */
    static List<String> split(String s, int most) {
        List<String> out = new ArrayList<>();
        for (s = s.trim(); !s.isEmpty(); ) {
            String piece = s;
            while (piece.getBytes(UTF_8).length > most) piece = piece.substring(0, piece.offsetByCodePoints(piece.length(), -1));
            int space = piece.lastIndexOf(' ');
            if (piece.length() < s.length() && space > piece.length() / 2) piece = piece.substring(0, space);
            out.add(piece.trim());
            s = s.substring(piece.length()).trim();
        }
        return out;
    }
}
