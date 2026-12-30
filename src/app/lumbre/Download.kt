package app.lumbre

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL

/** The only place that fetches something from the web: maps and names, and in the version of GitHub also its updates. */
object Download {
    private const val MOST = 8 shl 20

    @JvmStatic
    @Throws(IOException::class)
    fun get(url: String): ByteArray {
        val c = URL(url).openConnection()
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "Lumbre")
        return c.getInputStream().use { read(it) }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun read(from: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val b = ByteArray(16384)
        while (true) {
            val n = from.read(b)
            if (n <= 0) return out.toByteArray()
            out.write(b, 0, n)
            if (out.size() > MOST) throw IOException("too big")
        }
    }
}
