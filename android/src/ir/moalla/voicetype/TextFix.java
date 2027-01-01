package ir.moalla.voicetype;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * مرتب کردن سبکِ متن پیش از نوشتن؛ همان قاعده‌های نسخه‌ی ویندوز (src/TextFix.cs).
 * فقط چیزهایی درست می‌شود که بی‌خطرند و معنی جمله را عوض نمی‌کنند.
 */
final class TextFix {
    /** کلمه‌ی پایانِ دلخواه کاربر، به شکلِ plain. */
    static volatile String finishWord = "";
    private static final Pattern SPACES = Pattern.compile("[ \\t]{2,}");
    private static final Pattern BEFORE_MARK = Pattern.compile("[ \\t]+(?=[،؛؟!?.,:;](?:\\s|$))");
    private static final Pattern AFTER_MARK = Pattern.compile("(?<=[،؛])(?=[^\\s\\d۰-۹»\")])");
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?؟…])\\s+");

    static String clean(String t, boolean latinDigits) {
        if (t == null || t.isEmpty()) return "";
        t = t.trim();
        StringBuilder b = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            switch (c) {
                case '\u064A': case '\u0649': c = '\u06CC'; break;              // ي و ى عربی ← ی
                case '\u0643': c = '\u06A9'; break;                             // ك عربی ← ک
                case ',': if (afterPersian(b) && !digitAt(t, i + 1)) c = '،'; break;
                case ';': if (afterPersian(b)) c = '؛'; break;
                case '?': if (afterPersian(b)) c = '؟'; break;
            }
            if (c >= '\u0660' && c <= '\u0669') c = (char) (c - 0x0660 + 0x06F0); // رقم عربی ← رقم فارسی
            b.append(c);
        }
        t = latinDigits ? latinDigits(b.toString()) : persianDigits(b.toString());
        t = BEFORE_MARK.matcher(t).replaceAll("");
        t = AFTER_MARK.matcher(t).replaceAll(" ");
        return halfSpaces(SPACES.matcher(t).replaceAll(" ").trim());
    }

    /** «می خواهم» و «کتاب ها» با نیم‌فاصله نوشته شوند. */
    static String halfSpaces(String t) {
        if (!Settings.halfSpace() || t.indexOf(' ') < 0) return t;
        String[] w = t.split(" ", -1);
        StringBuilder b = new StringBuilder(w[0]);
        String last = w[0];
        for (int i = 1; i < w.length; i++) {
            int n = 0;
            while (n < w[i].length() && Words.inWord(w[i].charAt(n))) n++;
            String word = w[i].substring(0, n), all = VoiceKeyboard.join(last, word);
            if (all == null) { b.append(' ').append(w[i]); last = w[i]; }
            else { b.setLength(b.length() - last.length()); b.append(all).append(w[i].substring(n)); last = all + w[i].substring(n); }
        }
        return b.toString();
    }

    private static boolean afterPersian(StringBuilder b) {
        for (int i = b.length() - 1; i >= 0; i--) {
            char c = b.charAt(i);
            if (c == ' ') continue;
            return (c >= '\u0600' && c <= '\u06FF') || c == '\u200C';
        }
        return false;
    }

    private static boolean digitAt(String t, int i) {
        return i < t.length() && ((t.charAt(i) >= '0' && t.charAt(i) <= '9') || (t.charAt(i) >= '۰' && t.charAt(i) <= '۹'));
    }

    private static boolean latinAt(String t, int i) {
        return i >= 0 && i < t.length() && ((t.charAt(i) >= 'a' && t.charAt(i) <= 'z') || (t.charAt(i) >= 'A' && t.charAt(i) <= 'Z'));
    }

    /** 123 ← ۱۲۳، مگر وقتی عدد به حرف لاتین چسبیده باشد (مثل mp3 یا A4). */
    static String persianDigits(String t) {
        char[] a = t.toCharArray();
        for (int i = 0; i < a.length; i++) {
            if (a[i] < '0' || a[i] > '9') continue;
            int end = i;
            while (end + 1 < a.length && a[end + 1] >= '0' && a[end + 1] <= '9') end++;
            if (!latinAt(t, i - 1) && !latinAt(t, end + 1))
                for (int k = i; k <= end; k++) a[k] = (char) (a[k] - '0' + '۰');
            i = end;
        }
        return new String(a);
    }

    private static String latinDigits(String t) {
        char[] a = t.toCharArray();
        for (int i = 0; i < a.length; i++) {
            if (a[i] >= '۰' && a[i] <= '۹') a[i] = (char) (a[i] - '۰' + '0');
            else if (a[i] == '\u066B') a[i] = '.';   // ممیز
            else if (a[i] == '\u066C') a[i] = ',';   // جداکننده‌ی هزارگان
        }
        return new String(a);
    }

    /** جمله‌ها را جدا می‌کند تا دستور صوتیِ چسبیده به جمله‌ی قبل هم دیده شود. */
    static List<String> sentences(String t) {
        List<String> l = new ArrayList<>();
        for (String s : SENTENCE_END.split(t == null ? "" : t))
            if (!s.trim().isEmpty()) l.add(s.trim());
        return l;
    }

    /** «تمام»: شنیدن را تمام کن و بفرست. */
    static boolean finish(String t) {
        String p = plain(t);
        return done(t) || !p.isEmpty() && p.equals(finishWord);
    }

    /** کلمه‌ی تنهایی که با کلمه‌ی پایانِ کاربر فقط یک حرف فرق دارد؛ مدل کلمه‌ی تک را گاهی کمی اشتباه می‌شنود. */
    static boolean nearFinish(String t) {
        String a = plain(t), b = finishWord;
        if (b.length() < 4 || a.indexOf(' ') >= 0 || Math.abs(a.length() - b.length()) > 1) return false;
        int i = 0, x = a.length(), y = b.length();
        while (i < x && i < y && a.charAt(i) == b.charAt(i)) i++;
        while (x > i && y > i && a.charAt(x - 1) == b.charAt(y - 1)) { x--; y--; }
        return x - i <= 1 && y - i <= 1;
    }

    /** خودِ «تمام»، که همیشه کار می‌کند. */
    static boolean done(String t) { String p = plain(t); return p.equals("تمام") || p.equals("تموم"); }

    /** متن بدون نقطه‌گذاری و با حروف یکسان؛ برای مقایسه با دستورهای صوتی. */
    static String plain(String t) {
        StringBuilder b = new StringBuilder();
        String s = t.toLowerCase(Locale.ROOT);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c)) b.append(c == 'ي' || c == 'ى' ? 'ی' : c == 'ك' ? 'ک' : c);
            else if ((Character.isWhitespace(c) || c == '\u200c') && b.length() > 0 && b.charAt(b.length() - 1) != ' ') b.append(' ');
        }
        return b.toString().trim();
    }

    private TextFix() { }
}
