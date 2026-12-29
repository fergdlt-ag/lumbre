package app.lumbre;

import java.nio.charset.StandardCharsets;

import static app.lumbre.CoreTest.check;

/** What leaves Lumbre: names of files and pages, made of words that others have written. */
final class PageTest {
    static void run() {
        Page p = new Page("Ana <b>");
        p.add(1_700_000_000_000L, "\"Ana\"", false, "<script>alert('x')</script> & more", null, null);
        p.add(1_700_000_000_000L, "Ben", true, "", "img", "../Photos/A \"b\"#?/1.jpg");
        String s = new String(p.done(), StandardCharsets.UTF_8);
        check(!s.contains("<script>") && !s.contains("<b>") && s.contains("&lt;script&gt;alert(&#39;x&#39;)") && s.contains("script-src 'none'"), "what people write stays text");
        check(s.contains("src=\"../Photos/A%20%22b%22%23%3F/1.jpg\"") && s.indexOf("<h2>") == s.lastIndexOf("<h2>"), "links hold together, and a day is said once");

        check(Page.safe("../../etc/passwd").equals("etc passwd") && Page.safe("..").equals("Lumbre") && Page.safe(" a/b\\c:\u202Egpj.exe\u0000 ").equals("a b c gpj.exe"), "a name cannot lead elsewhere");
        String peaks = new String(new char[200]).replace("\0", "\uD83C\uDFD4");
        check(Page.safe("Pe\u00f1alara").equals("Pe\u00f1alara") && Page.safe(peaks).codePointCount(0, Page.safe(peaks).length()) == 30 && Page.safe("").equals("Lumbre"), "and stays readable, without half letters");
        check(Page.file(1_700_000_000_000L, "a/b", 0x12345, ".jpg").matches("2023-11-1[45] \\d\\d\\.\\d\\d\\.20 a b 2345\\.jpg"), "the same message, the same name");
    }
}
