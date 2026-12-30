package app.lumbre

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Draws and reads the invitation QR code.
 * It is a standard code (version 5, error level M, mask 0), so any scanner sees a valid QR,
 * but we only ever read our own, which keeps the reader small enough to check by eye.
 */
object Qr {
    const val N = 37   // modules per side
    const val MAX = 84 // bytes of payload
    private const val BLOCKS = 2
    private const val DATA = 43
    private const val ECC = 24
    private const val WORD = DATA + ECC
    private const val FORMAT = 0b101010000010010 // level M, mask 0
    private val EXP = IntArray(512)
    private val LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            EXP[i] = x
            EXP[i + 255] = x
            LOG[x] = i
            x = (x shl 1) xor (if (x > 127) 0x11d else 0)
        }
    }

    private fun mul(a: Int, b: Int) = if (a == 0 || b == 0) 0 else EXP[LOG[a] + LOG[b]]

    // ---------------------------------------------------------------- drawing

    @JvmStatic
    fun draw(payload: ByteArray): Array<BooleanArray> {
        require(payload.size <= MAX) { "too long" }
        val data = IntArray(BLOCKS * DATA) // bytes
        val n = payload.size
        data[0] = 0x40 or (n shr 4) // "bytes follow", then the length
        data[1] = (n shl 4) and 255
        for (i in 0 until n) {
            val b = payload[i].toInt() and 255
            data[i + 1] = data[i + 1] or (b shr 4)
            data[i + 2] = (b shl 4) and 255
        }
        for (i in n + 2 until data.size) data[i] = if ((i - n) % 2 == 0) 0xEC else 0x11

        var gen = intArrayOf(1)
        for (i in 0 until ECC) {
            val g = IntArray(gen.size + 1)
            for (j in gen.indices) {
                g[j] = g[j] xor gen[j]
                g[j + 1] = g[j + 1] xor mul(gen[j], EXP[i])
            }
            gen = g
        }
        val all = IntArray(BLOCKS * WORD)
        for (b in 0 until BLOCKS) {
            val r = IntArray(WORD)
            for (i in 0 until DATA) {
                r[i] = data[b * DATA + i]
                all[i * BLOCKS + b] = r[i]
            }
            for (i in 0 until DATA) {
                val f = r[i]
                for (j in 0..ECC) r[i + j] = r[i + j] xor mul(gen[j], f)
            }
            for (i in 0 until ECC) all[(DATA + i) * BLOCKS + b] = r[DATA + i]
        }

        val m = Array(N) { y -> BooleanArray(N) { x -> fixed(x, y) && pattern(x, y) } }
        var i = 0
        walk { x, y ->
            val on = i < all.size * 8 && (all[i / 8] shr (7 - i % 8)) and 1 == 1
            i++
            m[y][x] = on != ((x + y) % 2 == 0)
        }
        return m
    }

    /** Modules that are the same in every invitation. */
    private fun fixed(x: Int, y: Int) = x < 9 && y < 9 || x > N - 9 && y < 9 || x < 9 && y > N - 9 || x == 6 || y == 6 || abs(x - 30) < 3 && abs(y - 30) < 3

    private fun pattern(x: Int, y: Int): Boolean {
        if (abs(x - 30) < 3 && abs(y - 30) < 3) return max(abs(x - 30), abs(y - 30)) != 1
        for ((cx, cy) in listOf(3 to 3, N - 4 to 3, 3 to N - 4)) {
            val d = max(abs(x - cx), abs(y - cy))
            if (d < 5) return d != 2 && d != 4
        }
        if (x == 6 || y == 6) return (x + y) % 2 == 0
        if (x == 8 && y == N - 8) return true
        val i = if (y == 8) (if (x < 6) 14 - x else if (x < 9) 15 - x else N - 1 - x) // bit number, copy by copy
        else if (y < 9) (if (y < 6) y else y - 1) else 14 - (N - 1 - y)
        return (FORMAT shr i) and 1 == 1
    }

    /** Two columns at a time, right to left, snaking up and down. */
    private inline fun walk(at: (Int, Int) -> Unit) {
        var right = N - 1
        var up = true
        while (right > 0) {
            if (right == 6) right--
            for (i in 0 until N) {
                val y = if (up) N - 1 - i else i
                for (x in right downTo right - 1) if (!fixed(x, y)) at(x, y)
            }
            right -= 2
            up = !up
        }
    }

    // ---------------------------------------------------------------- reading

    /** Finds and reads an invitation in a grey camera picture, or returns null. */
    @JvmStatic
    fun read(grey: ByteArray, stride: Int, w: Int, h: Int): ByteArray? {
        val dark = threshold(grey, stride, w, h)
        val eyes = eyes(dark, w, h)
        for (a in eyes.indices) for (b in eyes.indices) for (c in b + 1 until eyes.size) {
            if (a == b || a == c) continue
            val o = eyes[a]
            val p = eyes[b]
            val q = eyes[c]
            val s = (o[2] + p[2] + q[2]) / 3
            val ux = p[0] - o[0]
            val uy = p[1] - o[1]
            val vx = q[0] - o[0]
            val vy = q[1] - o[1]
            val lu = hypot(ux.toDouble(), uy.toDouble())
            val lv = hypot(vx.toDouble(), vy.toDouble())
            if (lu < 15 * s || lv < 15 * s || lu > 2 * lv || lv > 2 * lu) continue
            if (abs(ux * vx + uy * vy) > .5 * lu * lv) continue // the corner should be nearly square
            val r = if (ux * vy - uy * vx > 0) sample(dark, w, h, o, p, q) else sample(dark, w, h, o, q, p)
            if (r != null) return r
        }
        return null
    }

    /** Dark or light, compared with the neighbourhood, so shadows and glare do little harm. */
    private fun threshold(g: ByteArray, stride: Int, w: Int, h: Int): BooleanArray {
        val sum = IntArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0
            for (x in 0 until w) {
                row += g[y * stride + x].toInt() and 255
                sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row
            }
        }
        val d = BooleanArray(w * h)
        val r = max(8, min(w, h) / 12)
        for (y in 0 until h) {
            val t = max(0, y - r) * (w + 1)
            val b = min(h, y + r + 1) * (w + 1)
            val rows = b / (w + 1) - t / (w + 1)
            for (x in 0 until w) {
                val l = max(0, x - r)
                val e = min(w, x + r + 1)
                val mean = (sum[b + e] - sum[b + l] - sum[t + e] + sum[t + l]) / (rows * (e - l))
                d[y * w + x] = (g[y * stride + x].toInt() and 255) < mean - 4
            }
        }
        return d
    }

    /** The three big corner squares: dark-light-dark-light-dark in proportion 1:1:3:1:1. Each is {x, y, module, votes}. */
    private fun eyes(d: BooleanArray, w: Int, h: Int): List<FloatArray> {
        val found = ArrayList<FloatArray>()
        for (y in 0 until h step 2) {
            val run = IntArray(5)
            for (x in 0..w) {
                if (x < w && x > 0 && d[y * w + x] == d[y * w + x - 1]) {
                    run[4]++
                    continue
                }
                if (x > 0 && d[y * w + x - 1] && eye(run)) {
                    val cx = x - run[4] - run[3] - run[2] / 2f
                    val v = cross(d, w, h, cx.toInt(), y, true)
                    val u = if (v == null) null else cross(d, w, h, cx.toInt(), v[0].toInt(), false)
                    if (v != null && u != null) vote(found, u[0], v[0], (u[1] + v[1]) / 2)
                }
                run.copyInto(run, 0, 1, 5)
                run[4] = 1
            }
        }
        return found.filter { it[3] >= 2 }.sortedByDescending { it[3] }.take(7)
    }

    private fun eye(r: IntArray): Boolean {
        val m = r.sum() / 7f
        val t = m * .6f
        return r[0] > 0 && m >= 1.4 && abs(r[0] - m) < t && abs(r[1] - m) < t && abs(r[2] - 3 * m) < 3 * t && abs(r[3] - m) < t && abs(r[4] - m) < t
    }

    /** Checks the same proportions along another line, across or down. Returns {centre, module size} or null. */
    private fun cross(d: BooleanArray, w: Int, h: Int, x: Int, y: Int, down: Boolean): FloatArray? {
        val r = IntArray(5)
        val end = if (down) h else w
        val at = if (down) y else x
        val step = if (down) w else 1
        val base = y * w + x - at * step
        var hi = 0
        if (!d[base + at * step]) return null
        for (side in intArrayOf(-1, 1)) {
            var i = at + (side + 1) / 2
            for (k in 0 until 3) {
                while (i in 0 until end && d[base + i * step] == (k % 2 == 0)) {
                    r[2 + side * k]++
                    i += side
                }
                if (k == 0) hi = i
            }
        }
        return if (eye(r)) floatArrayOf(hi - r[2] / 2f, r.sum() / 7f) else null
    }

    private fun vote(found: MutableList<FloatArray>, x: Float, y: Float, s: Float) {
        for (f in found) {
            if (far(f, x, y) > 2 * f[2]) continue
            val n = f[3]++
            f[0] += (x - f[0]) / (n + 1)
            f[1] += (y - f[1]) / (n + 1)
            f[2] += (s - f[2]) / (n + 1)
            return
        }
        found.add(floatArrayOf(x, y, s, 1f))
    }

    private fun far(a: FloatArray, x: Float, y: Float) = hypot((a[0] - x).toDouble(), (a[1] - y).toDouble())

    /** o = top left, p = top right, q = bottom left. The small fourth square corrects the perspective. */
    private fun sample(d: BooleanArray, w: Int, h: Int, o: FloatArray, p: FloatArray, q: FloatArray): ByteArray? {
        val ax = (p[0] - o[0]) / 30
        val ay = (p[1] - o[1]) / 30
        val bx = (q[0] - o[0]) / 30
        val by = (q[1] - o[1]) / 30
        val gx = o[0] + 27 * (ax + bx) // where it should be if seen flat
        val gy = o[1] + 27 * (ay + by)
        val guesses = ArrayList<FloatArray>() // {x, y, score}
        for (qi in -28..28) for (qj in -28..28) { // from -7 to 7, in quarters
            val i = qi * .25f
            val j = qj * .25f
            val x = gx + i * ax + j * bx
            val y = gy + i * ay + j * by
            var score = 0
            for (m in -2..2) for (n in -2..2) {
                val want = max(abs(m), abs(n)) != 1
                if (at(d, w, h, x + m * ax + n * bx, y + m * ay + n * by) == want) score++
            }
            if (score > 21) guesses.add(floatArrayOf(x, y, score * 4 - abs(i) - abs(j)))
        }
        guesses.sortByDescending { it[2] }
        val tries = ArrayList<FloatArray>()
        for (g in guesses) { // centre of each cluster of hits
            if (tries.size == 6 || tries.any { far(it, g[0], g[1]) < 1.5 * o[2] }) continue
            var sx = 0f
            var sy = 0f
            var k = 0f
            for (f in guesses) if (far(f, g[0], g[1]) < 1.2 * o[2]) {
                sx += f[0]
                sy += f[1]
                k++
            }
            tries.add(floatArrayOf(sx / k, sy / k))
        }
        tries.add(floatArrayOf(gx, gy))
        for (t in tries) {
            val m = perspective(o, p, q, t) ?: continue
            val all = IntArray(BLOCKS * WORD)
            var i = 0
            walk { x, y ->
                val u = x + .5
                val v = y + .5
                val z = m[6] * u + m[7] * v + 1
                val on = at(d, w, h, ((m[0] * u + m[1] * v + m[2]) / z).toFloat(), ((m[3] * u + m[4] * v + m[5]) / z).toFloat())
                if (i < all.size * 8 && on != ((x + y) % 2 == 0)) all[i / 8] = all[i / 8] or (128 shr (i % 8))
                i++
            }
            val r = decode(all)
            if (r != null) return r
        }
        return null
    }

    private fun at(d: BooleanArray, w: Int, h: Int, x: Float, y: Float) = x >= 0 && y >= 0 && x < w && y < h && d[y.toInt() * w + x.toInt()]

    /** Solves the eight unknowns that map module positions to picture positions, from four known points. */
    private fun perspective(o: FloatArray, p: FloatArray, q: FloatArray, a: FloatArray): DoubleArray? {
        val from = arrayOf(doubleArrayOf(3.5, 3.5), doubleArrayOf(33.5, 3.5), doubleArrayOf(3.5, 33.5), doubleArrayOf(30.5, 30.5))
        val to = arrayOf(o, p, q, a)
        val e = Array(8) { row ->
            val (u, v) = from[row / 2]
            val x = to[row / 2][0].toDouble()
            val y = to[row / 2][1].toDouble()
            if (row % 2 == 0) doubleArrayOf(u, v, 1.0, 0.0, 0.0, 0.0, -u * x, -v * x, x)
            else doubleArrayOf(0.0, 0.0, 0.0, u, v, 1.0, -u * y, -v * y, y)
        }
        for (c in 0 until 8) {
            var best = c
            for (r in c until 8) if (abs(e[r][c]) > abs(e[best][c])) best = r
            val t = e[c]
            e[c] = e[best]
            e[best] = t
            if (abs(e[c][c]) < 1e-9) return null
            for (r in 0 until 8) if (r != c) {
                val f = e[r][c] / e[c][c]
                for (k in c until 9) e[r][k] -= f * e[c][k]
            }
        }
        return DoubleArray(8) { e[it][8] / e[it][it] }
    }

    private fun decode(all: IntArray): ByteArray? {
        val data = IntArray(BLOCKS * DATA)
        for (b in 0 until BLOCKS) {
            val r = IntArray(WORD) { all[it * BLOCKS + b] }
            if (!repair(r)) return null
            r.copyInto(data, b * DATA, 0, DATA)
        }
        val n = ((data[0] and 15) shl 4) or (data[1] shr 4)
        if (data[0] shr 4 != 4 || n > MAX) return null
        return ByteArray(n) { ((data[it + 1] shl 4) or (data[it + 2] shr 4)).toByte() }
    }

    /** Reed-Solomon: mends up to 12 wrong bytes per block, or returns false. */
    private fun repair(r: IntArray): Boolean {
        val syn = IntArray(ECC)
        if (!syndromes(r, syn)) return true
        val loc = IntArray(ECC + 1) // Berlekamp-Massey
        var old = IntArray(ECC + 1)
        loc[0] = 1
        old[0] = 1
        var len = 0
        var gap = 1
        var last = 1
        for (n in 0 until ECC) {
            var delta = syn[n]
            for (i in 1..len) delta = delta xor mul(loc[i], syn[n - i])
            if (delta == 0) {
                gap++
                continue
            }
            val keep = loc.copyOf()
            val f = mul(delta, EXP[255 - LOG[last]])
            for (i in 0..ECC - gap) loc[i + gap] = loc[i + gap] xor mul(f, old[i])
            if (2 * len <= n) {
                len = n + 1 - len
                old = keep
                last = delta
                gap = 1
            } else gap++
        }
        if (len > ECC / 2) return false
        val omega = IntArray(ECC)
        for (i in 0 until ECC) for (j in 0..i) omega[i] = omega[i] xor mul(syn[i - j], loc[j])
        var fixed = 0
        for (pos in 0 until WORD) { // try every position
            val inv = (255 - (WORD - 1 - pos)) % 255
            var zero = 0
            var top = 0
            var bottom = 0
            for (i in 0..len) {
                val t = mul(loc[i], EXP[inv * i % 255])
                zero = zero xor t
                if (i % 2 == 1) bottom = bottom xor t
            }
            if (zero != 0) continue
            for (i in 0 until ECC) top = top xor mul(omega[i], EXP[inv * i % 255])
            if (bottom == 0) return false
            r[pos] = r[pos] xor mul(top, EXP[255 - LOG[bottom]])
            fixed++
        }
        return fixed == len && !syndromes(r, syn)
    }

    /** True if something is wrong. */
    private fun syndromes(r: IntArray, syn: IntArray): Boolean {
        for (i in 0 until ECC) {
            syn[i] = 0
            for (v in r) syn[i] = mul(syn[i], EXP[i]) xor v
        }
        return syn.any { it != 0 }
    }
}
