package ir.moalla.voicetype;

import java.util.ArrayDeque;

/** نوشتن در کادر: متن زنده جای خودش عوض می‌شود تا قطعی شود، و هیچ وقت به نوشته‌ی خود کاربر دست نمی‌خورد. */
final class Typer {
    private String live = "";   // متن زنده‌ای که الان در کادر است
    private String lead;        // فاصله‌ای که پیش از اولین کلمه لازم است؛ null یعنی هنوز معلوم نشده
    private final ArrayDeque<String> written = new ArrayDeque<>();

    /** کادر تازه: آن‌چه در کادر قبلی بود دیگر به ما ربطی ندارد. */
    void begin() {
        live = "";
        lead = null;
        written.clear();
    }

    boolean hasLive() { return !live.isEmpty(); }

    /** @return false یعنی کاربر خودش دست به متن زده یا مکان‌نما را جابه‌جا کرده؛ چیزی نوشته نشد */
    boolean write(Conn c, String fixed, String now) {
        if (fixed.isEmpty() && (now.isEmpty() ? live.isEmpty() : live.equals((lead == null ? "" : lead) + now))) return true;
        if (!live.isEmpty() && !still(c, live)) {
            c.keep();
            live = "";
            lead = null;
            return false;
        }
        if (lead == null) lead = needsSpace(c.before(1)) ? " " : "";
        String done = fixed.isEmpty() ? "" : lead + fixed;
        String next = now.isEmpty() ? "" : (fixed.isEmpty() ? lead : "") + now;
        c.put(live, done, next);
        live = next;
        if (!done.isEmpty()) { written.push(done); lead = ""; }
        return true;
    }

    /** متن زنده همان‌طور که دیده می‌شود می‌ماند و دیگر عوض نمی‌شود. */
    void settle(Conn c) {
        if (live.isEmpty()) return;
        if (c != null) c.keep();
        live = "";
        lead = null;
    }

    void newLine(Conn c, int count) {
        String s = count == 1 ? "\n" : "\n\n";
        c.put(live, s, "");
        live = "";
        lead = "";
        written.push(s);
    }

    /** آخرین تکه‌ای را که نوشته شده برمی‌دارد، اگر هنوز همان‌جا پیش از مکان‌نماست. */
    boolean undo(Conn c) {
        if (written.isEmpty() || !still(c, written.peek())) return false;
        c.delete(written.pop().length());
        return true;
    }

    /** علامتی مثل «،» به کلمه‌ی قبل می‌چسبد، نه به فاصله‌ی بعد از آن. */
    void mark(Conn c, String mark) {
        settle(c);
        String b = c.before(2);
        if (b != null && b.length() == 2 && b.charAt(1) == ' ' && b.charAt(0) > ' ') {
            c.delete(1);
            // «.» بعد از «،» یا علامت دیگر، جای آن می‌نشیند
            if (".،؛:؟!".indexOf(b.charAt(0)) >= 0) c.delete(1);
        }
        c.put("", mark + " ", "");
        lead = "";
        written.clear();
    }

    private static boolean still(Conn c, String text) {
        String b = c.before(text.length());
        if (b == null) return true;
        // بعضی کادرها فاصله یا نیم‌فاصله را عوض می‌کنند؛ فقط حرف‌ها مقایسه می‌شوند
        String x = letters(b), y = letters(text);
        return y.isEmpty() ? b.length() == text.length() : x.equals(y);
    }

    private static String letters(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) b.append(s.charAt(i));
        return b.toString();
    }

    private static boolean needsSpace(String before) {
        if (before == null || before.isEmpty()) return false;
        char c = before.charAt(before.length() - 1);
        return !Character.isWhitespace(c) && c != '\u00a0' && c != '\u200c' && "([{«\"'/@#".indexOf(c) < 0;
    }
}
