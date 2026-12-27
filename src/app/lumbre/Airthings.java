package app.lumbre;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** The air sensors of Airthings, over Bluetooth: no account, no cloud. What the bytes mean is in Airwave. */
final class Airthings extends Plugin {
    private static final int LOOK = 20_000; // they show themselves every few seconds

    Airthings() {
        super("airthings", R.string.airthings, R.string.airthings_about);
    }

    @Override
    String[] needs() {
        return Build.VERSION.SDK_INT >= 31 ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT} : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    private static BluetoothLeScanner scanner(Context c) {
        BluetoothAdapter a = c.getSystemService(BluetoothManager.class).getAdapter();
        return a == null || !a.isEnabled() ? null : a.getBluetoothLeScanner();
    }

    /** Until all of these have been seen, or time is up. With none, until time is up. */
    private static Map<Long, ScanResult> look(Context c, List<Long> wanted) {
        Map<Long, ScanResult> seen = new ConcurrentHashMap<>();
        BluetoothLeScanner s = scanner(c);
        if (s == null) return seen;
        CountDownLatch all = new CountDownLatch(1);
        ScanCallback heard = new ScanCallback() {
            @Override
            public void onScanResult(int type, ScanResult r) {
                long serial = r.getScanRecord() == null ? 0 : Airwave.serial(r.getScanRecord().getManufacturerSpecificData(Airwave.MAKER));
                if (serial != 0) seen.put(serial, r);
                if (!wanted.isEmpty() && seen.keySet().containsAll(wanted)) all.countDown();
            }

            @Override
            public void onScanFailed(int error) {
                all.countDown();
            }
        };
        s.startScan(Collections.singletonList(new ScanFilter.Builder().setManufacturerData(Airwave.MAKER, new byte[0]).build()),
                new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), heard);
        try {
            all.await(LOOK, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        s.stopScan(heard);
        return seen;
    }

    private static boolean busy(ScanResult r) {
        return Airwave.busy(r.getScanRecord().getManufacturerSpecificData(Airwave.MAKER));
    }

    @Override
    void find(Context c, Consumer<List<Found>> then) {
        new Thread(() -> {
            List<Found> out = new ArrayList<>();
            try {
                for (Map.Entry<Long, ScanResult> e : look(c, Collections.emptyList()).entrySet()) out.add(new Found(e.getKey(), e.getValue().getRssi(), busy(e.getValue())));
            } catch (RuntimeException e) {
                android.util.Log.w("lumbre", "airthings", e); // Bluetooth went off
            }
            out.sort((x, y) -> y.strength - x.strength); // the nearest first
            new Handler(Looper.getMainLooper()).post(() -> then.accept(out));
        }, "airthings").start();
    }

    @Override
    void read(Context c, List<Long> serials, BiConsumer<Long, Map<Integer, Integer>> says) {
        Map<Long, ScanResult> seen = look(c, serials);
        for (long serial : serials) {
            ScanResult r = seen.get(serial);
            if (r == null || busy(r)) continue;
            byte[] v = ask(c, r.getDevice(), UUID.fromString(Airwave.where(serial)));
            if (v != null) says.accept(serial, Airwave.read(serial, v));
        }
    }

    /** Connects, reads one value, and leaves it in peace. */
    private static byte[] ask(Context c, BluetoothDevice d, UUID what) {
        CountDownLatch end = new CountDownLatch(1);
        byte[][] out = new byte[1][];
        BluetoothGatt g = d.connectGatt(c, false, new BluetoothGattCallback() {
            @Override
            public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
                if (state == BluetoothProfile.STATE_CONNECTED && g.discoverServices()) return;
                end.countDown();
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt g, int status) {
                for (BluetoothGattService s : g.getServices()) {
                    BluetoothGattCharacteristic one = s.getCharacteristic(what);
                    if (one != null && g.readCharacteristic(one)) return;
                }
                end.countDown();
            }

            @Override
            public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic one, byte[] value, int status) {
                if (status == BluetoothGatt.GATT_SUCCESS) out[0] = value;
                end.countDown();
            }

            @Override
            @SuppressWarnings("deprecation") // up to Android 12 it comes this way
            public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic one, int status) {
                onCharacteristicRead(g, one, one.getValue(), status);
            }
        }, BluetoothDevice.TRANSPORT_LE);
        if (g == null) return null;
        try {
            end.await(25, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        g.disconnect();
        g.close();
        return out[0];
    }
}
