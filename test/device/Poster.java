package app.lumbre;

import java.awt.image.BufferedImage;
import java.io.File;

/** Runs on the computer: draws an invitation to hang on the wall in front of the emulated phone's camera. */
final class Poster {
    public static void main(String[] a) throws Exception {
        boolean[][] m = Qr.draw(Keys.create("127.0.0.1:1883", Keys.today(), 77).door(Keys.today(), 77, new byte[6], "127.0.0.1:1883").toBytes());
        int s = 24, n = (Qr.N + 8) * s;
        BufferedImage b = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            int u = x / s - 4, v = y / s - 4;
            b.setRGB(x, y, u >= 0 && v >= 0 && u < Qr.N && v < Qr.N && m[v][u] ? 0 : 0xFFFFFF);
        }
        javax.imageio.ImageIO.write(b, "png", new File(a[0]));
    }
}
