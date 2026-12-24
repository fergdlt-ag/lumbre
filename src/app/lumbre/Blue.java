package app.lumbre;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.ParcelUuid;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * The path with no network of any kind: Bluetooth Low Energy, for planes and emergencies. Needs Android 10.
 * Phones find each other by a secret name that changes daily, then open a direct channel. There is no
 * Bluetooth pairing, and none is needed: packets are already sealed. Each phone passes on what it hears,
 * so a voice can hop from phone to phone. Somebody else can connect too, but not stay: see Guests.
 */
final class Blue {
    /** An open channel to one other phone. One byte before each packet tells the two sizes apart. */
    private final class Link {
        final BluetoothSocket socket;
        final BlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(256);

        Link(BluetoothSocket socket) {
            this.socket = socket;
            Link out = guests.enter(this, now());
            if (out == this) {
                shut(socket);
                return;
            }
            if (out != null) shut(out.socket);
            links.add(this);
            clock.schedule(() -> {
                if (guests.stranger(this)) shut(socket);
            }, Guests.PROVE, TimeUnit.MILLISECONDS);
            Thread writer = new Thread(() -> {
                try {
                    while (true) {
                        byte[] packet = queue.take(), framed = new byte[packet.length + 1];
                        framed[0] = (byte) (packet.length == Keys.SEALED ? 1 : 2);
                        System.arraycopy(packet, 0, framed, 1, packet.length);
                        socket.getOutputStream().write(framed);
                    }
                } catch (IOException | InterruptedException e) {
                    shut(socket);
                }
            }, "blue-out");
            writer.start();
            new Thread(() -> {
                try {
                    DataInputStream in = new DataInputStream(socket.getInputStream());
                    while (true) {
                        int kind = in.readUnsignedByte();
                        if (kind != 1 && kind != 2) throw new IOException("lost our place");
                        byte[] packet = new byte[kind == 1 ? Keys.SEALED : Keys.SEALED_BIG];
                        in.readFully(packet);
                        inbox.accept(packet, this);
                    }
                } catch (IOException e) {
                    // Out of range.
                }
                links.remove(this);
                guests.leave(this);
                peers.values().remove(this);
                shut(socket);
                writer.interrupt();
                changed.run();
            }, "blue-in").start();
            changed.run();
        }
    }

    final List<UUID> names;  // ours, and older ones under which somebody may still be looking for the family
    private final long me = Keys.RANDOM.nextLong();
    private final BluetoothAdapter adapter;
    private final BluetoothServerSocket door;
    private final BluetoothLeAdvertiser beacon;
    private final BluetoothLeScanner scanner;
    private final BiConsumer<byte[], Object> inbox;
    private final Runnable changed;
    private final List<Link> links = new CopyOnWriteArrayList<>();
    private final Guests<Link> guests = new Guests<>();
    private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor();
    private final Map<Long, Link> peers = new ConcurrentHashMap<>();
    private final Map<Long, Long> tried = new ConcurrentHashMap<>();
    private final ExecutorService caller = Executors.newSingleThreadExecutor();
    private volatile boolean open = true;
    private boolean searching, gentle;
    private long switched;

    private final AdvertiseCallback shown = new AdvertiseCallback() { };
    private final ScanCallback seen = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            if (r.getScanRecord() != null) for (UUID n : names) {
                byte[] card = r.getScanRecord().getServiceData(new ParcelUuid(n));
                if (card != null && card.length == 9) meet(r.getDevice(), ByteBuffer.wrap(card, 1, 8).getLong(), card[0] & 255, !n.equals(names.get(0)));
            }
        }
    };
    private final ParcelUuid name;

    Blue(Context c, List<UUID> names, BiConsumer<byte[], Object> inbox, Runnable changed, boolean gently) throws IOException {
        this.names = names;
        name = new ParcelUuid(names.get(0));
        this.inbox = inbox;
        this.changed = changed;
        adapter = c.getSystemService(BluetoothManager.class).getAdapter();
        if (adapter == null || !adapter.isEnabled()) throw new IOException("Bluetooth is off");
        beacon = adapter.getBluetoothLeAdvertiser();
        scanner = adapter.getBluetoothLeScanner();
        if (beacon == null || scanner == null) throw new IOException("no Bluetooth LE");
        door = adapter.listenUsingInsecureL2capChannel(); // "insecure" means unpaired. Lumbre does the encryption
        new Thread(this::welcome, "blue-door").start();

        byte[] card = ByteBuffer.allocate(9).put((byte) door.getPsm()).putLong(me).array();
        beacon.startAdvertising(new AdvertiseSettings.Builder().setConnectable(true)
                        .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
                        .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).build(),
                new AdvertiseData.Builder().addServiceUuid(this.name).build(),
                new AdvertiseData.Builder().addServiceData(this.name, card).build(), shown);
        search(gently);
    }

    /** Searches gently, a tenth of the time, unless somebody is looking at the screen. Links that are open stay open. */
    void search(boolean gently) {
        long now = System.nanoTime() / 1_000_000;
        if (searching && (gently == gentle || now - switched < 7000)) return; // Android punishes those who switch too often
        if (searching) scanner.stopScan(seen);
        List<ScanFilter> known = new ArrayList<>();
        for (UUID n : names) known.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(n)).build());
        scanner.startScan(known,
                new ScanSettings.Builder().setScanMode(gently ? ScanSettings.SCAN_MODE_LOW_POWER : ScanSettings.SCAN_MODE_BALANCED).build(), seen);
        searching = true;
        gentle = gently;
        switched = now;
    }

    private void welcome() {
        while (open) {
            try {
                BluetoothSocket s = door.accept();
                try {
                    new Link(s);
                } catch (java.util.concurrent.RejectedExecutionException e) {
                    shut(s); // we are closing
                }
            } catch (IOException e) {
                open = false; // Bluetooth was switched off. Radio opens us again later
            }
        }
        changed.run();
    }

    /** Of two phones that see each other, the one with the higher number calls. One with an older name cannot see us, so we call. */
    private void meet(BluetoothDevice d, long peer, int psm, boolean older) {
        long now = now();
        Long last = tried.get(peer);
        if (!open || !older && peer >= me || peers.containsKey(peer) || !guests.room(now) || last != null && now - last < 15_000) return;
        tried.put(peer, now);
        caller.execute(() -> {
            BluetoothSocket s = null;
            try {
                s = d.createInsecureL2capChannel(psm);
                s.connect();
                Link l = new Link(s);
                peers.put(peer, l);
                if (!links.contains(l)) peers.remove(peer, l); // it broke at once
            } catch (IOException | RuntimeException e) {
                shut(s); // too far away; we will see it again
            }
        });
    }

    void send(byte[] packet, Object except) {
        for (Link l : links) if (l != except) l.queue.offer(packet); // a clogged link drops packets
    }

    private static long now() {
        return System.nanoTime() / 1_000_000;
    }

    /** This link has brought something that only the family can make. True the first time. */
    boolean prove(Object link) {
        return link instanceof Link && guests.prove((Link) link);
    }

    int count() {
        return guests.count();
    }

    boolean open() {
        return open && adapter.isEnabled();
    }

    void close() {
        open = false;
        caller.shutdown();
        clock.shutdownNow();
        try {
            beacon.stopAdvertising(shown);
            scanner.stopScan(seen);
        } catch (RuntimeException e) {
            // Bluetooth is already off.
        }
        shut(door);
        for (Link l : links) shut(l.socket);
    }

    private static void shut(java.io.Closeable c) {
        try {
            if (c != null) c.close();
        } catch (IOException e) {
            // Already closed.
        }
    }
}
