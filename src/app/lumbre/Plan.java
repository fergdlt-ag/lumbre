package app.lumbre;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** The way somebody wants to walk, from a GPX file, with its heights. Two hundred points at the same distance: enough to draw it, and light to send. */
final class Plan {
    static final int COUNT = 200, SHEET = 20, SHEETS = COUNT / SHEET, SIZE = 3 + SHEET * 10;
    static final short NONE = Short.MIN_VALUE; // a file without heights
    private static final int MOST = 200_000;

    String name = "";                          // only while it is read
    final int[][] points = new int[COUNT][];   // latitude and longitude, in millionths of a degree
    final short[] high = new short[COUNT];     // metres above the sea
    final double[] far = new double[COUNT];    // metres from the start

    private Plan() { }

    /** Metres. */
    static double between(double lat, double lon, double lat2, double lon2) {
        double x = (lon2 - lon) * Math.cos(Math.toRadians((lat + lat2) / 2)), y = lat2 - lat;
        return Math.sqrt(x * x + y * y) * 111_195;
    }

    static double between(int[] a, int[] b) {
        return between(a[0] / 1e6, a[1] / 1e6, b[0] / 1e6, b[1] / 1e6);
    }

    /** From a file made by somebody else: nothing in it is believed. */
    static Plan read(InputStream in) throws IOException {
        List<double[]> track = new ArrayList<>(), route = new ArrayList<>();
        String[] name = {""};
        DefaultHandler h = new DefaultHandler() {
            private double[] now;
            private final StringBuilder text = new StringBuilder();

            @Override
            public InputSource resolveEntity(String a, String b) {
                return new InputSource(new java.io.StringReader("")); // never fetches anything
            }

            @Override
            public void startElement(String u, String l, String q, Attributes a) throws SAXException {
                text.setLength(0);
                boolean t = q.endsWith("trkpt");
                if (!t && !q.endsWith("rtept")) return;
                try {
                    now = new double[]{Double.parseDouble(a.getValue("lat")), Double.parseDouble(a.getValue("lon")), Double.NaN};
                } catch (RuntimeException e) {
                    throw new SAXException(e);
                }
                if (!(Math.abs(now[0]) <= 90 && Math.abs(now[1]) <= 180)) throw new SAXException("no such place");
                if (track.size() + route.size() >= MOST) throw new SAXException("too long");
                (t ? track : route).add(now);
            }

            @Override
            public void characters(char[] c, int from, int n) {
                if (text.length() < 200) text.append(c, from, Math.min(n, 200));
            }

            @Override
            public void endElement(String u, String l, String q) {
                if (q.endsWith("trkpt") || q.endsWith("rtept")) now = null;
                else if (q.endsWith("ele") && now != null) try {
                    now[2] = Double.parseDouble(text.toString().trim());
                } catch (NumberFormatException e) {
                    now[2] = Double.NaN;
                } else if (q.equals("name") && now == null && name[0].isEmpty()) name[0] = text.toString().trim();
                text.setLength(0);
            }
        };
        try {
            SAXParserFactory.newInstance().newSAXParser().parse(in, h);
        } catch (SAXException | javax.xml.parsers.ParserConfigurationException e) {
            throw new IOException(e);
        }
        Plan p = of(track.isEmpty() ? route : track);
        if (p != null) p.name = name[0];
        return p;
    }

