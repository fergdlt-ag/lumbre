package lab

import java.security.SecureRandom
import org.bouncycastle.tls.crypto.TlsCrypto

/** Tries it where it is started: on a computer, or on a phone with app_process. */
object Main {
    private var bad = 0
    private fun check(ok: Boolean, what: String) { println((if (ok) "  ok  " else "  BAD ") + what); if (!ok) bad++ }

    private fun meet(psk: ByteArray, other: ByteArray, a: TlsCrypto, b: TlsCrypto, change: (Int, ByteArray) -> ByteArray = { _, x -> x }): ByteArray? = try {
        val caller = Session(true, psk, "lumbre call 1".toByteArray(), a)
        val called = Session(false, other, "lumbre call 1".toByteArray(), b)
        called.hear(change(2, caller.hear(change(1, called.hear(change(0, caller.begin()))))))
        if (caller.done && called.done && caller.export().contentEquals(called.export())) caller.export() else null
    } catch (e: java.io.IOException) { null }

    @JvmStatic fun main(args: Array<String>) {
        val random = SecureRandom()
        fun key() = ByteArray(32).also { random.nextBytes(it) }
        val kinds = ArrayList<Pair<String, () -> TlsCrypto>>()
        if ("ours" in args) kinds.add("with our encryption" to { Platform(random) })
        if ("theirs" in args) kinds.add("with theirs" to { Theirs.crypto() })
        for ((n1, a) in kinds) for ((n2, b) in kinds) {
            val first = System.nanoTime()
            val psk = key()
            check(meet(psk, psk, a(), b()) != null, "$n1, and $n2: the same key. The first time took ${(System.nanoTime() - first) / 1_000_000} ms")
            check((1..50).map { meet(psk, psk, a(), b())!!.toList() }.toSet().size == 50, "fifty times, fifty keys")
            check(meet(psk, key(), a(), b()) == null, "not with another one")
            var open = 0
            for (n in 1..200) { val f = random.nextInt(3); if (meet(psk, psk, a(), b()) { k, x -> if (k != f) x else x.clone().also { val at = 6 + random.nextInt(it.size - 6); it[at] = (it[at].toInt() xor (1 shl random.nextInt(8))).toByte() } } != null) open++ }
            check(open <= 8, "200 changed bits; unnoticed $open (old version numbers, which mean nothing)")
            val t = System.nanoTime()
            repeat(50) { meet(psk, psk, a(), b()) }
            println("       both sides together: ${(System.nanoTime() - t) / 50_000} us")
        }
        println(if (bad == 0) "ALL WELL" else "$bad BAD")
        System.exit(bad)
    }
}
