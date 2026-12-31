package ir.moalla.voicetype;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** واژه‌نامه: شکلِ کشیده‌شده روی کلیدها را به کلمه تبدیل می‌کند و موقع تایپ کلمه پیشنهاد می‌دهد. به اندروید وابسته نیست. */
final class Words {
    static final String PERSIAN = "ضصثقفغعهخحجشسیبلاتنمکگظطژزرذدپوچ", ENGLISH = "qwertyuiopasdfghjklzxcvbnm";
    /** وزن‌ها با ده‌ها هزار سوایپِ ساختگی تنظیم شده‌اند (test/SwipeTest.java). */
    static float pathCost = 30f, letterCost = 2f, endCost = 2.9f, common = 0.76f;

    private static final int N = 40, BAND = 5;
    private static final float FAR = 1e9f;
    private final String letters;
    private final String[] text, plain;
    private final float[] weight;
    /** شماره‌ی کلیدهای هر کلمه، بی تکرارِ پشت سر هم. */
    private final byte[][] keys;
    /** کلمه‌ها بر اساس کلید اول و آخر. */
    private final int[][] ends;

    Words(InputStream in, boolean persian, String own) throws IOException {
        letters = persian ? PERSIAN : ENGLISH;
        List<String> t = new ArrayList<>(62000);
        List<Float> f = new ArrayList<>(62000);
        for (String s : own.split("\n")) for (String w : s.trim().split("\\s+")) if (!w.isEmpty() && code(w) != null) { t.add(w); f.add(8f); }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"), 1 << 16)) {
            for (String l; (l = r.readLine()) != null; ) {
                int tab = l.indexOf('\t');
                t.add(l.substring(0, tab));
                f.add(Integer.parseInt(l.substring(tab + 1)) / 100f);
            }
        }
        int n = t.size(), k = letters.length();
        text = t.toArray(new String[0]);
        plain = new String[n];
        weight = new float[n];
        keys = new byte[n][];
        int[] size = new int[k * k];
        for (int i = 0; i < n; i++) {
            weight[i] = f.get(i);
            plain[i] = plain(text[i]);
            keys[i] = code(text[i]);
            if (keys[i] != null && keys[i].length > 1) size[bucket(keys[i])]++;
        }
        ends = new int[k * k][];
        for (int i = 0; i < size.length; i++) ends[i] = new int[size[i]];
        Arrays.fill(size, 0);
        for (int i = 0; i < n; i++) if (keys[i] != null && keys[i].length > 1) { int b = bucket(keys[i]); ends[b][size[b]++] = i; }
    }

    int size() { return text.length; }
    String word(int i) { return text[i]; }
    float weight(int i) { return weight[i]; }
    byte[] keys(int i) { return keys[i]; }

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

    private byte[] code(String w) {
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
     * @return بهترین کلمه‌ها، بهترین اول
     */
    List<String> swipe(float[] x, float[] y, int n, float[] kx, float[] ky, float w, float h, int want) {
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
                for (int i : ends[a * k + b]) {
                    byte[] c = keys[i];
                    if (c.length > wx.length) continue;
                    float long2 = 0;
                    for (int j = 0; j < c.length; j++) {
                        wx[j] = cx[c[j]];
                        wy[j] = cy[c[j]];
                        if (j > 0) long2 += (float) Math.sqrt(far(wx[j] - wx[j - 1], wy[j] - wy[j - 1]));
                    }
                    if (Math.abs(long2 - long1) > 1.4f + 0.3f * long2) continue;
                    float s = endCost * (da + db) - common * weight[i];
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

    /** کلمه‌هایی که با این حرف‌ها شروع می‌شوند یا یک حرفشان جابه‌جا خورده است. */
    List<String> suggest(String typed, int want) {
        String p = plain(typed);
        int n = p.length();
        int[] best = new int[want];
        float[] score = new float[want];
        Arrays.fill(best, -1);
        Arrays.fill(score, -FAR);
        for (int i = 0; i < text.length; i++) {
            String q = plain[i];
            int more = q.length() - n;
            float s = weight[i];
            if (s + 4 <= score[want - 1]) continue;
            if (more >= 0 && q.startsWith(p)) s += more == 0 ? 4 : -0.45f * more;
            else if (n >= 3 && more >= -1 && more <= 1 && near(p, q)) s -= 5.5f;
            else continue;
            if (s <= score[want - 1]) continue;
            boolean same = false;
            for (int j : best) if (j >= 0 && text[j].equals(text[i])) same = true;
            if (same) continue;
            int at = want - 1;
            while (at > 0 && score[at - 1] < s) { score[at] = score[at - 1]; best[at] = best[at - 1]; at--; }
            score[at] = s;
            best[at] = i;
        }
        List<String> l = new ArrayList<>();
        for (int i : best) if (i >= 0) l.add(text[i]);
        return l;
    }

    /** با یک حرفِ عوضی، جاافتاده، اضافه یا جابه‌جا یکی می‌شوند. */
    static boolean near(String a, String b) {
        int n = a.length(), m = b.length(), i = 0, j = 0;
        while (i < n && i < m && a.charAt(i) == b.charAt(i)) i++;
        while (j < n - i && j < m - i && a.charAt(n - 1 - j) == b.charAt(m - 1 - j)) j++;
        int x = n - i - j, y = m - i - j;
        return x <= 1 && y <= 1 || x == 2 && y == 2 && a.charAt(i) == b.charAt(i + 1) && a.charAt(i + 1) == b.charAt(i);
    }
}