    /** Null if it goes nowhere. */
    static Plan of(List<double[]> all) {
        double total = 0;
        for (int i = 1; i < all.size(); i++) total += between(all.get(i - 1)[0], all.get(i - 1)[1], all.get(i)[0], all.get(i)[1]);
        if (!(total > 50) || total > 1_000_000) return null;
        Plan p = new Plan();
        int i = 1;
        double before = 0;
        for (int n = 0; n < COUNT; n++) {
            double want = total * n / (COUNT - 1);
            double[] a = all.get(i - 1), b = all.get(i);
            double leg = between(a[0], a[1], b[0], b[1]);
            while (before + leg < want && i < all.size() - 1) {
                before += leg;
                a = b;
                b = all.get(++i);
                leg = between(a[0], a[1], b[0], b[1]);
            }
            double part = leg == 0 ? 0 : Math.max(0, Math.min(1, (want - before) / leg)), h = a[2] + (b[2] - a[2]) * part;
            p.points[n] = new int[]{(int) Math.round((a[0] + (b[0] - a[0]) * part) * 1e6), (int) Math.round((a[1] + (b[1] - a[1]) * part) * 1e6)};
            p.high[n] = Double.isNaN(h) || Math.abs(h) > 9000 ? NONE : (short) Math.round(h);
        }
        int peak = 0; // between two of our points, but it is the one that everybody knows
        double way = 0, there = 0;
        for (int k = 0; k < all.size(); k++) {
            if (k > 0) way += between(all.get(k - 1)[0], all.get(k - 1)[1], all.get(k)[0], all.get(k)[1]);
            if (!(all.get(k)[2] > all.get(peak)[2])) continue;
            peak = k;
            there = way;
        }
        double[] t = all.get(peak);
        int n = (int) Math.round(there / total * (COUNT - 1));
        if (Math.abs(t[2]) <= 9000 && p.high[n] != NONE) {
            p.points[n] = new int[]{(int) Math.round(t[0] * 1e6), (int) Math.round(t[1] * 1e6)};
            p.high[n] = (short) Math.round(t[2]);
        }
        p.measure();
        return p;
    }

    private void measure() {
        for (int n = 1; n < COUNT; n++) far[n] = far[n - 1] + between(points[n - 1], points[n]);
    }

    /** Heights all along? */
    boolean steep() {
        for (short h : high) if (h == NONE) return false;
        return true;
    }

    int top() {
        int best = 0;
        for (int n = 1; n < COUNT; n++) if (high[n] > high[best]) best = n;
        return best;
    }

    /** Metres still to climb from there. Ups and downs of less than ten metres are only noise. */
    int climb(int from) {
        double sum = 0, low = high[from];
        for (int n = from + 1; n < COUNT; n++) {
            if (high[n] < low) low = high[n];
            else if (high[n] >= low + 10) {
                sum += high[n] - low;
                low = high[n];
            }
        }
        return (int) sum;
    }

    /**
     * How far along the plan they are, or -1 while they are not on it. Many ways go up and come back by the same path,
     * so the nearest point is not enough: it follows them from the start.
     */
    int at(Iterable<int[]> walked) {
        int i = -1;
        for (int[] p : walked) {
            int best = -1;
            double least = 250;
            if (i >= 0) for (int n = Math.max(0, i - 3); n < Math.min(COUNT, i + 25); n++) {
                double d = between(p, points[n]);
                if (d < least) {
                    least = d;
                    best = n;
                }
            }
            if (best < 0) { // at the start, or back after a long way round
                double[] d = new double[COUNT];
                for (int n = Math.max(0, i); n < COUNT; n++) least = Math.min(least, d[n] = between(p, points[n]));
                for (int n = Math.max(0, i); n < COUNT && best < 0; n++) if (d[n] < 250 && d[n] <= least + 50) best = n;
            }
            if (best >= 0) i = best;
        }
        return i;
    }

    // It travels in ten sheets.

    byte[] sheet(int s) {
        ByteBuffer b = ByteBuffer.allocate(SIZE).put((byte) SHEETS).put((byte) s).put((byte) SHEET);
        for (int n = s * SHEET; n < (s + 1) * SHEET; n++) b.putInt(points[n][0]).putInt(points[n][1]).putShort(high[n]);
        return b.array();
    }

    /** Which sheet this is, or -1 if it is none. */
    static int which(byte[] raw) {
        if (raw.length != SIZE || raw[0] != SHEETS || raw[1] < 0 || raw[1] >= SHEETS || raw[2] != SHEET) return -1;
        ByteBuffer b = ByteBuffer.wrap(raw, 3, SIZE - 3);
        while (b.hasRemaining()) {
            boolean real = Route.real(b.getInt(), b.getInt());
            short h = b.getShort();
            if (!real || h != NONE && Math.abs(h) > 9000) return -1;
        }
        return raw[1];
    }

    /** Null until all of them are here. */
    static Plan join(byte[][] sheets) {
        Plan p = new Plan();
        for (int s = 0; s < SHEETS; s++) {
            if (sheets[s] == null) return null;
            ByteBuffer b = ByteBuffer.wrap(sheets[s], 3, SIZE - 3);
            for (int n = s * SHEET; n < (s + 1) * SHEET; n++) {
                p.points[n] = new int[]{b.getInt(), b.getInt()};
                p.high[n] = b.getShort();
            }
        }
        p.measure();
        return p;
    }
}
