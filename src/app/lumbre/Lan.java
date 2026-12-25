package app.lumbre;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** The path through the air: same Wi-Fi, or one phone's hotspot. Works with no internet at all. */
final class Lan {
    private static final int PORT = 47800;
    private static final String NAMES = "(wlan|swlan|ap|softap|eth|p2p|wifi).*";

    private final InetSocketAddress group;
    private final MulticastSocket socket;
    private final List<NetworkInterface> doors = new ArrayList<>();
    private final String names, state;

    Lan(Consumer<byte[]> inbox) throws IOException {
        this(NAMES, inbox);
    }

    Lan(String names, Consumer<byte[]> inbox) throws IOException {
        this.names = names;
        state = state(names);
        group = new InetSocketAddress(InetAddress.getByName("239.77.66.82"), PORT);
        socket = new MulticastSocket(PORT);
        socket.setTimeToLive(1); // never leaves the local network
        for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            try {
                if (!n.isUp() || !n.getName().matches(names)) continue;
                socket.joinGroup(group, n);
                doors.add(n);
            } catch (IOException e) {
                // This interface cannot do multicast.
            }
        }
        new Thread(() -> listen(inbox), "lan").start();
    }

    /** The networks there are, and our addresses in them. */
    private static String state(String names) {
        StringBuilder s = new StringBuilder();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
                if (n.getName().matches(names) && n.isUp()) s.append(n.getName()).append(Collections.list(n.getInetAddresses()));
        } catch (IOException | RuntimeException e) {
            // Between two networks.
        }
        return s.toString();
    }

    /** Has a Wi-Fi come or gone since we opened? Android does not always say so. */
    boolean stale() {
        return !state(names).equals(state);
    }

    private void listen(Consumer<byte[]> inbox) {
        DatagramPacket d = new DatagramPacket(new byte[2048], 2048);
        while (!socket.isClosed()) {
            try {
                d.setLength(2048);
                socket.receive(d);
            } catch (IOException e) {
                return;
            }
            if (local(d.getAddress())) inbox.accept(Arrays.copyOf(d.getData(), d.getLength()));
        }
    }

    /** From this Wi-Fi, and not sent straight to our address from somewhere else. */
    private boolean local(InetAddress from) {
        for (NetworkInterface n : doors) for (java.net.InterfaceAddress a : n.getInterfaceAddresses()) if (same(a.getAddress().getAddress(), from.getAddress(), a.getNetworkPrefixLength())) return true;
        return false;
    }

    static boolean same(byte[] a, byte[] b, int bits) {
        if (a.length != b.length) return false;
        for (int i = 0; i < bits; i++) if (((a[i / 8] ^ b[i / 8]) >> 7 - i % 8 & 1) != 0) return false;
        return true;
    }

    boolean open() {
        return !doors.isEmpty();
    }

    synchronized void send(byte[] packet) {
        for (NetworkInterface n : doors) {
            try {
                socket.setNetworkInterface(n);
                socket.send(new DatagramPacket(packet, packet.length, group));
            } catch (IOException e) {
                // That Wi-Fi has gone; the next network change reopens us.
            }
        }
    }

    void close() {
        socket.close();
    }
}
