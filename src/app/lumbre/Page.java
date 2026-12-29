package app.lumbre;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import static java.nio.charset.StandardCharsets.UTF_8;

/** One conversation as a page that any browser can show, without Lumbre and without internet. What people wrote is only ever text in it. */
final class Page {
    private final StringBuilder s = new StringBuilder();
    private final DateFormat day = DateFormat.getDateInstance(DateFormat.FULL), hour = DateFormat.getTimeInstance(DateFormat.SHORT);
    private String last = "";

    Page(String title) {
        s.append("<!doctype html>\n<html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\">\n")
                .append("<meta http-equiv=\"Content-Security-Policy\" content=\"script-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'\">\n<title>")
                .append(plain(title)).append("</title>\n<style>body{font:17px sans-serif;max-width:640px;margin:auto;padding:16px;background:#fff1d6;color:#2b2230}")
                .append("h2{font-size:15px;text-align:center;margin:28px 0 12px}div{background:#fff;border-radius:14px;padding:10px 14px;margin:8px 48px 8px 0;overflow-wrap:break-word}")
                .append(".me{background:#ffd9a0;margin:8px 0 8px 48px}p{margin:4px 0;white-space:pre-wrap}small{color:#6b5f66}img,video,audio{max-width:100%;border-radius:10px;margin-top:4px}</style></head>\n<body><h1>")
                .append(plain(title)).append("</h1>\n");
    }

    /** One message. What: "audio", "img" or "video" for the file at that path, and null when there is only text. */
    void add(long time, String who, boolean mine, String text, String what, String path) {
        String d = day.format(new Date(time));
        if (!d.equals(last)) s.append("<h2>").append(plain(last = d)).append("</h2>\n");
        s.append(mine ? "<div class=\"me\">" : "<div>").append("<small>").append(plain(who)).append(" \u00b7 ").append(plain(hour.format(new Date(time)))).append("</small>");
        if (!text.isEmpty()) s.append("<p>").append(plain(text)).append("</p>");
        if (what != null) s.append('<').append(what).append(what.equals("img") ? " loading=\"lazy\"" : " controls preload=\"none\"").append(" src=\"").append(link(path)).append("\">")
                .append(what.equals("img") ? "" : "</" + what + ">");
        s.append("</div>\n");
    }

    byte[] done() {
        return (s + "</body></html>\n").getBytes(UTF_8);
    }

    static String plain(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** A path as it is written in a page. */
    static String link(String path) {
        StringBuilder out = new StringBuilder();
        for (byte b : path.getBytes(UTF_8))
            if (b >= '0' && b <= '9' || b >= 'a' && b <= 'z' || b >= 'A' && b <= 'Z' || "/._-".indexOf(b) >= 0) out.append((char) b);
            else out.append(String.format("%%%02X", b & 255));
        return out.toString();
    }

    /** A name that somebody has chosen, as the name of a file: it cannot lead to another folder, nor look like what it is not. */
    static String safe(String name) {
        String s = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}\\p{Cf}]", " ").replaceAll("\\s+", " ").replaceAll("^[. ]+", "");
        if (s.length() > 60) s = s.substring(0, s.offsetByCodePoints(0, s.codePointCount(0, 60)));
        s = s.replaceAll("[. ]+$", "");
        return s.isEmpty() ? "Lumbre" : s;
    }

    /** The same message always gets the same name, so that a second copy only adds what is new. */
    static String file(long time, String who, long id, String end) {
        return new SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(new Date(time)) + " " + safe(who) + String.format(" %04x", id & 0xFFFF) + end;
    }
}
