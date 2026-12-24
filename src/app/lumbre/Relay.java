package app.lumbre;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * The path through the internet: a tiny MQTT 3.1.1 client. Any MQTT server works.
 * The server only ever sees sealed packets and a random-looking topic.
 */
final class Relay {
    private final String address;
    private final Supplier<List<String>> topics;
    private final Consumer<byte[]> inbox;
    private final Consumer<Boolean> link;
    private volatile Socket socket;
    private volatile Line out;
    private volatile boolean closed;
    private int naps;
    private long due;
    private boolean network = true, rush;
    private final Object nap = new Object();

    Relay(String address, Supplier<List<String>> topics, Consumer<byte[]> inbox, Consumer<Boolean> link) {
        this.address = address;
        this.topics = topics;
        this.inbox = inbox;
        this.link = link;
        new Thread(this::run, "relay").start();
    }

    private void run() {
        while (!closed) {
            try {
                connect();
            } catch (Exception e) {
                // No network, or the server hung up. Wait below and try again.
            }
            out = null;
            hangUp();
            link.accept(false);
            synchronized (nap) {
                long pause = Math.min(1000L << Math.min(naps++, 10), 15 * 60_000); // 1 s, 2 s ... 15 minutes
                due = System.currentTimeMillis() + pause;
                try {
                    // Without a network there is nothing to try: we sleep until Android tells us of one.
                    while (!closed && !rush && (!network || System.currentTimeMillis() < due))
                        nap.wait(network ? Math.max(1, due - System.currentTimeMillis()) : 0);
                } catch (InterruptedException e) {
                    return;
                }
                rush = false;
            }
        }
    }

    private void connect() throws IOException {
        int colon = address.lastIndexOf(':'), port = Integer.parseInt(address.substring(colon + 1));
        String host = address.substring(0, colon);
        Socket plain = new Socket();
        socket = plain;
        plain.connect(new InetSocketAddress(host, port), 10_000);
        plain.setTcpNoDelay(true);
        plain.setSoTimeout(15_000);
        if (port != 1883) { // 1883 is plain MQTT, for a relay at home. Packets are sealed either way.
            SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(plain, host, port, true);
            SSLParameters check = tls.getSSLParameters();
            check.setEndpointIdentificationAlgorithm("HTTPS"); // refuse a certificate for another host
            tls.setSSLParameters(check);
            socket = tls;
            tls.startHandshake();
        }
        DataInputStream in = new DataInputStream(socket.getInputStream());
        Line o = new Line(socket);

        StringBuilder id = new StringBuilder();
        for (byte b : Keys.random(10)) id.append(String.format("%02x", b));
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(body);
        d.writeUTF("MQTT");
        d.write(new byte[]{4, 2}); // version 3.1.1, clean session
        d.writeShort(1800);        // keep-alive: 30 minutes, we check far more often
        d.writeUTF(id.toString());
        frame(o, 0x10, body.toByteArray());

        body.reset();
        d.writeShort(1);
        List<String> known = topics.get();
        for (String t : known) {
            d.writeUTF(t);
            d.write(0);
        }
        frame(o, 0x82, body.toByteArray());

        while (!closed) {
            int type = in.readUnsignedByte(), size = 0, shift = 0, b;
            do {
                b = in.readUnsignedByte();
                size |= (b & 127) << shift;
                shift += 7;
            } while (b > 127 && shift < 28);
            if (size > 2048) { // nothing of ours is so large: let it go by, rather than hang up and be sent it again
                if (type >> 4 != 3) throw new IOException("lost our place"); // only what others publish can be of any size
                byte[] junk = new byte[2048];
                for (int left = size; left > 0; left -= Math.min(left, junk.length)) in.readFully(junk, 0, Math.min(left, junk.length));
                o.answered();
                continue;
            }
            byte[] data = new byte[size];
            in.readFully(data);
            o.answered();
            if (type >> 4 == 2 && (size != 2 || data[1] != 0)) throw new IOException("refused");
            if (type >> 4 == 9 && out == null) { // subscribed: we are on the air
                socket.setSoTimeout(0);
                synchronized (nap) { naps = 0; }
                out = o;
                for (String t : topics.get()) if (!known.contains(t)) follow(t, true); // asked for while we were still connecting
                link.accept(true);
            }
            if (type >> 4 == 3 && size > 2) {
                int skip = 2 + ((data[0] & 255) << 8 | data[1] & 255);
                if (skip > size) throw new IOException("malformed");
                inbox.accept(java.util.Arrays.copyOfRange(data, skip, size));
            }
        }
    }

