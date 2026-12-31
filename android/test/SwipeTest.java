package ir.moalla.voicetype;

import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * سوایپِ دستِ آدم را شبیه‌سازی می‌کند (لرزش، بریدن گوشه‌ها، خطای جای شروع و پایان) و می‌شمارد چند بار کلمه درست درمی‌آید.
 * کلمه‌ها به نسبتِ کاربردشان انتخاب می‌شوند. سوایپِ ساختگی است؛ عدد واقعی را فقط آزمایش با دست معلوم می‌کند.
 */
public final class SwipeTest {
    public static void main(String[] a) throws Exception {
        boolean good = true;
        for (String lang : new String[] { "fa", "en" }) {
            boolean fa = lang.equals("fa");
            long t = System.nanoTime();
            Words w = new Words(new FileInputStream(a[0] + "/" + lang + ".txt"), fa, fa ? "آکادمی معلی" : "");
            System.out.printf("%s: %d words, loaded in %d ms%n", lang, w.size(), (System.nanoTime() - t) / 1000000);
            float[][] k = board(fa);
            if (a.length > 1) { float[] q = run(w, k, 1f, 1000, 7); System.out.printf("before tuning: %.1f %.1f %.2f ms%n", q[0], q[1], q[2]); System.out.flush(); tune(w, k); }
            for (float hand : new float[] { 0.5f, 1f, 1.5f }) {
                float[] r = run(w, k, hand, 4000, 7);
                System.out.printf("%s hand %.1f: first %.1f%%  in three %.1f%%  %.2f ms each%n", lang, hand, r[0], r[1], r[2]);
                if (hand == 1f && (r[0] < 75 || r[1] < 90)) good = false;
            }
            if (fa) for (String s : new String[] { "سلا", "میخوا", "کتابه", "خدافظ", "مدسه", "ممنن" }) System.out.println(s + " -> " + String.valueOf(w.suggest(s, 3)).replace('\u200c', '~'));
            else for (String s : new String[] { "hel", "teh", "becuse" }) System.out.println(s + " -> " + w.suggest(s, 3));
        }
        if (!good) { System.out.println("SWIPE NOT GOOD ENOUGH"); System.exit(1); }
        System.out.println("swipe ok");
    }

    private static void tune(Words w, float[][] k) {
        float[] now = { Words.pathCost, Words.letterCost, Words.endCost, Words.common };
        double top = -1;
        for (int round = 0; round < 2; round++) for (int i = 0; i < 4; i++) {
            float base = now[i], pick = base;
            for (float m : new float[] { 0.55f, 1f, 1.8f }) {
                now[i] = base * m;
                set(now);
                float[] r = run(w, k, 1f, 700, 3), q = run(w, k, 1.5f, 700, 3);
                double s = r[0] + 0.5 * r[1] + 0.5 * q[0] + 0.25 * q[1];
                if (s > top + 1e-6) { top = s; pick = now[i]; }
            }
            now[i] = pick;
        }
        set(now);
        System.out.printf("tuned: path %.2f letter %.2f end %.2f common %.3f%n", now[0], now[1], now[2], now[3]);
    }

    private static void set(float[] v) { Words.pathCost = v[0]; Words.letterCost = v[1]; Words.endCost = v[2]; Words.common = v[3]; }

    /** همان جای کلیدها در Board. */
    static float[][] board(boolean fa) {
        String[] rows = fa ? new String[] { "ضصثقفغعهخحج", "شسیبلاتنمکگ", "ظطژزرذدپوچ" } : new String[] { "qwertyuiop", "asdfghjkl", "zxcvbnm" };
        String all = fa ? Words.PERSIAN : Words.ENGLISH;
        float[] x = new float[all.length()], y = new float[all.length()];
        float width = fa ? 11 : 10;
        for (int r = 0; r < 3; r++) for (int i = 0; i < rows[r].length(); i++) {
            float off = fa ? 0 : r == 1 ? 0.5f : r == 2 ? 1.5f : 0;
            int at = all.indexOf(rows[r].charAt(i));
            x[at] = (off + i + 0.5f) * 1080 / width;
            y[at] = (r + 0.5f) * 150;
        }
        return new float[][] { x, y, { 1080 / width, 150 } };
    }

    private static float[] run(Words w, float[][] k, float hand, int count, int seed) {
        Random z = new Random(seed);
        double all = 0;
        double[] sum = new double[w.size()];
        for (int i = 0; i < sum.length; i++) { byte[] c = w.keys(i); if (c != null && c.length > 1) all += Math.exp(w.weight(i) * 0.8); sum[i] = all; } // ۰٫۸: کلمه‌های کمیاب هم سهم داشته باشند
        int first = 0, three = 0;
        long time = 0;
        for (int n = 0; n < count; n++) {
            double p = z.nextDouble() * all;
            int lo = 0, hi = sum.length - 1;
            while (lo < hi) { int m = (lo + hi) / 2; if (sum[m] < p) lo = m + 1; else hi = m; }
            List<float[]> g = draw(w.keys(lo), k, hand, z);
            float[] x = new float[g.size()], y = new float[g.size()];
            for (int i = 0; i < x.length; i++) { x[i] = g.get(i)[0]; y[i] = g.get(i)[1]; }
            long t = System.nanoTime();
            List<String> l = w.swipe(x, y, x.length, k[0], k[1], k[2][0], k[2][1], 4);
            time += System.nanoTime() - t;
            String want = Words.plain(w.word(lo));
            for (int i = 0; i < Math.min(3, l.size()); i++) if (Words.plain(l.get(i)).equals(want)) { three++; if (i == 0) first++; break; }
        }
        return new float[] { 100f * first / count, 100f * three / count, time / 1e6f / count };
    }

    private static List<float[]> draw(byte[] keys, float[][] k, float hand, Random z) {
        int n = keys.length;
        float w = k[2][0], h = k[2][1];
        float[] px = new float[n], py = new float[n];
        float lean = (float) z.nextGaussian() * 0.12f * hand, drop = (float) z.nextGaussian() * 0.10f * hand; // هر دست کمی به یک سمت خطا دارد
        for (int i = 0; i < n; i++) {
            px[i] = k[0][keys[i]] + ((float) z.nextGaussian() * 0.24f * hand + lean) * w;
            py[i] = k[1][keys[i]] + ((float) z.nextGaussian() * 0.17f * hand + drop) * h;
        }
        List<float[]> g = new ArrayList<>();
        for (int i = 0; i + 1 < n; i++) {
            float d = (float) Math.hypot(px[i + 1] - px[i], py[i + 1] - py[i]);
            int s = Math.max(2, (int) (d / 28));
            for (int j = 0; j < s; j++) g.add(new float[] { px[i] + (px[i + 1] - px[i]) * j / s, py[i] + (py[i + 1] - py[i]) * j / s });
        }
        g.add(new float[] { px[n - 1], py[n - 1] });
        for (int pass = 0; pass < Math.round(3 * hand); pass++) // گوشه‌ها گرد می‌شوند
            for (int i = 1; i + 1 < g.size(); i++) for (int c = 0; c < 2; c++) g.get(i)[c] = (g.get(i - 1)[c] + 2 * g.get(i)[c] + g.get(i + 1)[c]) / 4;
        for (float[] q : g) { q[0] += z.nextGaussian() * 0.02 * hand * w; q[1] += z.nextGaussian() * 0.02 * hand * h; }
        return g;
    }
}
