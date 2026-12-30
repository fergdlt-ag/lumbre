package app.lumbre

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * The family's own encryption, around everything it sends. A QR code only holds a key for the door: the family key
 * comes afterwards, sealed for the phone that was let in. It is replaced whenever a phone is removed.
 * Only HMAC-SHA256 and AES-256-GCM are used: there is no public-key step for a quantum computer to break.
 * Private conversations add a second layer on top: see Peers.
 *
 *   chain(day + 1) = HMAC(chain(day), "next")      one way: today's secret cannot reveal yesterday's
 *   stream key     = HMAC(HMAC(chain, "talk"), stream id)   fresh for every press of the button
 *   nonce          = packet number                 so a key and nonce are never used twice
 *
 * @param inviter the phone of the admin who showed the QR, or our own if we lit the fire
 * @param ticket works once and for ten minutes, so an old photo of the QR lets nobody in
 * @param mark the same for one key on all its days, on this phone only
 */
class Keys private constructor(
    @JvmField val day: Int,
    private val chain: ByteArray,
    @JvmField val inviter: Long,
    @JvmField val ticket: ByteArray,
    @JvmField val relay: String,
    private val mark: Long = RANDOM.nextLong(),
) {
    @JvmField var epoch = 0              // when the family began to use it, in seconds. 0: a key for the door
    @JvmField var until = Long.MAX_VALUE // when to forget it

    /** What an admin shows to somebody who joins: a key for the door alone, which opens nothing of the family's. */
    fun door(today: Int, me: Long, ticket: ByteArray, relay: String) = Keys(today, random(32), me, ticket, relay)

    /** The family key as an admin sends it, inside a sealed envelope. */
    fun parcel(today: Int): ByteArray {
        val k = from(today)
        return ByteBuffer.allocate(48).putInt(epoch).putInt(k.day).put(k.chain).putLong(inviter).array()
    }

    /** Null if it makes no sense. The "inviter" of a family key is whoever made it. */
    fun unparcel(b: ByteBuffer, now: Long): Keys? {
        val epoch = b.getInt()
        val day = b.getInt()
        val chain = ByteArray(32)
        b.get(chain)
        if (epoch < 1 || epoch > now / 1000 + 86_400 || abs(day - now / DAY) > 60) return null
        val k = Keys(day, chain, b.getLong(), ticket, relay)
        k.epoch = epoch
        return k
    }

    fun same(k: Keys) = k.mark == mark

    /** Where to connect and who invited us, without the secret: that has moved to the sealed files. */
    fun blank() = Keys(day, ByteArray(32), inviter, ticket, relay)

    fun isBlank() = chain.contentEquals(ByteArray(32))

    /** Does this QR give somebody their identity back? */
    fun returning() = ticket[0].toInt() and 1 == 1

    /** The same family from a later day on. Everything older becomes unreadable. */
    fun from(later: Int): Keys {
        if (later <= day) return this
        var c = chain
        for (d in day until later) c = hmac(c, "next".toByteArray())
        val k = Keys(later, c, inviter, ticket, relay, mark)
        k.epoch = epoch
        k.until = until
        return k
    }

    /** The contents of the QR code, and of the encrypted vault. */
    fun toBytes(): ByteArray {
        val r = relay.toByteArray()
        return ByteBuffer.allocate(54 + r.size).put(MAGIC).putInt(day).put(chain).putLong(inviter).put(ticket).put(r).array()
    }

    /** The meeting point on the relay. It changes daily and looks random. */
    fun topic(d: Int) = "l/" + hex(hmac(from(d).chain, "topic".toByteArray()).copyOf(16))

    /** Where the pieces of one photo or video pass. Only phones that want it listen there. */
    fun topic(d: Int, media: ByteArray) = "m/" + hex(hmac(hmac(from(d).chain, "media".toByteArray()), media).copyOf(16))

    /** The name under which the family's phones find each other by Bluetooth, for one day. */
    fun beacon(d: Int): UUID {
        val b = ByteBuffer.wrap(hmac(from(d).chain, "blue".toByteArray()))
        return UUID(b.getLong(), b.getLong())
    }

    /** The name and the password of the Wi-Fi that a phone of the family opens for the others, for one day. */
    fun direct(d: Int): Array<String> {
        val all = hex(hmac(from(d).chain, "direct".toByteArray()))
        return arrayOf("DIRECT-" + all.substring(0, 2) + "-" + all.substring(2, 18), all.substring(32)) // Android wants it to begin like this
    }

    fun seal(p: Packet, stream: ByteArray, seq: Int): ByteArray {
        val d = (p.time / DAY).toInt()
        val head = ByteBuffer.allocate(HEAD).putInt(d).put(stream).putInt(seq).array()
        return head + sure { gcm(Cipher.ENCRYPT_MODE, d, stream, seq, head).doFinal(p.pack()) }
    }

    /** Returns null for anything that is not a genuine, recent packet from this family. */
    fun open(sealed: ByteArray, now: Long): Packet? {
        if (sealed.size != SEALED && sealed.size != SEALED_BIG) return null
        val b = ByteBuffer.wrap(sealed)
        val d = b.getInt()
        val stream = ByteArray(16)
        b.get(stream)
        val seq = b.getInt()
        if (d < day || abs(d - now / DAY) > 1 || seq < 0) return null
        try {
            val c = gcm(Cipher.DECRYPT_MODE, d, stream, seq, sealed.copyOf(HEAD))
            val p = Packet.unpack(c.doFinal(sealed, HEAD, sealed.size - HEAD)) ?: return null
            if (abs(p.time - now) > SKEW) { // genuine, but from another hour: a replay, or one of the two clocks is wrong
                wrongClock = now
                return null
            }
            p.stream = stream
            p.seq = seq
            p.day = d
            return p
        } catch (e: GeneralSecurityException) {
            return null
        }
    }

    private fun gcm(mode: Int, d: Int, stream: ByteArray, seq: Int, head: ByteArray): Cipher {
        val key = hmac(hmac(from(d).chain, "talk".toByteArray()), stream)
        val nonce = ByteBuffer.allocate(12).putInt(8, seq).array()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(head)
        return c
    }

    companion object {
        const val DAY = 86_400_000L
        const val SKEW = 5 * 60_000L
        const val HEAD = 4 + 16 + 4
        const val SEALED = HEAD + Packet.SIZE + 16
        const val SEALED_BIG = HEAD + Packet.SIZE_BIG + 16
        const val RELAY = "[A-Za-z0-9.-]{1,24}:[0-9]{1,5}"
        @JvmField val RANDOM = SecureRandom()
        private val MAGIC = byteArrayOf('L'.code.toByte(), 'B'.code.toByte(), 'R'.code.toByte(), 5)

        /** When we last heard a relative whose clock is far from ours. */
        @Volatile
        @JvmField
        var wrongClock = 0L

        @JvmStatic
        fun create(relay: String, today: Int, me: Long) = Keys(today, random(32), me, ByteArray(6), relay)

        @JvmStatic
        fun today() = (System.currentTimeMillis() / DAY).toInt()

        @JvmStatic
        fun random(n: Int): ByteArray {
            val b = ByteArray(n)
            RANDOM.nextBytes(b)
            return b
        }

        /** An invitation of Lumbre, though perhaps of a version that we do not understand. */
        @JvmStatic
        fun ours(raw: ByteArray?) = raw != null && raw.size > 3 && (0..2).all { raw[it] == MAGIC[it] }

        @JvmStatic
        fun fromBytes(raw: ByteArray?): Keys? {
            if (raw == null || raw.size < 54 || !MAGIC.contentEquals(raw.copyOf(4))) return null
            val relay = String(raw, 54, raw.size - 54)
            val day = ByteBuffer.wrap(raw, 4, 4).getInt()
            if (!relay.matches(Regex(RELAY)) || abs(day.toLong() - today()) > 4000) return null // a silly date would keep us busy for hours
            return Keys(day, raw.copyOfRange(8, 40), ByteBuffer.wrap(raw, 40, 8).getLong(), raw.copyOfRange(48, 54), relay)
        }

        private fun hex(raw: ByteArray) = raw.joinToString("") { String.format("%02x", it) }

        @JvmStatic
        fun hmac(key: ByteArray, data: ByteArray): ByteArray = sure {
            val m = Mac.getInstance("HmacSHA256")
            m.init(SecretKeySpec(key, "HmacSHA256"))
            m.doFinal(data)
        }

        /** What every phone can do. If this one cannot, that is no matter of a wrong packet, and must not look like one. */
        internal inline fun <T> sure(what: () -> T): T = try {
            what()
        } catch (e: GeneralSecurityException) {
            throw IllegalStateException(e)
        }
    }
}
