package app.lumbre;

import java.security.MessageDigest;
import java.util.Arrays;

/**
 * ML-KEM-1024 (NIST FIPS 203), the strongest standard way to agree on a secret that a quantum computer cannot undo.
 * No elliptic curves. Written to follow the standard step by step; the tests compare it with Java's own version.
 */
final class Kem {
    static final int PUBLIC = 1568, CIPHER = 1568, SEED = 64;
    private static final int K = 4, N = 256, Q = 3329, DU = 11, DV = 5;
    private static final int[] ZETA = new int[128];

    static {
        for (int i = 0; i < 128; i++) {
            int z = 1;
            for (int e = Integer.reverse(i) >>> 25; e > 0; e--) z = z * 17 % Q;
            ZETA[i] = z;
        }
    }

    // ---------------------------------------------------------------- the three operations

    static byte[] publicKey(byte[] seed) {
        byte[] g = sha3(512, Arrays.copyOf(seed, 32), new byte[]{K}), rho = Arrays.copyOf(g, 32), sigma = Arrays.copyOfRange(g, 32, 64);
        int[][] s = secret(sigma);
        byte[] out = new byte[PUBLIC];
        for (int i = 0; i < K; i++) {
            int[] t = ntt(noise(sigma, K + i));
            for (int j = 0; j < K; j++) add(t, times(matrix(rho, i, j), s[j]));
            pack(t, 12, out, 384 * i);
        }
        System.arraycopy(rho, 0, out, 384 * K, 32);
        return out;
    }

    /** Makes a fresh secret that only the owner of the public key can recover. Returns {secret, ciphertext}. */
    static byte[][] wrap(byte[] pub, byte[] random32) {
        byte[] g = sha3(512, random32, sha3(256, pub));
        return new byte[][]{Arrays.copyOf(g, 32), encrypt(pub, random32, Arrays.copyOfRange(g, 32, 64))};
    }

    /** Recovers the secret. A forged ciphertext gives a useless random value, never an error to learn from. */
    static byte[] unwrap(byte[] seed, byte[] cipher) {
        byte[] pub = publicKey(seed);
        int[][] s = secret(Arrays.copyOfRange(sha3(512, Arrays.copyOf(seed, 32), new byte[]{K}), 32, 64));
        int[] w = new int[N];
        for (int i = 0; i < K; i++) add(w, times(s[i], ntt(expand(unpack(cipher, 32 * DU * i, DU), DU))));
        w = back(w);
        int[] v = expand(unpack(cipher, 32 * DU * K, DV), DV);
        for (int i = 0; i < N; i++) v[i] = v[i] - w[i] + Q;
        byte[] m = new byte[32];
        pack(shrink(v, 1), 1, m, 0);
        byte[] g = sha3(512, m, sha3(256, pub)), junk = shake(256, 32, Arrays.copyOfRange(seed, 32, 64), cipher);
        byte[] again = encrypt(pub, m, Arrays.copyOfRange(g, 32, 64));
        int mask = MessageDigest.isEqual(again, cipher) ? 0xff : 0;
        byte[] out = new byte[32];
        for (int i = 0; i < 32; i++) out[i] = (byte) (g[i] & mask | junk[i] & ~mask);
        return out;
    }

    /** The check the standard asks for before using somebody's public key. */
    static boolean valid(byte[] pub) {
        if (pub.length != PUBLIC) return false;
        for (int i = 0; i < K; i++) for (int c : unpack(pub, 384 * i, 12)) if (c >= Q) return false;
        return true;
    }

    private static byte[] encrypt(byte[] pub, byte[] m, byte[] r) {
        byte[] rho = Arrays.copyOfRange(pub, 384 * K, PUBLIC), out = new byte[CIPHER];
        int[][] y = secret(r);
        int[] v = new int[N];
        for (int i = 0; i < K; i++) {
            int[] u = new int[N];
            for (int j = 0; j < K; j++) add(u, times(matrix(rho, j, i), y[j]));
            u = back(u);
            add(u, noise(r, K + i));
            pack(shrink(u, DU), DU, out, 32 * DU * i);
            add(v, times(unpack(pub, 384 * i, 12), y[i]));
        }
        v = back(v);
        add(v, noise(r, 2 * K));
        add(v, expand(unpack(m, 0, 1), 1));
        pack(shrink(v, DV), DV, out, 32 * DU * K);
        return out;
    }

    // ---------------------------------------------------------------- polynomials

    private static int[][] secret(byte[] sigma) {
        int[][] s = new int[K][];
        for (int i = 0; i < K; i++) s[i] = ntt(noise(sigma, i));
        return s;
    }

    /** One entry of the public matrix, drawn from its seed. */
    private static int[] matrix(byte[] rho, int row, int col) {
        for (int size = 840; ; size *= 2) {
            byte[] b = shake(128, size, rho, new byte[]{(byte) col, (byte) row});
            int[] a = new int[N];
            int n = 0;
            for (int i = 0; i < size && n < N; i += 3) {
                int d1 = b[i] & 255 | (b[i + 1] & 15) << 8, d2 = (b[i + 1] & 255) >> 4 | (b[i + 2] & 255) << 4;
                if (d1 < Q) a[n++] = d1;
                if (d2 < Q && n < N) a[n++] = d2;
            }
            if (n == N) return a;
        }
    }

