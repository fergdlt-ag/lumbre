@file:Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") // only Java's Object can wait

package app.lumbre

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.function.Consumer
import java.util.function.Supplier
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.max
import kotlin.math.min

/**
 * The path through the internet: a tiny MQTT 3.1.1 client. Any MQTT server works.
 * The server only ever sees sealed packets and a random-looking topic.
 */
class Relay(private val address: String, private val topics: Supplier<List<String>>, private val inbox: Consumer<ByteArray>, private val link: Consumer<Boolean>) {
    @Volatile private var socket: Socket? = null
    @Volatile private var out: Line? = null
    @Volatile private var closed = false
    private val nap = Object() // guards the next four
    private var naps = 0
    private var due = 0L
    private var network = true
    private var rush = false

    init {
        Thread({ run() }, "relay").start() // last, when all the rest is there
    }

    private fun run() {
        while (!closed) {
            try {
                connect()
            } catch (e: Exception) {
                // No network, or the server hung up. Wait below and try again.
            }
            out = null
            hangUp()
            link.accept(false)
            synchronized(nap) {
                val pause = min(1000L shl min(naps++, 10), 15 * 60_000L) // 1 s, 2 s ... 15 minutes
                due = System.currentTimeMillis() + pause
                try {
                    // Without a network there is nothing to try: we sleep until Android tells us of one.
                    while (!closed && !rush && (!network || System.currentTimeMillis() < due))
                        nap.wait(if (network) max(1, due - System.currentTimeMillis()) else 0)
                } catch (e: InterruptedException) {
                    return
                }
                rush = false
            }
        }
    }

    private fun connect() {
        val colon = address.lastIndexOf(':')
        val port = address.substring(colon + 1).toInt()
        val host = address.substring(0, colon)
        val plain = Socket()
        socket = plain
        plain.connect(InetSocketAddress(host, port), 10_000)
        plain.tcpNoDelay = true
        plain.soTimeout = 15_000
        var line = plain
        if (port != 1883) { // 1883 is plain MQTT, for a relay at home. Packets are sealed either way.
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, host, port, true) as SSLSocket
            val check = tls.sslParameters
            check.endpointIdentificationAlgorithm = "HTTPS" // refuse a certificate for another host
            tls.sslParameters = check
            socket = tls
            line = tls
            tls.startHandshake()
        }
        val input = DataInputStream(line.getInputStream())
        val o = Line(line)

        val body = ByteArrayOutputStream()
        val d = DataOutputStream(body)
        d.writeUTF("MQTT")
        d.write(byteArrayOf(4, 2)) // version 3.1.1, clean session
        d.writeShort(1800)         // keep-alive: 30 minutes, we check far more often
        d.writeUTF(Keys.random(10).joinToString("") { String.format("%02x", it) })
        frame(o, 0x10, body.toByteArray())

        body.reset()
        d.writeShort(1)
        val known = topics.get()
        for (t in known) {
            d.writeUTF(t)
            d.write(0)
        }
        frame(o, 0x82, body.toByteArray())

        while (!closed) {
            val type = input.readUnsignedByte()
            var size = 0
            var shift = 0
            do {
                val b = input.readUnsignedByte()
                size = size or ((b and 127) shl shift)
                shift += 7
            } while (b > 127 && shift < 28)
            if (size > 2048) { // nothing of ours is so large: let it go by, rather than hang up and be sent it again
                if (type shr 4 != 3) throw IOException("lost our place") // only what others publish can be of any size
                val junk = ByteArray(2048)
                var left = size
                while (left > 0) {
                    val part = min(left, junk.size)
                    input.readFully(junk, 0, part)
                    left -= part
                }
                o.answered()
                continue
            }
            val data = ByteArray(size)
            input.readFully(data)
            o.answered()
            if (type shr 4 == 2 && (size != 2 || data[1].toInt() != 0)) throw IOException("refused")
            if (type shr 4 == 9 && out == null) { // subscribed: we are on the air
                line.soTimeout = 0
                synchronized(nap) { naps = 0 }
                out = o
                for (t in topics.get()) if (t !in known) follow(t, true) // asked for while we were still connecting
                link.accept(true)
            }
            if (type shr 4 == 3 && size > 2) {
                val skip = 2 + (((data[0].toInt() and 255) shl 8) or (data[1].toInt() and 255))
                if (skip > size) throw IOException("malformed")
                inbox.accept(data.copyOfRange(skip, size))
            }
        }
    }

    /** Listens on one more topic, or stops. After a new connection, "topics" has to name it. */
    fun follow(topic: String, yes: Boolean) {
        val o = out ?: return
        val t = topic.toByteArray()
        val body = ByteArray(4 + t.size + (if (yes) 1 else 0))
        body[1] = 2
        body[3] = t.size.toByte()
        t.copyInto(body, 4)
        write(o, if (yes) 0x82 else 0xA2, body)
    }

    fun send(topic: String, packet: ByteArray) {
        val o = out ?: return
        val t = topic.toByteArray()
        write(o, 0x30, byteArrayOf(0, t.size.toByte()) + t + packet)
    }

    /** A foreground event and a network callback can ask at almost the same time. */
    fun beat() = beat(System.nanoTime())

    fun beat(now: Long) {
        val o = out
        if (o == null) synchronized(nap) {
            nap.notifyAll() // the phone was asleep: perhaps the pause is over
        } else if (!o.pulse(now)) {
            o.hangUp()
            if (out === o) wake()
        }
    }

    /** Each connection owns its pending pulse and closes only its own socket. */
    class Line @Throws(IOException::class) constructor(private val owner: Socket) : DataOutputStream(owner.getOutputStream()) {
        private val ping = Any() // guards the next two
        private var waiting = false
        private var sent = 0L

        fun answered() {
            synchronized(ping) { waiting = false }
        }

        fun pulse(now: Long): Boolean {
            synchronized(ping) {
                if (waiting) return now - sent < 5_000_000_000L
                waiting = true
                sent = now
            }
            write(this, 0xC0, ByteArray(0))
            return true
        }

        fun hangUp() {
            try {
                owner.close()
            } catch (ignored: IOException) {
            }
        }
    }

    /** Android says whether there is any network at all. */
    fun network(yes: Boolean) {
        synchronized(nap) {
            network = yes
        }
        if (yes) wake()
        else hangUp()
    }

    /** Somebody is looking: no more waiting. */
    fun hurry() {
        if (out == null) wake()
    }

    fun reconnect() {
        hangUp()
        wake()
    }

    fun close() {
        closed = true
        reconnect()
    }

    private fun wake() {
        synchronized(nap) {
            naps = 0
            rush = network
            nap.notifyAll()
        }
    }

    private fun hangUp() {
        try {
            socket?.close()
        } catch (e: IOException) {
            // Already gone.
        }
    }

    private companion object {
        fun write(o: Line, type: Int, body: ByteArray) {
            try {
                frame(o, type, body)
            } catch (e: IOException) {
                o.hangUp() // the reading thread notices and reconnects
            }
        }

        fun frame(o: DataOutputStream, type: Int, body: ByteArray) {
            val f = ByteArrayOutputStream(body.size + 4)
            f.write(type)
            var n = body.size
            do {
                f.write(if (n > 127) (n and 127) or 128 else n)
                n = n shr 7
            } while (n > 0)
            f.write(body, 0, body.size)
            synchronized(o) {
                o.write(f.toByteArray())
                o.flush()
            }
        }
    }
}
