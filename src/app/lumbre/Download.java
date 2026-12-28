package app.lumbre;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;

/** The only place that fetches something from the web: maps and names, and in the version of GitHub also its updates. */
final class Download {
    private static final int MOST = 8 << 20;

    static byte[] get(String url) throws IOException {
        URLConnection c = new URL(url).openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(20_000);
        c.setRequestProperty("User-Agent", "Lumbre");
        try (InputStream in = c.getInputStream()) {
            return read(in);
        }
    }

    static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) {
            out.write(b, 0, n);
            if (out.size() > MOST) throw new IOException("too big");
        }
        return out.toByteArray();
    }
}