    /** Small random numbers from -2 to 2. */
    private static int[] noise(byte[] key, int n) {
        byte[] b = shake(256, 128, key, new byte[]{(byte) n});
        int[] a = new int[N];
        for (int i = 0; i < N; i++) {
            int x = b[i / 2] >> 4 * (i % 2);
            a[i] = (x & 1) + (x >> 1 & 1) - (x >> 2 & 1) - (x >> 3 & 1) + Q;
            a[i] %= Q;
        }
        return a;
    }

    private static int[] ntt(int[] a) {
        for (int len = 128, k = 1; len > 1; len /= 2) for (int s = 0; s < N; s += 2 * len) {
            int z = ZETA[k++];
            for (int j = s; j < s + len; j++) {
                int t = z * a[j + len] % Q;
                a[j + len] = (a[j] - t + Q) % Q;
                a[j] = (a[j] + t) % Q;
            }
        }
        return a;
    }

    private static int[] back(int[] a) {
        for (int len = 2, k = 127; len <= 128; len *= 2) for (int s = 0; s < N; s += 2 * len) {
            int z = ZETA[k--];
            for (int j = s; j < s + len; j++) {
                int t = a[j];
                a[j] = (t + a[j + len]) % Q;
                a[j + len] = z * (a[j + len] - t + Q) % Q;
            }
        }
        for (int i = 0; i < N; i++) a[i] = a[i] * 3303 % Q;
        return a;
    }

    private static int[] times(int[] a, int[] b) {
        int[] c = new int[N];
        for (int i = 0; i < N; i += 2) {
            int z = ZETA[64 + i / 4];
            if (i % 4 == 2) z = Q - z;
            c[i] = (a[i] * b[i] + a[i + 1] * b[i + 1] % Q * z) % Q;
            c[i + 1] = (a[i] * b[i + 1] + a[i + 1] * b[i]) % Q;
        }
        return c;
    }

    private static void add(int[] a, int[] b) {
        for (int i = 0; i < N; i++) a[i] = (a[i] + b[i]) % Q;
    }

    private static int[] shrink(int[] a, int d) {
        int[] c = new int[N];
        for (int i = 0; i < N; i++) c[i] = (((a[i] % Q) << d) + Q / 2) / Q & (1 << d) - 1;
        return c;
    }

    private static int[] expand(int[] a, int d) {
        for (int i = 0; i < N; i++) a[i] = a[i] * Q + (1 << d - 1) >> d;
        return a;
    }

    private static void pack(int[] a, int d, byte[] out, int at) {
        for (int i = 0; i < N * d; i++) out[at + i / 8] |= (byte) ((a[i / d] >> i % d & 1) << i % 8);
    }

    private static int[] unpack(byte[] b, int at, int d) {
        int[] a = new int[N];
        for (int i = 0; i < N * d; i++) a[i / d] |= (b[at + i / 8] >> i % 8 & 1) << i % d;
        return a;
    }

    // ---------------------------------------------------------------- SHA-3, which older Androids lack

    static byte[] sha3(int bits, byte[]... in) {
        return keccak(200 - bits / 4, 6, bits / 8, in);
    }

    static byte[] shake(int bits, int size, byte[]... in) {
        return keccak(200 - bits / 4, 31, size, in);
    }

    private static byte[] keccak(int rate, int suffix, int size, byte[]... in) {
        long[] s = new long[25];
        int n = 0;
        for (byte[] part : in) for (byte b : part) {
            s[n / 8] ^= (b & 255L) << 8 * (n % 8);
            if (++n == rate) {
                mix(s);
                n = 0;
            }
        }
        s[n / 8] ^= (long) suffix << 8 * (n % 8);
        s[(rate - 1) / 8] ^= 128L << 8 * ((rate - 1) % 8);
        byte[] out = new byte[size];
        for (int i = 0; i < size; i++) {
            if (i % rate == 0) mix(s);
            out[i] = (byte) (s[i % rate / 8] >> 8 * (i % 8));
        }
        return out;
    }

    private static void mix(long[] a) {
        int lfsr = 1;
        long[] c = new long[5];
        for (int round = 0; round < 24; round++) {
            for (int x = 0; x < 5; x++) c[x] = a[x] ^ a[x + 5] ^ a[x + 10] ^ a[x + 15] ^ a[x + 20];
            for (int x = 0; x < 5; x++) for (int y = 0; y < 25; y += 5) a[x + y] ^= c[(x + 4) % 5] ^ Long.rotateLeft(c[(x + 1) % 5], 1);
            long t = a[1];
            for (int i = 0, x = 1, y = 0; i < 24; i++) {
                int nx = y, ny = (2 * x + 3 * y) % 5;
                x = nx;
                y = ny;
                long keep = a[x + 5 * y];
                a[x + 5 * y] = Long.rotateLeft(t, (i + 1) * (i + 2) / 2);
                t = keep;
            }
            for (int y = 0; y < 25; y += 5) {
                System.arraycopy(a, y, c, 0, 5);
                for (int x = 0; x < 5; x++) a[x + y] = c[x] ^ ~c[(x + 1) % 5] & c[(x + 2) % 5];
            }
            for (int j = 0; j < 7; j++) {
                if ((lfsr & 1) != 0) a[0] ^= 1L << (1 << j) - 1;
                lfsr = lfsr << 1 ^ (lfsr >> 7) * 0x171;
            }
        }
    }
}
