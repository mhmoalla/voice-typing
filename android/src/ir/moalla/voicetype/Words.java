package ir.moalla.voicetype;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * مغز کیبورد: شکلِ کشیده‌شده روی کلیدها را به کلمه تبدیل می‌کند، کلمه پیشنهاد می‌دهد و غلط تایپی را می‌فهمد.
 * دو کلمه‌ی قبل را هم در نظر می‌گیرد و از خود کاربر یاد می‌گیرد. به اندروید وابسته نیست.
 */
final class Words {
    static final String PERSIAN = "ضصثقفغعهخحجشسیبلاتنمکگظطژزرذدپوچ", ENGLISH = "qwertyuiopasdfghjklzxcvbnm";
    /** وزن‌ها با سوایپِ ساختگیِ جمله‌هایی که مدل ندیده تنظیم شده‌اند (test/SwipeTest.java). */
    static float pathCost = 26f, letterCost = 1.2f, endCost = 2.9f, common = 1.05f, trust = -15.5f, rare = -12f, sure = 2.5f;
    /** کلمه‌ی پیش از مکان‌نما: START شروع جمله است و UNKNOWN چیزی که در واژه‌نامه نیست. */
    static final int START = 0, UNKNOWN = -1;

    private static final int N = 40, BAND = 5, SPARE = 4000;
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
    /** کلمه‌ها بر اساس کلید اول و آخر. */
    private final int[][] ends;
    private final int[] endSize;
    private final HashMap<String, Integer> index = new HashMap<>(150000);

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
            text = new String[n + SPARE];
        }
        plain = new String[text.length];
        weight = new float[text.length];
        now = new float[text.length];
        keys = new byte[text.length][];
        ends = new int[k * k][];
        endSize = new int[k * k];
        text[0] = plain[0] = "";
        try (BufferedReader r = new BufferedReader(new InputStreamReader(list, "UTF-8"), 1 << 16)) {
            for (String l; (l = r.readLine()) != null; ) {
                int tab = l.indexOf('\t');
                put(l.substring(0, tab), -Integer.parseInt(l.substring(tab + 1)) / 100f);
            }
        }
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
        weight[i] = p;
        keys[i] = code(w);
        index.put(w, i);
        if (w.indexOf('\u200c') >= 0) { String s = w.replace("\u200c", ""); if (!index.containsKey(s)) index.put(s, i); }
        if (keys[i] != null && keys[i].length > 1) {
            int b = bucket(keys[i]);
            if (ends[b] == null) ends[b] = new int[16];
            else if (endSize[b] == ends[b].length) ends[b] = Arrays.copyOf(ends[b], endSize[b] * 2);
            ends[b][endSize[b]++] = i;
        }
    }

    /** کلمه‌ای که در واژه‌نامه نیست اضافه می‌شود. */
    private void add(String w, float p) { if (w.length() > 1 && count < text.length && !index.containsKey(w) && code(w) != null) put(w, p); }

    int size() { return count - 1; }
    String word(int i) { return text[i]; }
    float weight(int i) { return weight[i]; }
    byte[] keys(int i) { return keys[i]; }
    synchronized boolean knows(String w) { Integer i = index.get(w); return i != null && text[i].equals(w) || index.containsKey(w.toLowerCase(java.util.Locale.ENGLISH)); }

    // ---------- جمله ----------

    static boolean inWord(char c) { return Character.isLetter(c) || c == '\u200c' || c == '\''; }

    /** دو کلمه‌ی آخرِ این متن. متن نباید وسط یک کلمه تمام شود. */
    synchronized int[] context(CharSequence s) {
        int[] r = { START, START };
        int end = s.length();
        for (int k = 1; k >= 0; k--) {
            while (end > 0 && " \u00a0،,؛;»)\"".indexOf(s.charAt(end - 1)) >= 0) end--;
            if (end == 0 || ".!?؟…:\n«(-".indexOf(s.charAt(end - 1)) >= 0) { r[k] = START; if (k == 1) r[0] = START; break; }
            int i = end;
            while (i > 0 && inWord(s.charAt(i - 1))) i--;
            r[k] = i == end ? UNKNOWN : id(s.subSequence(i, end).toString());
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

    /** احتمال هر کلمه بعد از این دو کلمه. */
    private void prepare(int a, int b) {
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
            if (now[i] < -9 || best[want - 1] > 0 && now[i] <= now[best[want - 1]]) continue;
            int at = want - 1;
            while (at > 0 && (best[at - 1] == 0 || now[best[at - 1]] < now[i])) { best[at] = best[at - 1]; at--; }
            best[at] = i;
        }
        for (int i : best) if (i > 0) l.add(text[i]);
        return l;
    }

    // ---------- یاد گرفتن از کاربر ----------

    /** کاربر این کلمه را بعد از آن یکی نوشت. کلمه‌ی ناآشنا از بار دوم شناخته می‌شود، مگر خودش بر آن پافشاری کرده باشد. */
    synchronized void learn(String before, String w, boolean sure) {
        if (w.length() < 2 || w.length() > 24 || code(w) == null) return;
        Integer i = index.get(w);
        if (i == null) i = index.get(w.toLowerCase(java.util.Locale.ENGLISH));
        String s = i == null ? w : text[i];
        int n = plus(s);
        mineTotal++;
        if (i == null && (sure || n >= 2)) add(s, -11f);
        int b = context(before)[1];
        if (index.containsKey(s) && b >= 0) plus(text[b] + " " + s);
        changed = true;
        if (mine.size() > 6000) for (java.util.Iterator<Map.Entry<String, Integer>> it = mine.entrySet().iterator(); it.hasNext(); ) if (it.next().getValue() < 2) it.remove();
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
        for (String l : saved.split("\n")) {
            int tab = l.indexOf('\t');
            if (tab < 1) continue;
            String s = l.substring(0, tab);
            int n = Integer.parseInt(l.substring(tab + 1));
            mine.put(s, n);
            if (s.indexOf(' ') < 0) { mineTotal += n; if (n >= 2) add(s, -11f); }
        }
    }

    private int bucket(byte[] k) { return k[0] * letters.length() + k[k.length - 1]; }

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
            boolean skip = c == '\u200c' || c == '\'' || c == '’';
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
     * @param x,y   مسیر انگشت
     * @param kx,ky وسط کلیدها به ترتیبِ letters
     * @param w,h   اندازه‌ی یک کلید
     * @param context دو کلمه‌ی قبل
     * @return بهترین کلمه‌ها، بهترین اول
     */
    synchronized List<String> swipe(float[] x, float[] y, int n, float[] kx, float[] ky, float w, float h, int[] context, int want) {
        prepare(context[0], context[1]);
        int k = letters.length();
        float[] px = new float[n], py = new float[n], cx = new float[k], cy = new float[k];
        for (int i = 0; i < n; i++) { px[i] = x[i] / w; py[i] = y[i] / h; }
        for (int i = 0; i < k; i++) { cx[i] = kx[i] / w; cy[i] = ky[i] / h; }
        float[] gx = new float[N], gy = new float[N], tx = new float[N], ty = new float[N], wx = new float[40], wy = new float[40];
        float long1 = resample(px, py, n, gx, gy);
        int[] best = new int[want];
        float[] cost = new float[want];
        Arrays.fill(best, -1);
        Arrays.fill(cost, FAR);
        float[] row = new float[N + 1], old = new float[N + 1];
        for (int a = 0; a < k; a++) {
            float da = far(gx[0] - cx[a], gy[0] - cy[a]);
            if (da > 1.7f) continue;
            for (int b = 0; b < k; b++) {
                float db = far(gx[N - 1] - cx[b], gy[N - 1] - cy[b]);
                if (db > 1.7f) continue;
                int[] list = ends[a * k + b];
                for (int q = endSize[a * k + b] - 1; q >= 0; q--) {
                    int i = list[q];
                    byte[] c = keys[i];
                    if (c.length > wx.length) continue;
                    float long2 = 0;
                    for (int j = 0; j < c.length; j++) {
                        wx[j] = cx[c[j]];
                        wy[j] = cy[c[j]];
                        if (j > 0) long2 += (float) Math.sqrt(far(wx[j] - wx[j - 1], wy[j] - wy[j - 1]));
                    }
                    if (Math.abs(long2 - long1) > 1.4f + 0.3f * long2) continue;
                    float s = endCost * (da + db) - common * now[i];
                    if (s >= cost[want - 1]) continue;
                    s += letterCost * letters(wx, wy, c.length, gx, gy);
                    if (s >= cost[want - 1]) continue;
                    resample(wx, wy, c.length, tx, ty);
                    s += pathCost * path(gx, gy, tx, ty, row, old);
                    if (s >= cost[want - 1]) continue;
                    int at = want - 1;
                    while (at > 0 && cost[at - 1] > s) { cost[at] = cost[at - 1]; best[at] = best[at - 1]; at--; }
                    cost[at] = s;
                    best[at] = i;
                }
            }
        }
        List<String> l = new ArrayList<>();
        for (int i : best) if (i >= 0 && !l.contains(text[i])) l.add(text[i]);
        return l;
    }

    private static float far(float x, float y) { return x * x + y * y; }

    /** مسیر را به N نقطه‌ی هم‌فاصله تبدیل می‌کند و طولش را برمی‌گرداند. */
    private static float resample(float[] x, float[] y, int n, float[] ox, float[] oy) {
        float all = 0;
        for (int i = 1; i < n; i++) all += (float) Math.sqrt(far(x[i] - x[i - 1], y[i] - y[i - 1]));
        float step = all / (N - 1), gone = 0;
        int at = 1;
        ox[0] = x[0];
        oy[0] = y[0];
        for (int k = 1; k < N - 1; k++) {
            float want = step * k;
            while (at < n - 1) {
                float d = (float) Math.sqrt(far(x[at] - x[at - 1], y[at] - y[at - 1]));
                if (gone + d >= want) break;
                gone += d;
                at++;
            }
            float d = (float) Math.sqrt(far(x[at] - x[at - 1], y[at] - y[at - 1])), q = d == 0 ? 0 : Math.min(1, (want - gone) / d);
            ox[k] = x[at - 1] + (x[at] - x[at - 1]) * q;
            oy[k] = y[at - 1] + (y[at] - y[at - 1]) * q;
        }
        ox[N - 1] = x[n - 1];
        oy[N - 1] = y[n - 1];
        return all;
    }

    /** هر حرفِ کلمه، به ترتیب، چقدر از مسیر انگشت دور است. */
    private static float letters(float[] wx, float[] wy, int n, float[] gx, float[] gy) {
        float[] d = new float[N];
        for (int j = 0; j < n; j++) {
            float low = j == 0 ? 0 : FAR;
            for (int i = 0; i < N; i++) {
                if (j > 0 && d[i] < low) low = d[i];
                d[i] = low + far(gx[i] - wx[j], gy[i] - wy[j]);
            }
        }
        float m = FAR;
        for (int i = 0; i < N; i++) if (d[i] < m) m = d[i];
        return m / n;
    }

    /** فاصله‌ی دو مسیر؛ کمی جلو و عقب بودن بخشیده می‌شود. */
    private static float path(float[] ax, float[] ay, float[] bx, float[] by, float[] row, float[] old) {
        Arrays.fill(old, FAR);
        old[0] = 0;
        for (int i = 0; i < N; i++) {
            Arrays.fill(row, FAR);
            for (int j = Math.max(0, i - BAND); j <= Math.min(N - 1, i + BAND); j++)
                row[j + 1] = far(ax[i] - bx[j], ay[i] - by[j]) + Math.min(old[j], Math.min(old[j + 1], row[j]));
            float[] t = old;
            System.arraycopy(row, 0, t, 0, N + 1);
        }
        return old[N] / N;
    }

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
        for (int i = 1; i < count; i++) {
            String q = plain[i];
            int more = q.length() - n;
            float s = now[i];
            if (more < -1 || s + 3 <= score[want - 1]) continue;
            if (more >= 0 && q.startsWith(p)) s += more == 0 ? 3 : -0.2f * more;
            else if (n >= 3 && more <= 1 && near(p, q, q.length())) s -= slip(p, q);
            else if (n >= 4 && more > 0 && q.charAt(0) == p.charAt(0) && near(p, q, n)) s -= 7 + 0.2f * more;
            else continue;
            if (s <= score[want - 1]) continue;
            int at = want - 1;
            while (at > 0 && score[at - 1] < s) { score[at] = score[at - 1]; best[at] = best[at - 1]; at--; }
            score[at] = s;
            best[at] = i;
        }
        List<String> l = new ArrayList<>();
        for (int i : best) if (i >= 0) l.add(text[i]);
        return l;
    }

    /** اگر کلمه‌ای که تمام شده غلط تایپی به نظر برسد، درستش را می‌گوید؛ وگرنه null. */
    synchronized String fix(String typed, int[] context) {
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
        int best = -1;
        for (int i = 1; i < count; i++) {
            if (now[i] <= second || same != null && i == same || Math.abs(plain[i].length() - p.length()) > 1 || !near(p, plain[i], plain[i].length())) continue;
            float s = now[i] - slip(p, plain[i]);
            if (s > top) { second = top; top = s; best = i; } else if (s > second) second = s;
        }
        return best < 0 || top - second < 1.2f && second > trust ? null : text[best];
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
        return (far(keyX[a] - keyX[b], keyY[a] - keyY[b]) < 2.3f ? 3.5f : 7.5f) + (i == 0 ? 1.5f : 0);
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
