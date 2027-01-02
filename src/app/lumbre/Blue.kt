package app.lumbre

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.function.BiConsumer

/**
 * The path with no network of any kind: Bluetooth Low Energy, for planes and emergencies. Needs Android 10.
 * Phones find each other by a secret name that changes daily, then open a direct channel. There is no
 * Bluetooth pairing, and none is needed: packets are already sealed. Each phone passes on what it hears,
 * so a voice can hop from phone to phone. Somebody else can connect too, but not stay: see Guests.
 *
 * @param names ours, and older ones under which somebody may still be looking for the family
 */
class Blue @Throws(IOException::class) constructor(c: Context, @JvmField val names: List<UUID>, private val inbox: BiConsumer<ByteArray, Any>, private val changed: Runnable, gently: Boolean) {
    /** An open channel to one other phone. One byte before each packet tells the two sizes apart. */
    private inner class Link(val socket: BluetoothSocket) {
        val queue = ArrayBlockingQueue<ByteArray>(256)

        /** False if there is no room for it. */
        fun open(): Boolean {
            val out = guests.enter(this, now())
            if (out === this) {
                shut(socket)
                return false
            }
            if (out != null) shut(out.socket)
            links.add(this)
            clock.schedule(Runnable { if (guests.stranger(this)) shut(socket) }, Guests.PROVE, TimeUnit.MILLISECONDS)
            val writer = Thread({ write() }, "blue-out")
            writer.start()
            Thread({
                read()
                links.remove(this)
                guests.leave(this)
                peers.values.remove(this)
                shut(socket)
                writer.interrupt()
                changed.run()
            }, "blue-in").start()
            changed.run()
            return true
        }

        private fun write() {
            try {
                while (true) {
                    val packet = queue.take()
                    socket.outputStream.write(byteArrayOf(if (packet.size == Keys.SEALED) 1 else 2) + packet)
                }
            } catch (e: IOException) {
                shut(socket)
            } catch (e: InterruptedException) {
                shut(socket)
            }
        }

        private fun read() {
            try {
                val from = DataInputStream(socket.inputStream)
                while (true) {
                    val kind = from.readUnsignedByte()
                    if (kind != 1 && kind != 2) throw IOException("lost our place")
                    val packet = ByteArray(if (kind == 1) Keys.SEALED else Keys.SEALED_BIG)
                    from.readFully(packet)
                    inbox.accept(packet, this)
                }
            } catch (e: IOException) {
                // Out of range.
            }
        }
    }

    private val me = Keys.RANDOM.nextLong()
    private val adapter: BluetoothAdapter
    private val door: BluetoothServerSocket
    private val beacon: BluetoothLeAdvertiser
    private val scanner: BluetoothLeScanner
    private val links = CopyOnWriteArrayList<Link>()
    private val guests = Guests<Link>()
    private val clock = Executors.newSingleThreadScheduledExecutor()
    private val peers: MutableMap<Long, Link> = ConcurrentHashMap()
    private val tried: MutableMap<Long, Long> = ConcurrentHashMap()
    private val caller = Executors.newSingleThreadExecutor()
    @Volatile private var open = true

    private val seeker = Seeker(object : Seeker.Air {
        override fun now() = SystemClock.elapsedRealtime()

        override fun start(gently: Boolean, failed: Runnable): Runnable {
            val seen = Seen(failed) // a new one each time, so that Android never takes one search for another
            scanner.startScan(names.map { ScanFilter.Builder().setServiceUuid(ParcelUuid(it)).build() },
                ScanSettings.Builder().setScanMode(if (gently) ScanSettings.SCAN_MODE_LOW_POWER else ScanSettings.SCAN_MODE_BALANCED).build(), seen)
            val how = if (gently) Meter.While.GENTLE else Meter.While.EAGER
            Radio.meter.run(how, true, now())
            return Runnable {
                Radio.meter.run(how, false, now())
                scanner.stopScan(seen)
            }
        }

        override fun on() = adapter.isEnabled

        override fun later(ms: Long, what: Runnable) {
            clock.schedule(what, ms, TimeUnit.MILLISECONDS)
        }
    })

