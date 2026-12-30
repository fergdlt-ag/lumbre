package app.lumbre

import java.io.IOException
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.Collections
import java.util.function.Consumer

/** The path through the air: same Wi-Fi, or one phone's hotspot. Works with no internet at all. */
class Lan @Throws(IOException::class) constructor(private val names: String, inbox: Consumer<ByteArray>) {
    private val state = state(names)
    private val group = InetSocketAddress(InetAddress.getByName("239.77.66.82"), PORT)
    private val socket = MulticastSocket(PORT)
    private val doors = ArrayList<NetworkInterface>()

    @Throws(IOException::class)
    constructor(inbox: Consumer<ByteArray>) : this(NAMES, inbox)

    init {
        socket.timeToLive = 1 // never leaves the local network
        for (n in Collections.list(NetworkInterface.getNetworkInterfaces())) {
            try {
                if (!n.isUp || !n.name.matches(Regex(names))) continue
                socket.joinGroup(group, n)
                doors.add(n)
            } catch (e: IOException) {
                // This interface cannot do multicast.
            }
        }
        Thread({ listen(inbox) }, "lan").start()
    }

    /** Has a Wi-Fi come or gone since we opened? Android does not always say so. */
    fun stale() = state(names) != state

    private fun listen(inbox: Consumer<ByteArray>) {
        val d = DatagramPacket(ByteArray(2048), 2048)
        while (!socket.isClosed) {
            try {
                d.length = 2048
                socket.receive(d)
            } catch (e: IOException) {
                return
            }
            if (local(d.address)) inbox.accept(d.data.copyOf(d.length))
        }
    }

    /** From this Wi-Fi, and not sent straight to our address from somewhere else. */
    private fun local(from: InetAddress) =
        doors.any { n -> n.interfaceAddresses.any { same(it.address.address, from.address, it.networkPrefixLength.toInt()) } }

    fun open() = doors.isNotEmpty()

    @Synchronized
    fun send(packet: ByteArray) {
        for (n in doors) {
            try {
                socket.networkInterface = n
                socket.send(DatagramPacket(packet, packet.size, group))
            } catch (e: IOException) {
                // That Wi-Fi has gone; the next network change reopens us.
            }
        }
    }

    fun close() = socket.close()

    companion object {
        private const val PORT = 47800
        private const val NAMES = "(wlan|swlan|ap|softap|eth|p2p|wifi).*"

        /** The networks there are, and our addresses in them. */
        private fun state(names: String): String {
            val s = StringBuilder()
            try {
                for (n in Collections.list(NetworkInterface.getNetworkInterfaces()))
                    if (n.name.matches(Regex(names)) && n.isUp) s.append(n.name).append(Collections.list(n.inetAddresses))
            } catch (e: Exception) {
                // Between two networks.
            }
            return s.toString()
        }

        @JvmStatic
        fun same(a: ByteArray, b: ByteArray, bits: Int): Boolean {
            if (a.size != b.size) return false
            return (0 until bits).none { ((a[it / 8].toInt() xor b[it / 8].toInt()) shr (7 - it % 8)) and 1 != 0 }
        }
    }
}
