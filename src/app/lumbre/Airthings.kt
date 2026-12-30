package app.lumbre

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.function.BiConsumer
import java.util.function.Consumer

/** The air sensors of Airthings, over Bluetooth: no account, no cloud. What the bytes mean is in Airwave. */
class Airthings : Plugin("airthings", R.string.airthings, R.string.airthings_about) {
    override fun needs(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun scanner(c: Context): BluetoothLeScanner? = c.getSystemService(BluetoothManager::class.java).adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner

    private fun shown(r: ScanResult): ByteArray? = r.scanRecord?.getManufacturerSpecificData(Airwave.MAKER)

    /** Waits, but not longer than this. */
    private fun patient(end: CountDownLatch, seconds: Long) {
        try {
            end.await(seconds, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /** Until all of these have been seen, or time is up. With none, until time is up. */
    private fun look(c: Context, wanted: List<Long>): Map<Long, ScanResult> {
        val seen: MutableMap<Long, ScanResult> = ConcurrentHashMap()
        val s = scanner(c) ?: return seen
        val all = CountDownLatch(1)
        val heard = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val serial = Airwave.serial(shown(r))
                if (serial != 0L) seen[serial] = r
                if (wanted.isNotEmpty() && seen.keys.containsAll(wanted)) all.countDown()
            }

            override fun onScanFailed(error: Int) = all.countDown()
        }
        s.startScan(listOf(ScanFilter.Builder().setManufacturerData(Airwave.MAKER, ByteArray(0)).build()),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), heard)
        patient(all, LOOK)
        s.stopScan(heard)
        return seen
    }

    override fun find(c: Context, then: Consumer<List<Found>>) = Thread({
        var out: List<Found> = emptyList()
        try {
            out = look(c, emptyList()).map { (serial, r) -> Found(serial, r.rssi, Airwave.busy(shown(r))) }.sortedByDescending { it.strength } // the nearest first
        } catch (e: RuntimeException) {
            Log.w("lumbre", "airthings", e) // Bluetooth went off
        }
        Handler(Looper.getMainLooper()).post { then.accept(out) }
    }, "airthings").start()

    override fun read(c: Context, serials: List<Long>, says: BiConsumer<Long, Map<Int, Int>>) {
        val seen = look(c, serials)
        for (serial in serials) {
            val r = seen[serial]
            if (r == null || Airwave.busy(shown(r))) continue
            val v = ask(c, r.device, UUID.fromString(Airwave.where(serial)!!))
            if (v != null) says.accept(serial, Airwave.read(serial, v))
        }
    }

    /** Connects, reads one value, and leaves it in peace. */
    private fun ask(c: Context, d: BluetoothDevice, what: UUID): ByteArray? {
        val answer = Answer(what)
        val g = d.connectGatt(c, false, answer, BluetoothDevice.TRANSPORT_LE) ?: return null
        patient(answer.end, 25)
        g.disconnect()
        g.close()
        return answer.value
    }

    private class Answer(private val what: UUID) : BluetoothGattCallback() {
        val end = CountDownLatch(1)
        @Volatile var value: ByteArray? = null

        private fun came(v: ByteArray?, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) value = v
            end.countDown()
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            if (state != BluetoothProfile.STATE_CONNECTED || !g.discoverServices()) end.countDown()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            for (s in g.services) {
                val one = s.getCharacteristic(what)
                if (one != null && g.readCharacteristic(one)) return
            }
            end.countDown()
        }

        override fun onCharacteristicRead(g: BluetoothGatt, one: BluetoothGattCharacteristic, v: ByteArray, status: Int) = came(v, status)

        @Deprecated("Up to Android 12 it comes this way")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, one: BluetoothGattCharacteristic, status: Int) = came(one.value, status)
    }

    private companion object {
        const val LOOK = 20L // seconds. They show themselves every few
    }
}
