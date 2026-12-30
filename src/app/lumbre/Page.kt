package app.lumbre

import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One conversation as a page that any browser can show, without Lumbre and without internet. What people wrote is only ever text in it. */
class Page(title: String) {
    private val s = StringBuilder()
    private val day = DateFormat.getDateInstance(DateFormat.FULL)
    private val hour = DateFormat.getTimeInstance(DateFormat.SHORT)
    private var last = ""

    init {
        s.append("<!doctype html>\n<html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\">\n")
            .append("<meta http-equiv=\"Content-Security-Policy\" content=\"script-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'\">\n<title>")
            .append(plain(title)).append("</title>\n<style>body{font:17px sans-serif;max-width:640px;margin:auto;padding:16px;background:#fff1d6;color:#2b2230}")
            .append("h2{font-size:15px;text-align:center;margin:28px 0 12px}div{background:#fff;border-radius:14px;padding:10px 14px;margin:8px 48px 8px 0;overflow-wrap:break-word}")
            .append(".me{background:#ffd9a0;margin:8px 0 8px 48px}p{margin:4px 0;white-space:pre-wrap}small{color:#6b5f66}img,video,audio{max-width:100%;border-radius:10px;margin-top:4px}</style></head>\n<body><h1>")
            .append(plain(title)).append("</h1>\n")
    }

    /** One message. What: "audio", "img" or "video" for the file at that path, and null when there is only text. */
    fun add(time: Long, who: String, mine: Boolean, text: String, what: String?, path: String?) {
        val d = day.format(Date(time))
        if (d != last) s.append("<h2>").append(plain(d)).append("</h2>\n")
        last = d
        s.append(if (mine) "<div class=\"me\">" else "<div>").append("<small>").append(plain(who)).append(" \u00b7 ").append(plain(hour.format(Date(time)))).append("</small>")
        if (text.isNotEmpty()) s.append("<p>").append(plain(text)).append("</p>")
        if (what != null) s.append('<').append(what).append(if (what == "img") " loading=\"lazy\"" else " controls preload=\"none\"").append(" src=\"").append(link(path!!)).append("\">")
            .append(if (what == "img") "" else "</$what>")
        s.append("</div>\n")
    }

    fun done(): ByteArray = (s.toString() + "</body></html>\n").toByteArray()

    companion object {
        @JvmStatic
        fun plain(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

        /** A path as it is written in a page. */
        @JvmStatic
        fun link(path: String): String {
            val out = StringBuilder()
            for (b in path.toByteArray()) {
                val c = (b.toInt() and 255).toChar()
                if (c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z' || c in "/._-") out.append(c)
                else out.append(String.format("%%%02X", b.toInt() and 255))
            }
            return out.toString()
        }

        /** A name that somebody has chosen, as the name of a file: it cannot lead to another folder, nor look like what it is not. */
        @JvmStatic
        fun safe(name: String): String {
            var s = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}\\p{Cf}]"), " ").replace(Regex("\\s+"), " ").replace(Regex("^[. ]+"), "")
            if (s.length > 60) s = s.substring(0, s.offsetByCodePoints(0, s.codePointCount(0, 60)))
            s = s.replace(Regex("[. ]+$"), "")
            return s.ifEmpty { "Lumbre" }
        }

        /** The same message always gets the same name, so that a second copy only adds what is new. */
        @JvmStatic
        fun file(time: Long, who: String, id: Long, end: String): String =
            SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(Date(time)) + " " + safe(who) + String.format(" %04x", id and 0xFFFF) + end
    }
}
