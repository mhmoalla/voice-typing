package ir.moalla.voicetype;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.Map;

/**
 * مغز کیبورد: برداشتِ مدلِ سوایپ از مسیر انگشت را به کلمه تبدیل می‌کند، کلمه پیشنهاد می‌دهد و غلط تایپی را می‌فهمد.
 * دو کلمه‌ی قبل را هم در نظر می‌گیرد و از خود کاربر یاد می‌گیرد. به اندروید وابسته نیست.
 */
final class Words {
    static final String PERSIAN = "ضصثقفغعهخحجشسیبلاتنمکگظطژزرذدپوچ", ENGLISH = "qwertyuiopasdfghjklzxcvbnm";
    /** سهمِ جمله در سوایپ و پاداشِ کلمه‌ی بلندتر؛ با سوایپ‌های واقعی تنظیم شده‌اند (test/SwipeTest.java). */
    static float sentence = 0.9f, longer = 1.2f;
    static float vowel = 3, alike = 3;
    static float trust = -15.5f, rare = -12f, sure = 2.5f;
    /** کلمه‌ی پیش از مکان‌نما: START شروع جمله است و UNKNOWN چیزی که در واژه‌نامه نیست. */
    static final int START = 0, UNKNOWN = -1;

    /** فحش‌های انگلیسی: نوشته و کشیده می‌شوند، ولی تا کاربر خودش ننوشته بی‌مقدمه پیشنهاد نمی‌شوند و هیچ کلمه‌ای خودبه‌خود به آن‌ها عوض نمی‌شود. */
    private static final java.util.regex.Pattern RUDE = java.util.regex.Pattern.compile(
        "(.*fuck.*|(bull|horse|dip|ape|bat|chicken)?shit.*|bitch.*|cunts?|dick(s|heads?)?|whor(e|es|ing)|slut.*|puss(y|ies)|cocks?|cocksuck.*|porn.*|.*asshole.*|dumbass(es)?|tits?|titties|sex|sexy|boobs?|blowjobs?|bastards?)('s)?", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static final int SPARE = 4000, LONGEST = 30;
    /** شروعِ کلمه‌ای که از این نامحتمل‌تر شود دنبال نمی‌شود. */
    private static final double DEAD = Math.exp(-17);
    private static final float FAR = 1e9f, MISS = (float) Math.log(0.3), PAIR = (float) Math.log(0.8), TRIPLE = (float) Math.log(0.9);
    private final String letters;
    private final float[] keyX, keyY;
    private int count = 1;
    private final String[] text, plain;
    /** لگاریتم احتمالِ هر کلمه، بدون توجه به جمله. */
    private final float[] weight;
    /** همان، با توجه به کلمه‌های قبل؛ prepare پرش می‌کند. */
    private final float[] now;
    /** شماره‌ی کلیدهای هر کلمه، بی تکرارِ پشت سر هم. */
    private final byte[][] keys;
    /** دو حرفِ اول و اندازه‌ی هر کلمه؛ بیشترِ کلمه‌ها با همین کنار می‌روند و خودشان خوانده نمی‌شوند. */
    private final int[] head;
    private final byte[] size;
    /** کلمه‌هایی که می‌شود کشید، به ترتیبِ کلیدهایشان؛ و این‌که هر کدام چند کلیدِ اولش با قبلی یکی است. */
    private int[] order;
    private byte[] same;
    private int ordered;
    /** از نخ اصلی هم بی‌معطلی خوانده می‌شود. */
    private final ConcurrentHashMap<String, Integer> index = new ConcurrentHashMap<>(150000);

    private final int[] rows, tripleOf;
    private final char[] pairNext, tripleNext;
    private final byte[] pairP, tripleP;

    /** آن‌چه از خود کاربر یاد گرفته شده: «کلمه» و «کلمه کلمه». */
    private final HashMap<String, Integer> mine = new HashMap<>();
    private int mineTotal;
    private boolean changed;

    Words(InputStream list, InputStream model, boolean persian, String own) throws IOException {
        letters = persian ? PERSIAN : ENGLISH;
        int k = letters.length();
        keyX = new float[k];
        keyY = new float[k];
        for (int i = 0; i < k; i++) { // جای کلیدها در Board، برای فهمیدن این‌که کدام غلط طبیعی‌تر است
            int row = persian ? (i < 11 ? 0 : i < 22 ? 1 : 2) : (i < 10 ? 0 : i < 19 ? 1 : 2);
            keyX[i] = persian ? i - row * 11 : row == 0 ? i : row == 1 ? i - 9.5f : i - 17.5f;
            keyY[i] = row;
        }
        try (DataInputStream d = new DataInputStream(new java.io.BufferedInputStream(model, 1 << 16))) {
            if (d.readInt() != 0x4C4D3031) throw new IOException("bad model");
            int n = d.readInt(), pairs = d.readInt(), triples = d.readInt();
            rows = ints(d, n + 1);
            pairNext = chars(d, pairs);
            pairP = new byte[pairs];
            d.readFully(pairP);
            tripleOf = ints(d, triples);
            tripleNext = chars(d, triples);
            tripleP = new byte[triples];
            d.readFully(tripleP);
        }
        // کلمه‌های ته فهرست در آمارِ جمله‌ها (model) نیستند
        List<String> lines = new ArrayList<>(110000);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(list, "UTF-8"), 1 << 16)) { for (String l; (l = r.readLine()) != null; ) lines.add(l); }
        text = new String[lines.size() + 1 + SPARE];
        plain = new String[text.length];
        weight = new float[text.length];
        now = new float[text.length];
        keys = new byte[text.length][];
        head = new int[text.length];
        size = new byte[text.length];
        text[0] = plain[0] = "";
        for (String l : lines) {
            int tab = l.indexOf('\t');
            put(l.substring(0, tab), -Integer.parseInt(l.substring(tab + 1)) / 100f);
        }
        sort();
        for (String s : own.split("\n")) for (String w : s.trim().split("\\s+")) add(w, -9.5f);
    }

    private static int[] ints(DataInputStream d, int n) throws IOException {
        byte[] b = new byte[n * 4];
        d.readFully(b);
        int[] v = new int[n];
        java.nio.ByteBuffer.wrap(b).asIntBuffer().get(v);
        return v;
    }

    private static char[] chars(DataInputStream d, int n) throws IOException {
        byte[] b = new byte[n * 2];
        d.readFully(b);
        char[] v = new char[n];
        java.nio.ByteBuffer.wrap(b).asCharBuffer().get(v);
        return v;
    }

    private void put(String w, float p) {
        int i = count++;
        text[i] = w;
        plain[i] = plain(w);
        head[i] = head(plain[i]);
        size[i] = (byte) Math.min(127, plain[i].length());
        readyA = -9;
        weight[i] = p;
        keys[i] = code(w);
        index.put(w, i);
        if (w.indexOf('\u200c') >= 0) { String s = w.replace("\u200c", ""); if (!index.containsKey(s)) index.put(s, i); }
        if (order == null || !drawn(i)) return;
        int lo = 0, hi = ordered;
        while (lo < hi) { int m = (lo + hi) >>> 1; if (compare(keys[order[m]], keys[i]) < 0) lo = m + 1; else hi = m; }
        System.arraycopy(order, lo, order, lo + 1, ordered - lo);
        System.arraycopy(same, lo, same, lo + 1, ordered - lo);
        order[lo] = i;
        ordered++;
        same[lo] = lo == 0 ? 0 : same(keys[order[lo - 1]], keys[i]);
        if (lo + 1 < ordered) same[lo + 1] = same(keys[i], keys[order[lo + 1]]);
    }

    private static int head(String s) { return s.isEmpty() ? 0 : s.charAt(0) << 16 | (s.length() > 1 ? s.charAt(1) : 0); }

    /** شاید با یک غلط به این کلمه برسیم؛ اگر دو حرفِ اولِ هیچ‌کدام به هم نخورد، نه. */
    private static boolean maybe(int a, int b) { return a >>> 16 == b >>> 16 || (a & 0xffff) == (b & 0xffff) || a >>> 16 == (b & 0xffff) || (a & 0xffff) == b >>> 16; }

    private boolean drawn(int i) { return keys[i] != null && keys[i].length > 1 && keys[i].length <= LONGEST; }

    private void sort() {
        Integer[] l = new Integer[count];
        int n = 0;
        for (int i = 1; i < count; i++) if (drawn(i)) l[n++] = i;
        Arrays.sort(l, 0, n, (a, b) -> compare(keys[a], keys[b]));
        order = new int[text.length];
        same = new byte[text.length];
        for (int i = 0; i < n; i++) { order[i] = l[i]; same[i] = i == 0 ? 0 : same(keys[order[i - 1]], keys[order[i]]); }
        ordered = n;
    }

    private static byte same(byte[] a, byte[] b) {
        int i = 0;
        while (i < a.length && i < b.length && a[i] == b[i]) i++;
        return (byte) i;
    }

    private static int compare(byte[] a, byte[] b) {
        int i = same(a, b);
        return i < a.length && i < b.length ? a[i] - b[i] : a.length - b.length;
    }

    /** کلمه‌ای که در واژه‌نامه نیست اضافه می‌شود. */
    private void add(String w, float p) { if (w.length() > 1 && count < text.length && !index.containsKey(w) && code(w) != null) put(w, p); }

    private boolean rude(int i) { return letters == ENGLISH && !mine.containsKey(text[i]) && RUDE.matcher(text[i]).matches(); }

    int size() { return count - 1; }
    /** این کلمه، با هر نیم‌فاصله‌ای، در واژه‌نامه هست؟ */
    boolean has(String w) { return index.containsKey(w) || index.containsKey(w.replace("\u200c", "")) || index.containsKey(w.toLowerCase(java.util.Locale.ENGLISH)); }
    String word(int i) { return text[i]; }
    float weight(int i) { return weight[i]; }
    byte[] keys(int i) { return keys[i]; }
    synchronized boolean knows(String w) { Integer i = index.get(w); return i != null && text[i].equals(w) || index.containsKey(w.toLowerCase(java.util.Locale.ENGLISH)); }

    // ---------- جمله ----------

    static boolean inWord(char c) { return Character.isLetter(c) || c == '\u200c' || c == '\'' || mark(c); }

    /** اعراب: فتحه، کسره، ضمه، تنوین‌ها، تشدید، ساکن، الف کوتاه و همزه‌ی بالا. */
    static boolean mark(char c) { return c >= '\u064b' && c <= '\u0655' || c == '\u0670'; }

    static boolean marked(String s) { for (int i = 0; i < s.length(); i++) if (mark(s.charAt(i))) return true; return false; }

    /** کلمه بدون اعراب. */
    static String bare(String s) {
        if (!marked(s)) return s;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) if (!mark(s.charAt(i))) b.append(s.charAt(i));
        return b.toString();
    }

    /** دو کلمه‌ی آخرِ این متن. متن نباید وسط یک کلمه تمام شود. */
    synchronized int[] context(CharSequence s) {
        int[] r = { START, START };
        int end = s.length();
        for (int k = 1; k >= 0; k--) {
            while (end > 0 && " \u00a0،,؛;»)\"".indexOf(s.charAt(end - 1)) >= 0) end--;
            if (end == 0 || ".!?؟…:\n«(-".indexOf(s.charAt(end - 1)) >= 0) { r[k] = START; if (k == 1) r[0] = START; break; }
            int i = end;
            while (i > 0 && inWord(s.charAt(i - 1))) i--;
            r[k] = i == end ? UNKNOWN : id(bare(s.subSequence(i, end).toString()));
            if (i == end) { r[0] = UNKNOWN; break; }
            end = i;
        }
        return r;
    }

    private int id(String w) {
        Integer i = index.get(w);
        if (i == null) i = index.get(w.toLowerCase(java.util.Locale.ENGLISH));
        return i == null ? UNKNOWN : i;
    }

    private int readyA = -9, readyB = -9;

    /** احتمال هر کلمه بعد از این دو کلمه. */
    private void prepare(int a, int b) {
        if (a == readyA && b == readyB) return; // برای هر حرف از نو حساب نمی‌شود
        readyA = a;
        readyB = b;
        boolean known = b >= 0 && b < rows.length - 1;
        float miss = known ? MISS : 0;
        for (int i = 1; i < count; i++) now[i] = weight[i] + miss;
        if (known) for (int r = rows[b]; r < rows[b + 1]; r++) raise(pairNext[r], PAIR - (pairP[r] & 255) / 16f);
        if (known && a >= 0 && a < rows.length - 1 && b > 0) {
            long want = ((long) a << 16) | b;
            int lo = 0, hi = tripleOf.length;
            while (lo < hi) { int m = (lo + hi) >>> 1; if ((tripleOf[m] & 0xffffffffL) < want) lo = m + 1; else hi = m; }
            for (; lo < tripleOf.length && (tripleOf[lo] & 0xffffffffL) == want; lo++) raise(tripleNext[lo], TRIPLE - (tripleP[lo] & 255) / 16f);
        }
        if (mineTotal == 0) return;
        String last = b > 0 ? text[b] + " " : b == START ? " " : null;
        Integer seen = b > 0 ? mine.get(text[b]) : null;
        for (Map.Entry<String, Integer> e : mine.entrySet()) {
            String s = e.getKey();
            int space = s.indexOf(' ');
            if (space < 0) { Integer i = index.get(s); if (i != null) raise(i, (float) Math.log(e.getValue() / (mineTotal + 1500f))); }
            else if (last != null && s.startsWith(last)) { Integer i = index.get(s.substring(space + 1)); if (i != null) raise(i, (float) Math.log(e.getValue() / ((seen == null ? e.getValue() : Math.max(seen, e.getValue())) + 4f))); }
        }
    }

    private void raise(int i, float p) { if (i > 0 && p > now[i]) now[i] = p; }

    /** کلمه‌هایی که معمولاً بعد از این دو می‌آیند. */
    synchronized List<String> next(int a, int b, int want) {
        List<String> l = new ArrayList<>();
        if (b < 0) return l;
        prepare(a, b);
        int[] best = new int[want];
        for (int i = 1; i < count; i++) {
            if (now[i] < -9 || best[want - 1] > 0 && now[i] <= now[best[want - 1]] || rude(i)) continue;
            int at = want - 1;
            while (at > 0 && (best[at - 1] == 0 || now[best[at - 1]] < now[i])) { best[at] = best[at - 1]; at--; }
            best[at] = i;
        }
        for (int i : best) if (i > 0) l.add(text[i]);
        return l;
    }

    // ---------- نیم‌فاصله ----------

    private static final Set<String> TAILS = new HashSet<>(Arrays.asList("ها", "های", "هایی", "هایم", "هایت", "هایش", "هایمان", "هایتان", "هایشان", "هام", "هات", "هاش", "هامون", "هاتون", "هاشون", "هاست"));
    private static final Set<String> ENDS = new HashSet<>(Arrays.asList("ام", "ای", "اند", "ایم", "اید", "تر", "ترین", "ترها"));

    /** «می» و «خواهم» ← «می‌خواهم»؛ null یعنی این دو باید جدا بمانند. d شاید هنوز خوانده نشده باشد. */
    static String join(String a, String b, Words d) {
        if (a.length() < 2 || b.length() < 2 || a.indexOf('\u200c') >= 0 && !TAILS.contains(b)) return null;
        for (int i = 0; i < a.length(); i++) if (!inWord(a.charAt(i)) || a.charAt(i) < 128) return null;
        String all = a + '\u200c' + b;
        boolean verb = a.equals("می") || a.equals("نمی"), tail = TAILS.contains(b), end = ENDS.contains(b) && (b.length() > 2 || b.equals("تر") || a.endsWith("ه"));
        if (!verb && !tail && !end) return null;
        if (d == null) return tail ? all : null;
        if (tail && !a.equals("این") && !a.equals("آن") && !a.equals("اون") && d.index.containsKey(a)) return all;
        Integer i = d.index.get(all);
        return i != null && d.text[i].equals(all) ? all : null;
    }

    // ---------- یاد گرفتن از کاربر ----------

    /** کاربر این کلمه را بعد از آن یکی نوشت. کلمه‌ی ناآشنا از بار دوم شناخته می‌شود، مگر خودش بر آن پافشاری کرده باشد. */
    synchronized void learn(String before, String w, boolean sure) {
        w = bare(w);
        if (w.length() < 2 || w.length() > 24 || code(w) == null) return;
        Integer i = index.get(w);
        if (i == null) i = index.get(w.toLowerCase(java.util.Locale.ENGLISH));
        String s = i == null ? w : text[i];
        int n = plus(s);
        mineTotal++;
        readyA = -9;
        if (i == null && sure && n < 2) mine.put(s, n = 2); // وگرنه بعد از بسته شدنِ کیبورد فراموش می‌شد
        if (i == null && (sure || n >= 2)) add(s, -11f);
        int b = context(before)[1];
        if (index.containsKey(s) && b >= 0) plus(text[b] + " " + s);
        changed = true;
        if (mine.size() > 6000) for (java.util.Iterator<Map.Entry<String, Integer>> it = mine.entrySet().iterator(); it.hasNext(); ) if (it.next().getValue() < 2) it.remove();
    }

    /**
     * پیامی که با صدا نوشته شد و کاربر فرستادش: هر کلمه‌ی گفته‌شده‌ای که هنوز در متن مانده درست بوده است.
     * کلمه‌ای که کاربر عوض کرده دیگر در متن نیست، پس یاد گرفته نمی‌شود.
     */
    synchronized int learnSent(String sent, java.util.Set<String> spoken) {
        int n = 0;
        for (String[] w : each(sent)) if (spoken.contains(w[1]) && code(w[1]) != null) { learn(w[0], w[1], true); n++; }
        return n;
    }

    /** کلمه‌های متن، هر کدام با نوشته‌ی پیش از خودش. */
    static List<String[]> each(String s) {
        List<String[]> l = new ArrayList<>();
        for (int i = 0, a; i < s.length(); i++) {
            if (!inWord(s.charAt(i))) continue;
            a = i;
            while (i < s.length() && inWord(s.charAt(i))) i++;
            l.add(new String[] { s.substring(Math.max(0, a - 120), a), bare(s.substring(a, i)) });
        }
        return l;
    }

    private int plus(String s) {
        Integer n = mine.get(s);
        n = n == null ? 1 : n + 1;
        mine.put(s, n);
        return n;
    }

    /** آن‌چه یاد گرفته شده، برای نگه داشتن در گوشی؛ null یعنی از دفعه‌ی قبل چیزی عوض نشده. */
    synchronized String save() {
        if (!changed) return null;
        changed = false;
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Integer> e : mine.entrySet()) b.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        return b.toString();
    }

    synchronized void load(String saved) {
        readyA = -9;
        for (String l : saved.split("\n")) {
            int tab = l.indexOf('\t');
            if (tab < 1) continue;
            String s = l.substring(0, tab);
            int n = Integer.parseInt(l.substring(tab + 1));
            mine.put(s, n);
            if (s.indexOf(' ') < 0) { mineTotal += n; if (n >= 2) add(s, -11f); }
        }
    }

    /** حرف‌هایی که کلید جدا ندارند روی کلید اصلی‌شان نوشته می‌شوند. */
    static char key(char c) {
        switch (c) {
            case 'آ': case 'أ': case 'إ': case 'ء': return 'ا';
            case 'ئ': case 'ي': case 'ى': return 'ی';
            case 'ؤ': return 'و';
            case 'ك': return 'ک';
            case 'ة': return 'ت';
            case 'ۀ': return 'ه';
            default: return c >= 'A' && c <= 'Z' ? (char) (c + 32) : c;
        }
    }

    /** کلمه بدون نیم‌فاصله و با حرف‌های یک‌دست، برای مقایسه. */
    static String plain(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i), k = key(c);
            boolean skip = c == '\u200c' || c == '\'' || c == '’' || mark(c);
            if (b == null && (skip || k != c)) b = new StringBuilder(s.length()).append(s, 0, i);
            if (b != null && !skip) b.append(k);
        }
        return b == null ? s : b.toString();
    }

    byte[] code(String w) {
        String p = plain(w);
        byte[] b = new byte[p.length()];
        int n = 0;
        for (int i = 0; i < p.length(); i++) {
            int k = letters.indexOf(p.charAt(i));
            if (k < 0) return null;
            if (n == 0 || b[n - 1] != k) b[n++] = (byte) k;
        }
        return n == 0 ? null : Arrays.copyOf(b, n);
    }

    // ---------- سوایپ ----------

    /**
     * @param x,y,t مسیر انگشت و زمانِ هر نقطه
     * @param kx,ky وسط کلیدها به ترتیبِ letters
     * @param w,h   اندازه‌ی یک کلید
     * @param context دو کلمه‌ی قبل
     * @return بهترین کلمه‌ها، بهترین اول
     */
    synchronized List<String> swipe(Swipe net, float[] x, float[] y, float[] t, int n, float[] kx, float[] ky, float w, float h, int[] context, int want) {
        List<String> l = new ArrayList<>();
        if (n < 2) return l;
        // مدل کیبورد را یک مربعِ صفر تا یک می‌بیند: همه‌ی ستون‌ها، و سه ردیفِ حرف‌ها
        int k = letters.length(), columns = k == PERSIAN.length() ? 11 : 10;
        float top = Float.MAX_VALUE;
        for (int i = 0; i < k; i++) top = Math.min(top, ky[i]);
        float[] px = new float[n], py = new float[n], cx = new float[k], cy = new float[k];
        for (int i = 0; i < n; i++) { px[i] = x[i] / w / columns; py[i] = ((y[i] - top) / h + 0.5f) / 3; }
        for (int i = 0; i < k; i++) { cx[i] = kx[i] / w / columns; cy[i] = ((ky[i] - top) / h + 0.5f) / 3; }
        float[][] p = net.run(Swipe.even(px, py, t, n), cx, cy, k);
        prepare(context[0], context[1]);

        // احتمالِ هر لحظه نسبت به بهترین انتخابِ همان لحظه
        int end = Swipe.STEPS;
        for (float[] r : p) {
            float best = 0;
            for (float v : r) best = Math.max(best, v);
            for (int i = 0; i < r.length; i++) r[i] /= best;
        }
        // کلمه‌های هم‌شروع یک بار حساب می‌شوند: on[j] یعنی انگشت روی کلیدِ jاُم است و off[j] یعنی از آن گذشته
        double[][] on = new double[LONGEST + 1][end], off = new double[LONGEST + 1][end];
        double stay = 1;
        for (int i = 0; i < end; i++) off[0][i] = stay *= p[i][0];
        int[] best = new int[want];
        float[] score = new float[want];
        Arrays.fill(best, -1);
        Arrays.fill(score, -FAR);
        int ready = 0, dead = Integer.MAX_VALUE;
        for (int q = 0; q < ordered; q++) {
            if (same[q] >= dead) continue;
            dead = Integer.MAX_VALUE;
            ready = Math.min(ready, same[q]);
            int id = order[q];
            byte[] c = keys[id];
            while (ready < c.length) {
                double[] a = on[ready], b = off[ready], a2 = on[ready + 1], b2 = off[ready + 1];
                int key = c[ready] + 1;
                double high = a2[0] = ready == 0 ? p[0][key] : 0;
                b2[0] = 0;
                for (int i = 1; i < end; i++) {
                    a2[i] = p[i][key] * (a2[i - 1] + a[i - 1] + b[i - 1]);
                    b2[i] = p[i][0] * (b2[i - 1] + a2[i - 1]);
                    if (a2[i] + b2[i] > high) high = a2[i] + b2[i];
                }
                ready++;
                if (high < DEAD) { dead = ready; break; }
            }
            if (dead != Integer.MAX_VALUE) continue;
            double all = on[c.length][end - 1] + off[c.length][end - 1];
            if (all < 1e-60) continue;
            float s = (float) Math.log(all) + sentence * now[id] + longer * c.length;
            if (s <= score[want - 1]) continue;
            int at = want - 1;
            while (at > 0 && score[at - 1] < s) { score[at] = score[at - 1]; best[at] = best[at - 1]; at--; }
            score[at] = s;
            best[at] = id;
        }
        for (int i : best) if (i >= 0 && !l.contains(text[i])) l.add(text[i]);
        return l;
    }

    private static float far(float x, float y) { return x * x + y * y; }

    // ---------- پیشنهاد موقع تایپ ----------

    /** کلمه‌هایی که با این حرف‌ها شروع می‌شوند یا یک غلط با آن فرق دارند، با توجه به جمله. */
    synchronized List<String> suggest(String typed, int[] context, int want) {
        prepare(context[0], context[1]);
        String p = plain(typed);
        int n = p.length();
        int[] best = new int[want];
        float[] score = new float[want];
        Arrays.fill(best, -1);
        Arrays.fill(score, -FAR);
        int h = head(p);
        for (int i = 1; i < count; i++) {
            float s = now[i];
            int more = size[i] - n;
            // کلمه‌ای که دو حرفِ اولش فرق دارد دست‌کم یک غلط دارد، پس فقط اگر خیلی رایج باشد به جمعِ بهترین‌ها می‌رسد
            if (more < -1 || s + (n < 3 || head[i] == h ? 3 : -2.5f) <= score[want - 1] || (n < 3 ? head[i] >>> 16 != h >>> 16 : !maybe(h, head[i]))) continue;
            String q = plain[i];
            if (more >= 0 && q.startsWith(p)) s += more == 0 ? 3 : -0.2f * more;
            else if (n >= 3 && more <= 1 && near(p, q, q.length())) s -= slip(p, q);
            else if (n >= 4 && more > 0 && q.charAt(0) == p.charAt(0) && near(p, q, n)) s -= 7 + 0.2f * more;
            else continue;
            if (s <= score[want - 1] || rude(i) && (n < 3 || !q.startsWith(p))) continue;
            int at = want - 1;
            while (at > 0 && score[at - 1] < s) { score[at] = score[at - 1]; best[at] = best[at - 1]; at--; }
            score[at] = s;
            best[at] = i;
        }
        List<String> l = new ArrayList<>();
        for (int i : best) if (i >= 0) l.add(text[i]);
        return l;
    }

    /** کوتاه‌شده‌های انگلیسی که آپاستروفشان جا افتاده. آن‌هایی که خودشان کلمه‌اند (its, well, ill) این‌جا نیستند. */
    private static final HashMap<String, String> SHORT = new HashMap<>();
    static {
        SHORT.put("i", "I");
        for (String s : ("I'm I've don't can't won't didn't doesn't isn't aren't wasn't weren't haven't hasn't hadn't couldn't shouldn't wouldn't mustn't ain't that's what's here's there's where's who's how's "
            + "you're you've you'll you'd they're they've they'll they'd we've he's she's it'll it'd that'll that'd who'll y'all").split(" ")) SHORT.put(plain(s), s);
        // غلط‌های املاییِ رایج، و کوتاه‌نوشته‌هایی که نباید دست بخورند
        for (String s : ("wierd weird,tommorow tomorrow,tommorrow tomorrow,tomorow tomorrow,alot a lot,definately definitely,seperate separate,untill until,occured occurred,beleive believe,freind friend,"
            + "goverment government,thx thx,pls pls,plz plz,btw btw,idk idk,tbh tbh,brb brb,imo imo,lol lol").split(",")) { int i = s.indexOf(' '); SHORT.put(s.substring(0, i), s.substring(i + 1)); }
    }

    /** اگر کلمه‌ای که تمام شده غلط تایپی به نظر برسد، درستش را می‌گوید؛ وگرنه null. */
    synchronized String fix(String typed, int[] context) {
        if (marked(typed)) return null; // کسی که اعراب می‌گذارد می‌داند چه می‌نویسد
        if (typed.length() > 1 && typed.charAt(1) >= 'A' && typed.charAt(1) <= 'Z') return null; // NASA
        String whole = letters == ENGLISH ? SHORT.get(typed.toLowerCase(java.util.Locale.ENGLISH)) : null;
        if (whole != null) { Integer n = mine.get(typed); return n != null && n > 1 || whole.equals(typed) ? null : whole; }
        Integer same = index.get(typed);
        if (same != null && !text[same].equals(typed)) return text[same]; // «میخوام» ← «می‌خوام»
        if (same == null) same = index.get(typed.toLowerCase(java.util.Locale.ENGLISH));
        // واژه‌نامه از متن‌های واقعی آمده و غلط‌های رایج هم در آن هست؛ کلمه‌ی کمیابی که همسایه‌ی خیلی رایج دارد غلط حساب می‌شود
        if (typed.length() < 3 || same != null && weight[same] > rare) return null;
        Integer n = mine.get(typed);
        String p = plain(typed);
        if (n != null && n > 1 || code(typed) == null) return null;
        prepare(context[0], context[1]);
        float top = same == null ? trust : Math.max(trust, now[same] + sure), second = -FAR;
        int best = -1, h = head(p), n2 = p.length();
        for (int i = 1; i < count; i++) {
            if (now[i] <= second || same != null && i == same || size[i] - n2 > 1 || n2 - size[i] > 1 || !maybe(h, head[i]) || !near(p, plain[i], plain[i].length())) continue;
            float s = now[i] - slip(p, plain[i]);
            if (s > second && rude(i)) continue;
            if (s > top) { second = top; top = s; best = i; } else if (s > second) second = s;
        }
        return best < 0 || top - second < 1.2f && second > trust ? null : text[best];
    }

    // ---------- اصلاح با یک لمس ----------

    /** حرف‌هایی که مثل هم شنیده می‌شوند؛ خطای تایپ صوتی بیشتر از این جنس است. */
    private static final String[] SOUNDS = { "سصث", "زذضظ", "تط", "هح", "اع", "قغ", "بپ", "کگ", "جچ", "ژش", "یئ", "وؤ" };

    private static float swap(char a, char b) {
        if (a == b) return 0;
        for (String s : SOUNDS) if (s.indexOf(a) >= 0 && s.indexOf(b) >= 0) return s.length() > 2 || "تهاق".indexOf(s.charAt(0)) >= 0 ? 0.3f : 0.6f;
        return "اوی".indexOf(a) >= 0 && "اوی".indexOf(b) >= 0 ? 0.8f : 1;
    }

    /** چقدر باید a را عوض کرد تا b شود؛ بیشتر از limit یعنی دنبالش نرو. */
    private static float apart(String a, String b, float limit, float[] row) {
        int n = b.length();
        for (int j = 0; j <= n; j++) row[j] = j == 0 ? 0 : row[j - 1] + cheap(b.charAt(j - 1));
        for (int i = 1; i <= a.length(); i++) {
            float old = row[0], low = row[0] += cheap(a.charAt(i - 1));
            for (int j = 1; j <= n; j++) {
                float q = Math.min(old + swap(a.charAt(i - 1), b.charAt(j - 1)), Math.min(row[j] + cheap(a.charAt(i - 1)), row[j - 1] + cheap(b.charAt(j - 1))));
                old = row[j];
                row[j] = q;
                if (q < low) low = q;
            }
            if (low > limit) return FAR;
        }
        return row[n];
    }

    /** «ا» و «و» و «ی» و «ه» راحت‌تر جا می‌افتند. */
    private static float cheap(char c) { return "اویه".indexOf(c) >= 0 ? 0.7f : 1; }

    /** کلمه‌هایی که شاید به‌جای این یکی منظور بوده، با توجه به دو کلمه‌ی قبل و کلمه‌ی بعد. */
    synchronized List<String> alike(String word, int[] context, String after, int want) {
        List<String> l = new ArrayList<>();
        String p = plain(word);
        if (p.isEmpty() || p.length() > 30) return l;
        prepare(context[0], context[1]);
        int n = p.length(), next = after.isEmpty() ? UNKNOWN : id(bare(after));
        float limit = n <= 3 ? 1.1f : n <= 5 ? 1.7f : 2.3f;
        float[] row = new float[64], score = new float[want];
        int[] best = new int[want];
        Arrays.fill(best, -1);
        Arrays.fill(score, -FAR);
        for (int i = 1; i < count; i++) {
            String q = plain[i];
            if (Math.abs(q.length() - n) > 2 || q.length() > 60 || now[i] + 4 <= score[want - 1]) continue;
            if (text[i].equals(word) || text[i].equalsIgnoreCase(word)) continue;
            float far = apart(p, q, limit, row);
            if (far > limit) continue;
            float s = now[i] - 5f * far;
            if (next > 0) s += Math.max(0, pair(i, next) - weight[next]) * 0.7f;
            if (s <= score[want - 1]) continue;
            int at = want - 1;
            while (at > 0 && score[at - 1] < s) { score[at] = score[at - 1]; best[at] = best[at - 1]; at--; }
            score[at] = s;
            best[at] = i;
        }
        for (int i : best) if (i >= 0) l.add(text[i]);
        return l;
    }

    /** لگاریتم احتمالِ آمدنِ b بعد از a، یا خیلی کم. */
    private float pair(int a, int b) {
        if (a >= rows.length - 1) return -FAR;
        int lo = rows[a], hi = rows[a + 1];
        while (lo < hi) { int m = (lo + hi) >>> 1; if (pairNext[m] < b) lo = m + 1; else hi = m; }
        return lo < rows[a + 1] && pairNext[lo] == b ? -(pairP[lo] & 255) / 16f : -FAR;
    }

    /** بهای غلطی که p را از q ساخته: کلید کناری طبیعی‌تر از کلید دور است. */
    private float slip(String p, String q) {
        if (p.equals(q)) return 0;
        // «یخچالش» غلطِ «یخچال» نیست
        if (p.length() == q.length() + 1 && p.startsWith(q) && "شمتهوینs".indexOf(p.charAt(q.length())) >= 0) return 9f;
        if (p.length() != q.length()) return p.charAt(0) == q.charAt(0) ? 4.5f : 6.5f;
        int i = 0;
        while (p.charAt(i) == q.charAt(i)) i++;
        if (i + 1 < p.length() && p.charAt(i + 1) != q.charAt(i + 1)) return 4f; // جابه‌جا
        int a = letters.indexOf(p.charAt(i)), b = letters.indexOf(q.charAt(i));
        if (a < 0 || b < 0) return 7.5f;
        // غلط املایی: «حظور» به‌جای «حضور»، definately به‌جای definitely
        float sound = letters == ENGLISH ? ("aeiou".indexOf(p.charAt(i)) >= 0 && "aeiou".indexOf(q.charAt(i)) >= 0 ? vowel : 7.5f) : swap(p.charAt(i), q.charAt(i)) < 0.5f ? alike : 7.5f;
        return Math.min(far(keyX[a] - keyX[b], keyY[a] - keyY[b]) < 2.3f ? 3.5f : 7.5f, sound) + (i == 0 && sound > 7 ? 1.5f : 0);
    }

    /** a و m حرفِ اول b با یک حرفِ عوضی، جاافتاده، اضافه یا جابه‌جا یکی می‌شوند. */
    static boolean near(String a, String b, int m) {
        int n = a.length(), i = 0, j = 0;
        while (i < n && i < m && a.charAt(i) == b.charAt(i)) i++;
        while (j < n - i && j < m - i && a.charAt(n - 1 - j) == b.charAt(m - 1 - j)) j++;
        int x = n - i - j, y = m - i - j;
        return x <= 1 && y <= 1 || x == 2 && y == 2 && a.charAt(i) == b.charAt(i + 1) && a.charAt(i + 1) == b.charAt(i);
    }
}
