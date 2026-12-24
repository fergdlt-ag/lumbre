package app.lumbre;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Just enough of an MQTT 3.1.1 server for the test. */
final class Broker {
    final ServerSocket server = new ServerSocket(1883, 9, InetAddress.getByName("127.0.0.1"));
    final Map<Socket, Set<String>> subs = new ConcurrentHashMap<>();
    volatile boolean mute;
    volatile int calls;

    Broker() throws IOException {
        new Thread(() -> {
            while (!server.isClosed()) try { Socket s = server.accept(); calls++; new Thread(() -> serve(s)).start(); } catch (IOException e) { return; }
        }).start();
    }

    void close() throws IOException { server.close(); dropAll(); }

    void dropAll() throws IOException { for (Socket s : subs.keySet()) s.close(); }

    void serve(Socket s) {
        subs.put(s, ConcurrentHashMap.newKeySet());
        try (Socket client = s) {
            DataInputStream in = new DataInputStream(client.getInputStream());
            while (true) {
                int type = in.readUnsignedByte(), size = 0, mul = 1, b;
                do { b = in.readUnsignedByte(); size += (b & 127) * mul; mul *= 128; } while (b > 127);
                byte[] d = new byte[size];
                in.readFully(d);
                DataInputStream v = new DataInputStream(new ByteArrayInputStream(d));
                if (type == 0x10) {
                    if (!v.readUTF().equals("MQTT") || v.read() != 4 || v.read() != 2 || v.readShort() != 1800 || v.readUTF().length() != 20 || v.available() != 0) throw new IOException("bad connect");
                    reply(s, 0x20, 2, 0, 0);
                } else if (type == 0x82) {
                    int id = v.readShort(), n = 0;
                    while (v.available() > 0) { subs.get(s).add(v.readUTF()); if (v.read() != 0) throw new IOException("qos"); n++; }
                    int[] ack = new int[3 + n]; ack[0] = 2 + n; ack[2] = id;
                    reply(s, 0x90, ack);
                } else if (type == 0xA2) { int id = v.readShort(); subs.get(s).remove(v.readUTF()); reply(s, 0xB0, 2, id >> 8, id);
                } else if (type == 0xC0) { if (!mute) reply(s, 0xD0, 0); }
                else if (type == 0x30) {
                    String t = v.readUTF();
                    ByteArrayOutputStream o = new ByteArrayOutputStream();
                    o.write(type); int n = size; do { o.write(n > 127 ? n & 127 | 128 : n); n >>= 7; } while (n > 0);
                    o.write(d);
                    byte[] frame = o.toByteArray();
                    for (Map.Entry<Socket, Set<String>> e : subs.entrySet()) if (e.getValue().contains(t)) {
                        Socket target = e.getKey();
                        try {
                            synchronized (target) { target.getOutputStream().write(frame); }
                        } catch (IOException gone) {
                            subs.remove(target);
                            try { target.close(); } catch (IOException ignored) { }
                        }
                    }
                } else throw new IOException("type " + type);
            }
        } catch (IOException e) { if (String.valueOf(e.getMessage()).startsWith("bad")) e.printStackTrace(); }
        finally { subs.remove(s); }
    }

    static void reply(Socket s, int type, int... rest) throws IOException {
        byte[] b = new byte[rest.length + 1]; b[0] = (byte) type;
        for (int i = 0; i < rest.length; i++) b[i + 1] = (byte) rest[i];
        synchronized (s) { s.getOutputStream().write(b); }
    }
}