    private val shown = object : AdvertiseCallback() {}
    private inner class Seen(private val failed: Runnable) : ScanCallback() {
        override fun onScanFailed(error: Int) {
            Log.w("lumbre", "search: $error")
            failed.run()
        }

        override fun onScanResult(type: Int, r: ScanResult) {
            val record = r.scanRecord ?: return
            for (n in names) {
                val card = record.getServiceData(ParcelUuid(n))
                if (card != null && card.size == 9) meet(r.device, ByteBuffer.wrap(card, 1, 8).getLong(), card[0].toInt() and 255, n != names[0])
            }
        }
    }

    init {
        val a = c.getSystemService(BluetoothManager::class.java).adapter
        if (a == null || !a.isEnabled) throw IOException("Bluetooth is off")
        adapter = a
        beacon = a.bluetoothLeAdvertiser ?: throw IOException("no Bluetooth LE")
        scanner = a.bluetoothLeScanner ?: throw IOException("no Bluetooth LE")
        door = a.listenUsingInsecureL2capChannel() // "insecure" means unpaired. Lumbre does the encryption
        try {
            begin(gently)
        } catch (e: RuntimeException) {
            close() // nobody would close it later
            throw e
        }
    }

    private fun begin(gently: Boolean) {
        Thread({ welcome() }, "blue-door").start()

        val name = ParcelUuid(names[0])
        val card = ByteBuffer.allocate(9).put(door.psm.toByte()).putLong(me).array()
        beacon.startAdvertising(AdvertiseSettings.Builder().setConnectable(true)
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).build(),
            AdvertiseData.Builder().addServiceUuid(name).build(),
            AdvertiseData.Builder().addServiceData(name, card).build(), shown)
        seeker.want(gently)
    }

    /** Searches gently, a tenth of the time, unless somebody is looking at the screen. Links that are open stay open. */
    fun search(gently: Boolean) {
        try {
            seeker.want(gently)
        } catch (e: RuntimeException) {
            Log.w("lumbre", "search", e) // switched off in this moment, or no longer allowed
        }
    }

    private fun welcome() {
        while (open) {
            try {
                val s = door.accept()
                try {
                    Link(s).open()
                } catch (e: RejectedExecutionException) {
                    shut(s) // we are closing
                }
            } catch (e: IOException) {
                open = false // Bluetooth was switched off. Radio opens us again later
            }
        }
        changed.run()
    }

    /** Of two phones that see each other, the one with the higher number calls. One with an older name cannot see us, so we call. */
    private fun meet(d: BluetoothDevice, peer: Long, psm: Int, older: Boolean) {
        val now = now()
        val last = tried[peer]
        if (!open || !older && peer >= me || peers.containsKey(peer) || !guests.room(now) || last != null && now - last < 15_000) return
        tried[peer] = now
        caller.execute {
            var s: BluetoothSocket? = null
            try {
                s = d.createInsecureL2capChannel(psm)
                s.connect()
                val l = Link(s)
                l.open()
                peers[peer] = l
                if (!links.contains(l)) peers.remove(peer, l) // it broke at once
            } catch (e: Exception) {
                shut(s) // too far away; we will see it again
            }
        }
    }

    fun send(packet: ByteArray, except: Any?) {
        for (l in links) if (l !== except) l.queue.offer(packet) // a clogged link drops packets
    }

    private fun now() = System.nanoTime() / 1_000_000

    /** This link has brought something that only the family can make. True the first time. */
    fun prove(link: Any?) = link is Link && guests.prove(link)

    fun count() = guests.count()

    fun open() = open && adapter.isEnabled

    fun close() {
        open = false
        caller.shutdown()
        for (end in listOf({ seeker.close() }, { beacon.stopAdvertising(shown) })) try {
            end()
        } catch (e: RuntimeException) {
            // Bluetooth is already off.
        }
        clock.shutdownNow()
        shut(door)
        for (l in links) shut(l.socket)
    }

    private fun shut(c: Closeable?) {
        try {
            c?.close()
        } catch (e: IOException) {
            // Already closed.
        }
    }
}
