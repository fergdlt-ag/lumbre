package app.lumbre;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Draws and reads the invitation QR code.
 * It is a standard code (version 5, error level M, mask 0), so any scanner sees a valid QR,
 * but we only ever read our own, which keeps the reader small enough to check by eye.
 */
final class Qr {
    static final int N = 37, MAX = 84;                      // modules per side, bytes of payload
    private static final int BLOCKS = 2, DATA = 43, ECC = 24, WORD = DATA + ECC;
    private static final int FORMAT = 0b101010000010010;    // level M, mask 0
    private static final int[] EXP = new int[512], LOG = new int[256];

    static {
        for (int i = 0, x = 1; i < 255; i++) {
            EXP[i] = EXP[i + 255] = x;
            LOG[x] = i;
            x = x << 1 ^ (x > 127 ? 0x11d : 0);
        }
    }

    private static int mul(int a, int b) {
        return a == 0 || b == 0 ? 0 : EXP[LOG[a] + LOG[b]];
    }

    // ---------------------------------------------------------------- drawing

    static boolean[][] draw(byte[] payload) {
        if (payload.length > MAX) throw new IllegalArgumentException("too long");
        byte[] data = new byte[BLOCKS * DATA];
        int n = payload.length;
        data[0] = (byte) (0x40 | n >> 4);                    // "bytes follow", then the length
        data[1] = (byte) (n << 4);
        for (int i = 0; i < n; i++) {
            data[i + 1] |= (byte) ((payload[i] & 255) >> 4);
            data[i + 2] = (byte) (payload[i] << 4);
        }
        for (int i = n + 2, k = 0; i < data.length; i++) data[i] = (byte) (k++ % 2 == 0 ? 0xEC : 0x11);

        int[] gen = {1};
        for (int i = 0; i < ECC; i++) {
            int[] g = new int[gen.length + 1];
            for (int j = 0; j < gen.length; j++) {
                g[j] ^= gen[j];
                g[j + 1] ^= mul(gen[j], EXP[i]);
            }
            gen = g;
        }
        int[] all = new int[BLOCKS * WORD];
        for (int b = 0; b < BLOCKS; b++) {
            int[] r = new int[WORD];
            for (int i = 0; i < DATA; i++) all[i * BLOCKS + b] = r[i] = data[b * DATA + i] & 255;
            for (int i = 0; i < DATA; i++) {
                int f = r[i];
                for (int j = 0; j <= ECC; j++) r[i + j] ^= mul(gen[j], f);
            }
            for (int i = 0; i < ECC; i++) all[(DATA + i) * BLOCKS + b] = r[DATA + i];
        }

        boolean[][] m = new boolean[N][N];
        for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) if (fixed(x, y)) m[y][x] = pattern(x, y);
        int[] bit = {0};
        walk((x, y) -> {
            int i = bit[0]++;
            boolean on = i < all.length * 8 && (all[i / 8] >> 7 - i % 8 & 1) == 1;
            m[y][x] = on ^ (x + y) % 2 == 0;
        });
        return m;
    }

    /** Modules that are the same in every invitation. */
    private static boolean fixed(int x, int y) {
        return x < 9 && y < 9 || x > N - 9 && y < 9 || x < 9 && y > N - 9 || x == 6 || y == 6
                || Math.abs(x - 30) < 3 && Math.abs(y - 30) < 3;
    }

    private static boolean pattern(int x, int y) {
        if (Math.abs(x - 30) < 3 && Math.abs(y - 30) < 3) return Math.max(Math.abs(x - 30), Math.abs(y - 30)) != 1;
        for (int[] c : new int[][]{{3, 3}, {N - 4, 3}, {3, N - 4}}) {
            int d = Math.max(Math.abs(x - c[0]), Math.abs(y - c[1]));
            if (d < 5) return d != 2 && d != 4;
        }
        if (x == 6 || y == 6) return (x + y) % 2 == 0;
        if (x == 8 && y == N - 8) return true;
        int i = y == 8 ? (x < 6 ? 14 - x : x < 9 ? 15 - x : N - 1 - x)        // bit number, copy by copy
                : y < 9 ? (y < 6 ? y : y - 1) : 14 - (N - 1 - y);
        return (FORMAT >> i & 1) == 1;
    }

    private interface Visit {
        void at(int x, int y);
    }

    /** Two columns at a time, right to left, snaking up and down. */
    private static void walk(Visit v) {
        for (int right = N - 1, up = 1; right > 0; right -= 2, up ^= 1) {
            if (right == 6) right--;
            for (int i = 0; i < N; i++) {
                int y = up == 1 ? N - 1 - i : i;
                for (int x = right; x > right - 2; x--) if (!fixed(x, y)) v.at(x, y);
            }
        }
    }

    // ---------------------------------------------------------------- reading

    /** Finds and reads an invitation in a grey camera picture, or returns null. */
    static byte[] read(byte[] grey, int stride, int w, int h) {
        boolean[] dark = threshold(grey, stride, w, h);
        List<float[]> eyes = eyes(dark, w, h);
        for (int a = 0; a < eyes.size(); a++) for (int b = 0; b < eyes.size(); b++) for (int c = b + 1; c < eyes.size(); c++) {
            if (a == b || a == c) continue;
            float[] o = eyes.get(a), p = eyes.get(b), q = eyes.get(c);
            float s = (o[2] + p[2] + q[2]) / 3;
            float ux = p[0] - o[0], uy = p[1] - o[1], vx = q[0] - o[0], vy = q[1] - o[1];
            double lu = Math.hypot(ux, uy), lv = Math.hypot(vx, vy);
            if (lu < 15 * s || lv < 15 * s || lu > 2 * lv || lv > 2 * lu) continue;
            if (Math.abs(ux * vx + uy * vy) > .5 * lu * lv) continue;   // the corner should be nearly square
            byte[] r = ux * vy - uy * vx > 0 ? sample(dark, w, h, o, p, q) : sample(dark, w, h, o, q, p);
            if (r != null) return r;
        }
        return null;
    }

    /** Dark or light, compared with the neighbourhood, so shadows and glare do little harm. */
    private static boolean[] threshold(byte[] g, int stride, int w, int h) {
        int[] sum = new int[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) for (int x = 0, row = 0; x < w; x++) {
            row += g[y * stride + x] & 255;
            sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row;
        }
        boolean[] d = new boolean[w * h];
        int r = Math.max(8, Math.min(w, h) / 12);
        for (int y = 0; y < h; y++) {
            int t = Math.max(0, y - r) * (w + 1), b = Math.min(h, y + r + 1) * (w + 1), rows = b / (w + 1) - t / (w + 1);
            for (int x = 0; x < w; x++) {
                int l = Math.max(0, x - r), e = Math.min(w, x + r + 1);
                int mean = (sum[b + e] - sum[b + l] - sum[t + e] + sum[t + l]) / (rows * (e - l));
                d[y * w + x] = (g[y * stride + x] & 255) < mean - 4;
            }
        }
        return d;
    }

    /** The three big corner squares: dark-light-dark-light-dark in proportion 1:1:3:1:1. Each is {x, y, module}. */
    private static List<float[]> eyes(boolean[] d, int w, int h) {
        List<float[]> found = new ArrayList<>();                 // {x, y, module, votes}
        for (int y = 0; y < h; y += 2) {
            int[] run = new int[5];
            for (int x = 0; x <= w; x++) {
                if (x < w && x > 0 && d[y * w + x] == d[y * w + x - 1]) {
                    run[4]++;
                    continue;
                }
                if (x > 0 && d[y * w + x - 1] && eye(run)) {
                    float cx = x - run[4] - run[3] - run[2] / 2f;
                    float[] v = cross(d, w, h, (int) cx, y, 0, 1);
                    float[] u = v == null ? null : cross(d, w, h, (int) cx, (int) v[0], 1, 0);
                    if (u != null) vote(found, u[0], v[0], (u[1] + v[1]) / 2);
                }
                System.arraycopy(run, 1, run, 0, 4);
                run[4] = 1;
            }
        }
        found.removeIf(e -> e[3] < 2);
        found.sort((a, b) -> Float.compare(b[3], a[3]));
        return found.subList(0, Math.min(7, found.size()));
    }

    private static boolean eye(int[] r) {
        float m = (r[0] + r[1] + r[2] + r[3] + r[4]) / 7f, t = m * .6f;
        return r[0] > 0 && m >= 1.4 && Math.abs(r[0] - m) < t && Math.abs(r[1] - m) < t && Math.abs(r[2] - 3 * m) < 3 * t
                && Math.abs(r[3] - m) < t && Math.abs(r[4] - m) < t;
    }

    /** Checks the same proportions along another line. Returns {centre, module size} or null. */
    private static float[] cross(boolean[] d, int w, int h, int x, int y, int dx, int dy) {
        int[] r = new int[5];
        int end = dx == 1 ? w : h, at = dx == 1 ? x : y, step = dx == 1 ? 1 : w, base = y * w + x - at * step, hi = 0;
        if (!d[base + at * step]) return null;
        for (int side = -1; side < 2; side += 2) {
            int i = at + (side + 1) / 2;
            for (int k = 0; k < 3; k++) {
                while (i >= 0 && i < end && d[base + i * step] == (k % 2 == 0)) {
                    r[2 + side * k]++;
                    i += side;
                }
                if (k == 0) hi = i;
            }
        }
        return eye(r) ? new float[]{hi - r[2] / 2f, (r[0] + r[1] + r[2] + r[3] + r[4]) / 7f} : null;
    }

    private static void vote(List<float[]> found, float x, float y, float s) {
        for (float[] f : found) {
            if (Math.hypot(f[0] - x, f[1] - y) > 2 * f[2]) continue;
            float n = f[3]++;
            f[0] += (x - f[0]) / (n + 1);
            f[1] += (y - f[1]) / (n + 1);
            f[2] += (s - f[2]) / (n + 1);
            return;
        }
        found.add(new float[]{x, y, s, 1});
    }

    /** o = top left, p = top right, q = bottom left. The small fourth square corrects the perspective. */
    private static byte[] sample(boolean[] d, int w, int h, float[] o, float[] p, float[] q) {
        float ax = (p[0] - o[0]) / 30, ay = (p[1] - o[1]) / 30, bx = (q[0] - o[0]) / 30, by = (q[1] - o[1]) / 30;
        float gx = o[0] + 27 * (ax + bx), gy = o[1] + 27 * (ay + by);   // where it should be if seen flat
        List<float[]> guesses = new ArrayList<>();                      // {x, y, score}
        for (float i = -7; i <= 7; i += .25f) for (float j = -7; j <= 7; j += .25f) {
            float x = gx + i * ax + j * bx, y = gy + i * ay + j * by;
            int score = 0;
            for (int m = -2; m < 3; m++) for (int n = -2; n < 3; n++) {
                boolean want = Math.max(Math.abs(m), Math.abs(n)) != 1;
                if (at(d, w, h, x + m * ax + n * bx, y + m * ay + n * by) == want) score++;
            }
            if (score > 21) guesses.add(new float[]{x, y, score * 4 - Math.abs(i) - Math.abs(j)});
        }
        guesses.sort((s, t) -> Float.compare(t[2], s[2]));
        List<float[]> tries = new ArrayList<>();
        for (float[] g : guesses) {                                     // centre of each cluster of hits
            boolean near = false;
            for (float[] t : tries) near |= Math.hypot(t[0] - g[0], t[1] - g[1]) < 1.5 * o[2];
            if (near || tries.size() == 6) continue;
            float sx = 0, sy = 0, k = 0;
            for (float[] f : guesses) if (Math.hypot(f[0] - g[0], f[1] - g[1]) < 1.2 * o[2]) {
                sx += f[0];
                sy += f[1];
                k++;
            }
            tries.add(new float[]{sx / k, sy / k});
        }
        tries.add(new float[]{gx, gy});
        for (float[] t : tries) {
            double[] m = perspective(o, p, q, t);
            if (m == null) continue;
            int[] all = new int[BLOCKS * WORD], bit = {0};
            walk((x, y) -> {
                int i = bit[0]++;
                double u = x + .5, v = y + .5, z = m[6] * u + m[7] * v + 1;
                boolean on = at(d, w, h, (float) ((m[0] * u + m[1] * v + m[2]) / z), (float) ((m[3] * u + m[4] * v + m[5]) / z));
                if (i < all.length * 8 && on ^ (x + y) % 2 == 0) all[i / 8] |= 128 >> i % 8;
            });
            byte[] r = decode(all);
            if (r != null) return r;
        }
        return null;
    }

    private static boolean at(boolean[] d, int w, int h, float x, float y) {
        return x >= 0 && y >= 0 && x < w && y < h && d[(int) y * w + (int) x];
    }

    /** Solves the eight unknowns that map module positions to picture positions, from four known points. */
    private static double[] perspective(float[] o, float[] p, float[] q, float[] a) {
        double[][] from = {{3.5, 3.5}, {33.5, 3.5}, {3.5, 33.5}, {30.5, 30.5}}, e = new double[8][];
        float[][] to = {o, p, q, a};
        for (int i = 0; i < 4; i++) {
            double u = from[i][0], v = from[i][1], x = to[i][0], y = to[i][1];
            e[2 * i] = new double[]{u, v, 1, 0, 0, 0, -u * x, -v * x, x};
            e[2 * i + 1] = new double[]{0, 0, 0, u, v, 1, -u * y, -v * y, y};
        }
        for (int c = 0; c < 8; c++) {
            int best = c;
            for (int r = c; r < 8; r++) if (Math.abs(e[r][c]) > Math.abs(e[best][c])) best = r;
            double[] t = e[c];
            e[c] = e[best];
            e[best] = t;
            if (Math.abs(e[c][c]) < 1e-9) return null;
            for (int r = 0; r < 8; r++) if (r != c) {
                double f = e[r][c] / e[c][c];
                for (int k = c; k < 9; k++) e[r][k] -= f * e[c][k];
            }
        }
        double[] m = new double[8];
        for (int i = 0; i < 8; i++) m[i] = e[i][8] / e[i][i];
        return m;
    }

    private static byte[] decode(int[] all) {
        int[] data = new int[BLOCKS * DATA];
        for (int b = 0; b < BLOCKS; b++) {
            int[] r = new int[WORD];
            for (int i = 0; i < WORD; i++) r[i] = all[i * BLOCKS + b];
            if (!repair(r)) return null;
            System.arraycopy(r, 0, data, b * DATA, DATA);
        }
        int n = (data[0] & 15) << 4 | data[1] >> 4;
        if (data[0] >> 4 != 4 || n > MAX) return null;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) out[i] = (byte) (data[i + 1] << 4 | data[i + 2] >> 4);
        return out;
    }

    /** Reed-Solomon: mends up to 12 wrong bytes per block, or returns false. */
    private static boolean repair(int[] r) {
        int[] syn = new int[ECC];
        if (!syndromes(r, syn)) return true;
        int[] loc = new int[ECC + 1], old = new int[ECC + 1];            // Berlekamp-Massey
        loc[0] = old[0] = 1;
        int len = 0, gap = 1, last = 1;
        for (int n = 0; n < ECC; n++) {
            int delta = syn[n];
            for (int i = 1; i <= len; i++) delta ^= mul(loc[i], syn[n - i]);
            if (delta == 0) {
                gap++;
                continue;
            }
            int[] keep = loc.clone();
            int f = mul(delta, EXP[255 - LOG[last]]);
            for (int i = 0; i + gap <= ECC; i++) loc[i + gap] ^= mul(f, old[i]);
            if (2 * len <= n) {
                len = n + 1 - len;
                old = keep;
                last = delta;
                gap = 1;
            } else gap++;
        }
        if (len > ECC / 2) return false;
        int[] omega = new int[ECC];
        for (int i = 0; i < ECC; i++) for (int j = 0; j <= i; j++) omega[i] ^= mul(syn[i - j], loc[j]);
        int fixed = 0;
        for (int pos = 0; pos < WORD; pos++) {                           // try every position
            int inv = (255 - (WORD - 1 - pos)) % 255, zero = 0, top = 0, bottom = 0;
            for (int i = 0; i <= len; i++) {
                int t = mul(loc[i], EXP[inv * i % 255]);
                zero ^= t;
                if (i % 2 == 1) bottom ^= t;
            }
            if (zero != 0) continue;
            for (int i = 0; i < ECC; i++) top ^= mul(omega[i], EXP[inv * i % 255]);
            if (bottom == 0) return false;
            r[pos] ^= mul(top, EXP[255 - LOG[bottom]]);
            fixed++;
        }
        return fixed == len && !syndromes(r, syn);
    }

    /** True if something is wrong. */
    private static boolean syndromes(int[] r, int[] syn) {
        Arrays.fill(syn, 0);
        boolean bad = false;
        for (int i = 0; i < ECC; i++) {
            for (int v : r) syn[i] = mul(syn[i], EXP[i]) ^ v;
            bad |= syn[i] != 0;
        }
        return bad;
    }
}
