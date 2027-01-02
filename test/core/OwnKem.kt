package app.lumbre

/**
 * Our own ML-KEM-1024 (NIST FIPS 203), written to follow the standard step by step. Lumbre used it until Bouncy Castle took its place in Kem.
 * It is not in the app any more. It is the second opinion: both have to give the same, for the same numbers, before every version. And the way back, if theirs ever fails us.
 */
object OwnKem {
    const val PUBLIC = 1568
    const val CIPHER = 1568
    const val SEED = 64
    private const val K = 4
    private const val N = 256
    private const val Q = 3329
    private const val DU = 11
    private const val DV = 5
    private val ZETA = IntArray(128) { i ->
        var z = 1
        repeat((0..6).sumOf { ((i shr it) and 1) shl (6 - it) }) { z = z * 17 % Q } // the seven bits of i, the other way round
        z
    }

    // ---------------------------------------------------------------- the three operations

    @JvmStatic
    fun publicKey(seed: ByteArray): ByteArray {
        val g = sha3(512, seed.copyOf(32), byteArrayOf(K.toByte()))
        val rho = g.copyOf(32)
        val sigma = g.copyOfRange(32, 64)
        val s = secret(sigma)
        val out = ByteArray(PUBLIC)
        for (i in 0 until K) {
            val t = ntt(noise(sigma, K + i))
            for (j in 0 until K) add(t, times(matrix(rho, i, j), s[j]))
            pack(t, 12, out, 384 * i)
        }
        rho.copyInto(out, 384 * K)
        return out
    }

    /** Makes a fresh secret that only the owner of the public key can recover. Returns {secret, ciphertext}. */
    @JvmStatic
    fun wrap(pub: ByteArray, random32: ByteArray): Array<ByteArray> {
        val g = sha3(512, random32, sha3(256, pub))
        return arrayOf(g.copyOf(32), encrypt(pub, random32, g.copyOfRange(32, 64)))
    }

    /** Recovers the secret. A forged ciphertext gives a useless random value, never an error to learn from. */
    @JvmStatic
    fun unwrap(seed: ByteArray, cipher: ByteArray): ByteArray {
        val pub = publicKey(seed)
        val s = secret(sha3(512, seed.copyOf(32), byteArrayOf(K.toByte())).copyOfRange(32, 64))
        val w = IntArray(N)
        for (i in 0 until K) add(w, times(s[i], ntt(expand(unpack(cipher, 32 * DU * i, DU), DU))))
        back(w)
        val v = expand(unpack(cipher, 32 * DU * K, DV), DV)
        for (i in 0 until N) v[i] = v[i] - w[i] + Q
        val m = ByteArray(32)
        pack(shrink(v, 1), 1, m, 0)
        val g = sha3(512, m, sha3(256, pub))
        val junk = shake(256, 32, seed.copyOfRange(32, 64), cipher)
        val again = encrypt(pub, m, g.copyOfRange(32, 64))
        var other = 0
        for (i in 0 until CIPHER) other = other or (again[i].toInt() xor cipher[i].toInt())
        val mask = ((other and 255) - 1) shr 8 // all ones if it is the same, or else all zeros
        return ByteArray(32) { ((g[it].toInt() and mask) or (junk[it].toInt() and mask.inv())).toByte() }
    }

    /** The check the standard asks for before using somebody's public key. */
    @JvmStatic
    fun valid(pub: ByteArray) = pub.size == PUBLIC && (0 until K).all { i -> unpack(pub, 384 * i, 12).all { it < Q } }

    private fun encrypt(pub: ByteArray, m: ByteArray, r: ByteArray): ByteArray {
        val rho = pub.copyOfRange(384 * K, PUBLIC)
        val out = ByteArray(CIPHER)
        val y = secret(r)
        val v = IntArray(N)
        for (i in 0 until K) {
            val u = IntArray(N)
            for (j in 0 until K) add(u, times(matrix(rho, j, i), y[j]))
            back(u)
            add(u, noise(r, K + i))
            pack(shrink(u, DU), DU, out, 32 * DU * i)
            add(v, times(unpack(pub, 384 * i, 12), y[i]))
        }
        back(v)
        add(v, noise(r, 2 * K))
        add(v, expand(unpack(m, 0, 1), 1))
        pack(shrink(v, DV), DV, out, 32 * DU * K)
        return out
    }

    // ---------------------------------------------------------------- polynomials

    /** How many times Q fits into x, and what is left, with one multiplication. Right for every x from 0 on. */
    private fun parts(x: Int) = (x * 2642262849L ushr 43).toInt() // 2^43 / Q, rounded up

    private fun rest(x: Int) = x - parts(x) * Q

    private fun secret(sigma: ByteArray) = Array(K) { ntt(noise(sigma, it)) }

    /** One entry of the public matrix, drawn from its seed. */
    private fun matrix(rho: ByteArray, row: Int, col: Int): IntArray {
        var size = 840
        while (true) {
            val b = shake(128, size, rho, byteArrayOf(col.toByte(), row.toByte()))
            val a = IntArray(N)
            var n = 0
            var i = 0
            while (i < size && n < N) {
                val one = b[i].toInt() and 255
                val two = b[i + 1].toInt() and 255
                val three = b[i + 2].toInt() and 255
                val d1 = one or ((two and 15) shl 8)
                val d2 = (two shr 4) or (three shl 4)
                if (d1 < Q) a[n++] = d1
                if (d2 < Q && n < N) a[n++] = d2
                i += 3
            }
            if (n == N) return a
            size *= 2
        }
    }

