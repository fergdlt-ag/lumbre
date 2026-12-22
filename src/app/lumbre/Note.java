package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static java.nio.charset.StandardCharsets.UTF_8;

/** One written message. It fits in a single packet, so any phone can carry it for any other. */
final class Note {
    static final int TEXT = Packet.CHUNK - 8 - 8 - 8 - 1 - Packet.NAME; // 256 bytes

    long id, author, time;
    int animal;
    String name = "", text = "";
    final Set<Long> reached = new TreeSet<>(); // members known to have it
    long heard;                                // when it was last in the air

    byte[] pack() {
        return ByteBuffer.allocate(Packet.CHUNK).putLong(id).putLong(author).putLong(time).put((byte) animal)
                .put(Arrays.copyOf(name.getBytes(UTF_8), Packet.NAME)).put(Arrays.copyOf(text.getBytes(UTF_8), TEXT)).array();
    }

    static Note unpack(byte[] raw) {
        ByteBuffer b = ByteBuffer.wrap(raw);
        Note n = new Note();
        n.id = b.getLong();
        n.author = b.getLong();
        n.time = b.getLong();
        n.animal = b.get() & 0xff;
        byte[] name = new byte[Packet.NAME], text = new byte[TEXT];
        b.get(name).get(text);
        n.name = new String(name, UTF_8).replaceAll("\\p{Cc}", "");
        n.text = new String(text, UTF_8).replaceAll("[\\p{Cc}&&[^\n]]", "");
        return n;
    }

    /** Cuts a long text into pieces that fit, at a space where possible. */
    static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        for (s = s.trim(); !s.isEmpty(); ) {
            String piece = s;
            while (piece.getBytes(UTF_8).length > TEXT) piece = piece.substring(0, piece.offsetByCodePoints(piece.length(), -1));
            int space = piece.lastIndexOf(' ');
            if (piece.length() < s.length() && space > piece.length() / 2) piece = piece.substring(0, space);
            out.add(piece.trim());
            s = s.substring(piece.length()).trim();
        }
        return out;
    }
}