    /** Listens on one more topic, or stops. After a new connection, "topics" has to name it. */
    void follow(String topic, boolean yes) {
        Line o = out;
        if (o == null) return;
        byte[] t = topic.getBytes(UTF_8), body = new byte[4 + t.length + (yes ? 1 : 0)];
        body[1] = 2;
        body[3] = (byte) t.length;
        System.arraycopy(t, 0, body, 4, t.length);
        write(o, yes ? 0x82 : 0xA2, body);
    }

    void send(String topic, byte[] packet) {
        Line o = out;
        if (o == null) return;
        byte[] t = topic.getBytes(UTF_8), body = new byte[2 + t.length + packet.length];
        body[1] = (byte) t.length;
        System.arraycopy(t, 0, body, 2, t.length);
        System.arraycopy(packet, 0, body, 2 + t.length, packet.length);
        write(o, 0x30, body);
    }

    /** A foreground event and a network callback can ask at almost the same time. */
    void beat() {
        beat(System.nanoTime());
    }

    void beat(long now) {
        Line o = out;
        if (o == null) synchronized (nap) {
            nap.notifyAll(); // the phone was asleep: perhaps the pause is over
        }
        else if (!o.pulse(now)) {
            o.hangUp();
            if (out == o) wake();
        }
    }

    /** Each connection owns its pending pulse and closes only its own socket. */
    static final class Line extends DataOutputStream {
        private final Socket owner;
        private final Object ping = new Object();
        private boolean waiting;
        private long sent;

        Line(Socket owner) throws IOException {
            super(owner.getOutputStream());
            this.owner = owner;
        }

        void answered() {
            synchronized (ping) { waiting = false; }
        }

        boolean pulse(long now) {
            synchronized (ping) {
                if (waiting) return now - sent < 5_000_000_000L;
                waiting = true;
                sent = now;
            }
            Relay.write(this, 0xC0, new byte[0]);
            return true;
        }

        void hangUp() {
            try {
                owner.close();
            } catch (IOException ignored) { }
        }
    }

    /** Android says whether there is any network at all. */
    void network(boolean yes) {
        synchronized (nap) {
            network = yes;
        }
        if (yes) wake();
        else hangUp();
    }

    /** Somebody is looking: no more waiting. */
    void hurry() {
        if (out == null) wake();
    }

    void reconnect() {
        hangUp();
        wake();
    }

    void close() {
        closed = true;
        reconnect();
    }

    private void wake() {
        synchronized (nap) {
            naps = 0;
            rush = network;
            nap.notifyAll();
        }
    }

    private void hangUp() {
        Socket s = socket;
        try {
            if (s != null) s.close();
        } catch (IOException e) {
            // Already gone.
        }
    }

    private static void write(Line o, int type, byte[] body) {
        try {
            frame(o, type, body);
        } catch (IOException e) {
            o.hangUp(); // the reading thread notices and reconnects
        }
    }

    private static void frame(DataOutputStream o, int type, byte[] body) throws IOException {
        ByteArrayOutputStream f = new ByteArrayOutputStream(body.length + 4);
        f.write(type);
        int n = body.length;
        do {
            f.write(n > 127 ? n & 127 | 128 : n);
            n >>= 7;
        } while (n > 0);
        f.write(body);
        synchronized (o) {
            o.write(f.toByteArray());
            o.flush();
        }
    }
}