    /** Small random numbers from -2 to 2. */
    private fun noise(key: ByteArray, n: Int): IntArray {
        val b = shake(256, 128, key, byteArrayOf(n.toByte()))
        return IntArray(N) { i ->
            val x = b[i / 2].toInt() shr 4 * (i % 2)
            rest((x and 1) + ((x shr 1) and 1) - ((x shr 2) and 1) - ((x shr 3) and 1) + Q)
        }
    }

    /** Changes what it gets, and gives it back. */
    private fun ntt(a: IntArray): IntArray {
        var k = 1
        var len = 128
        while (len > 1) {
            for (s in 0 until N step 2 * len) {
                val z = ZETA[k++]
                for (j in s until s + len) {
                    val t = rest(z * a[j + len])
                    a[j + len] = rest(a[j] - t + Q)
                    a[j] = rest(a[j] + t)
                }
            }
            len /= 2
        }
        return a
    }

    private fun back(a: IntArray) {
        var k = 127
        var len = 2
        while (len <= 128) {
            for (s in 0 until N step 2 * len) {
                val z = ZETA[k--]
                for (j in s until s + len) {
                    val t = a[j]
                    a[j] = rest(t + a[j + len])
                    a[j + len] = rest(z * (a[j + len] - t + Q))
                }
            }
            len *= 2
        }
        for (i in 0 until N) a[i] = rest(a[i] * 3303)
    }

    private fun times(a: IntArray, b: IntArray): IntArray {
        val c = IntArray(N)
        for (i in 0 until N step 2) {
            val z = ZETA[64 + i / 4].let { if (i % 4 == 2) Q - it else it }
            c[i] = rest(a[i] * b[i] + rest(a[i + 1] * b[i + 1]) * z)
            c[i + 1] = rest(a[i] * b[i + 1] + a[i + 1] * b[i])
        }
        return c
    }

    private fun add(a: IntArray, b: IntArray) {
        for (i in 0 until N) a[i] = rest(a[i] + b[i])
    }

    private fun shrink(a: IntArray, d: Int) = IntArray(N) { parts((rest(a[it]) shl d) + Q / 2) and ((1 shl d) - 1) }

    /** Changes what it gets, and gives it back. */
    private fun expand(a: IntArray, d: Int): IntArray {
        for (i in 0 until N) a[i] = (a[i] * Q + (1 shl (d - 1))) shr d
        return a
    }

    private fun pack(a: IntArray, d: Int, out: ByteArray, at: Int) {
        for (i in 0 until N * d) {
            val bit = (a[i / d] shr (i % d)) and 1
            out[at + i / 8] = (out[at + i / 8].toInt() or (bit shl (i % 8))).toByte()
        }
    }

    private fun unpack(b: ByteArray, at: Int, d: Int): IntArray {
        val a = IntArray(N)
        for (i in 0 until N * d) {
            val bit = (b[at + i / 8].toInt() shr (i % 8)) and 1
            a[i / d] = a[i / d] or (bit shl (i % d))
        }
        return a
    }

    // ---------------------------------------------------------------- SHA-3, which older Androids lack

    @JvmStatic
    fun sha3(bits: Int, vararg parts: ByteArray) = keccak(200 - bits / 4, 6, bits / 8, parts)

    @JvmStatic
    fun shake(bits: Int, size: Int, vararg parts: ByteArray) = keccak(200 - bits / 4, 31, size, parts)

    private fun keccak(rate: Int, suffix: Int, size: Int, parts: Array<out ByteArray>): ByteArray {
        val s = LongArray(25)
        var n = 0
        fun put(value: Long, at: Int) {
            s[at / 8] = s[at / 8] xor (value shl 8 * (at % 8))
        }
        for (part in parts) for (b in part) {
            put(b.toLong() and 255, n)
            if (++n == rate) {
                mix(s)
                n = 0
            }
        }
        put(suffix.toLong(), n)
        put(128, rate - 1)
        val out = ByteArray(size)
        for (i in 0 until size) {
            if (i % rate == 0) mix(s)
            out[i] = (s[i % rate / 8] shr 8 * (i % 8)).toByte()
        }
        return out
    }

    private fun mix(a: LongArray) {
        var lfsr = 1
        val c = LongArray(5)
        for (round in 0 until 24) {
            for (x in 0 until 5) c[x] = a[x] xor a[x + 5] xor a[x + 10] xor a[x + 15] xor a[x + 20]
            for (x in 0 until 5) for (y in 0 until 25 step 5) a[x + y] = a[x + y] xor c[(x + 4) % 5] xor c[(x + 1) % 5].rotateLeft(1)
            var t = a[1]
            var x = 1
            var y = 0
            for (i in 0 until 24) {
                val next = (2 * x + 3 * y) % 5
                x = y
                y = next
                val keep = a[x + 5 * y]
                a[x + 5 * y] = t.rotateLeft((i + 1) * (i + 2) / 2)
                t = keep
            }
            for (row in 0 until 25 step 5) {
                a.copyInto(c, 0, row, row + 5)
                for (i in 0 until 5) a[i + row] = c[i] xor (c[(i + 1) % 5].inv() and c[(i + 2) % 5])
            }
            for (j in 0 until 7) {
                if (lfsr and 1 != 0) a[0] = a[0] xor (1L shl ((1 shl j) - 1))
                lfsr = (lfsr shl 1) xor ((lfsr shr 7) * 0x171)
            }
        }
    }
}
