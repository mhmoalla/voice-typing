package ir.moalla.voicetype;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * سوایپِ دستِ آدم را شبیه‌سازی می‌کند (لرزش، بریدن گوشه‌ها، خطای جای شروع و پایان) و می‌شمارد چند بار کلمه درست درمی‌آید.
 * اگر جمله‌هایی که مدل در یادگیری ندیده (fa.test) باشند، کلمه‌ها از همان‌ها و با کلمه‌های قبلشان گرفته می‌شوند.
 * سوایپِ فارسی ساختگی است؛ عدد واقعی را فقط آزمایش با دست معلوم می‌کند.
 * test/real.bin هزار سوایپِ واقعیِ انگلیسی با جمله‌شان است (swipe.futo.org، مجوز MIT) که مدل در یادگیری ندیده.
 */
public final class SwipeTest {
    private static Swipe net;
    private static final int[] NONE = { Words.UNKNOWN, Words.UNKNOWN };
    /** یک کلمه با متن پیش از آن. */
    private static final class Case { String before, word; Case(String b, String w) { before = b; word = w; } }

    public static void main(String[] a) throws Exception {
        boolean good = true;
        try (InputStream s = new FileInputStream(a[0] + "/swipe.net")) { net = new Swipe(s); }
        for (String lang : a.length > 1 && !a[1].equals("tune") ? new String[] { a[1] } : new String[] { "fa", "en" }) {
            boolean fa = lang.equals("fa"), tune = a[a.length - 1].equals("tune");
            long t = System.nanoTime();
            Words w;
            try (InputStream l = new FileInputStream(a[0] + "/" + lang + ".txt"); InputStream m = new FileInputStream(a[0] + "/" + lang + ".lm")) { w = new Words(l, m, fa, fa ? "آکادمی معلی" : ""); }
            System.out.printf("%s: %d words, loaded in %d ms%n", lang, w.size(), (System.nanoTime() - t) / 1000000);
            float[][] k = board(fa);
            File f = new File(a[0] + "/" + lang + ".test");
            List<String> lines = f.exists() ? Files.readAllLines(f.toPath(), StandardCharsets.UTF_8) : null;
            if (!fa) good &= real(w, k, a[0] + "/../test/real.bin", tune);
            else if (tune) tune(w, k, lines);
            for (float hand : new float[] { 0.5f, 1f, 1.5f }) {
                float[] r = run(w, k, hand, 1000, 7, lines, true);
                System.out.printf("%s hand %.1f: first %.1f%%  in three %.1f%%  %.2f ms each%n", lang, hand, r[0], r[1], r[2]);
                if (lines != null) { float[] q = run(w, k, hand, 1000, 7, lines, false); System.out.printf("   without the sentence: first %.1f%%  in three %.1f%%%n", q[0], q[1]); }
                // بدون جمله، کلمه‌های کمیاب هم به همان اندازه پرسیده می‌شوند و کار سخت‌تر است
                if (hand == 1f && (r[0] < (lines == null ? 72 : 84) || r[1] < (lines == null ? 88 : 93))) good = false;
            }
            if (lines != null) sentences(w, fa, lines);
            String[] say = fa ? new String[] { "سلام ", "خیلی ", "من می‌خوام ", "حالت ", "دستت درد ", "صبح ", "ان شاء " } : new String[] { "how are ", "thank ", "I don't " };
            for (String s : say) { int[] c = w.context(s); System.out.println("[" + show(s) + "] next " + show(String.valueOf(w.next(c[0], c[1], 5)))); }
            for (String s : fa ? new String[] { "سلا", "میخوا", "کتابه", "خدافظ", "مدسه", "ممنن" } : new String[] { "hel", "teh", "becuse" }) System.out.println(s + " -> " + show(w.suggest(s, NONE, 3) + "  fix: " + w.fix(s, NONE)));
            learning(w, fa);
        }
        if (!good) { System.out.println("SWIPE NOT GOOD ENOUGH"); System.exit(1); }
        System.out.println("swipe ok");
    }

    private static String show(String s) { return s.replace('\u200c', '~'); }

    /** کلمه‌ای که کاربر دو بار نوشته باید شناخته شود و بعد از کلمه‌ی قبلی‌اش پیشنهاد شود. */
    private static void learning(Words w, boolean fa) {
        String x = fa ? "قلمچکان" : "zorblax", b = fa ? "سلام " : "hello ";
        if (w.knows(x)) throw new AssertionError(x);
        for (int i = 0; i < 3; i++) w.learn(b, x, false);
        int[] c = w.context(b);
        if (!w.knows(x) || !w.next(c[0], c[1], 3).contains(x) || w.fix(x, c) != null) throw new AssertionError("not learned: " + w.next(c[0], c[1], 3));
        String s = w.save();
        if (s == null || w.save() != null || !s.contains(b.trim() + " " + x + "\t2\n")) throw new AssertionError(s);
        // پیامِ صوتیِ فرستاده‌شده: کلمه‌ی اصلاح‌نشده با همان یک بار یاد گرفته می‌شود و بعد از بسته شدن هم می‌ماند؛ کلمه‌ی عوض‌شده نه
        String kept = fa ? "نردبانچه" : "quixlet", changed = fa ? "گلپرک" : "vromble";
        w.learnSent(fa ? "سلام، " + kept + " را بیاور." : "Hello, " + kept + " is here.", new java.util.HashSet<>(java.util.Arrays.asList(kept, changed)));
        if (!w.knows(kept) || w.knows(changed)) throw new AssertionError("sent message: " + w.knows(kept) + " " + w.knows(changed));
        s = w.save();
        if (!s.contains(kept + "\t2\n")) throw new AssertionError(s);
        System.out.println("learning ok");
    }

    /** حدس کلمه‌ی بعد، صرفه‌جویی در تایپ و اصلاح غلط، روی جمله‌های ندیده. */
    private static void sentences(Words w, boolean fa, List<String> lines) {
        Random z = new Random(5);
        String all = fa ? Words.PERSIAN : Words.ENGLISH;
        float[][] k = board(fa);
        int n = 0, next = 0, two = 0, right = 0, other = 0, typos = 0, known = 0, spoiled = 0, strange = 0, changed = 0;
        StringBuilder bad = new StringBuilder();
        long time = 0;
        for (Case c : cases(lines, 3000, z, true)) {
            boolean odd = c.word.startsWith("~");
            String x = odd ? c.word.substring(1) : c.word;
            int[] at = w.context(c.before);
            if (odd) { // کلمه‌ای که برنامه نمی‌شناسد: نباید عوض شود
                if (x.length() < 3) continue;
                strange++;
                String q = w.fix(x, at);
                if (q != null) { changed++; if (bad.length() < 400) bad.append(x).append('>').append(q).append(' '); }
                continue;
            }
            n++;
            if (w.next(at[0], at[1], 3).contains(x)) next++;
            String p = Words.plain(x);
            if (p.length() > 3 && w.suggest(p.substring(0, 2), at, 3).contains(x)) two++;
            if (p.length() > 2) { known++; String q = w.fix(x, at); if (q != null) { spoiled++; if (bad.length() < 700) bad.append(x).append(">>").append(q).append(" "); } }
            if (p.length() > 3) {
                int i = 1 + z.nextInt(p.length() - 1), key = all.indexOf(p.charAt(i));
                String typo;
                switch (z.nextInt(5)) {
                    case 0: typo = p.substring(0, i) + p.substring(i + 1); break;
                    case 1: typo = p.substring(0, i) + p.charAt(i) + p.substring(i); break;
                    default: // کلید کناری
                        List<Character> by = new ArrayList<>();
                        for (int q = 0; q < all.length() && key >= 0; q++) if (q != key && Math.hypot((k[0][q] - k[0][key]) / k[2][0], (k[1][q] - k[1][key]) / k[2][1]) < 1.2) by.add(all.charAt(q));
                        if (by.isEmpty()) continue;
                        typo = p.substring(0, i) + by.get(z.nextInt(by.size())) + p.substring(i + 1);
                }
                typos++;
                long t = System.nanoTime();
                String q = w.fix(typo, at);
                time += System.nanoTime() - t;
                if (q != null) { if (q.equals(x)) right++; else other++; }
            }
        }
        System.out.printf("next word in three: %.1f%%   after two letters: %.1f%%%n", 100.0 * next / n, 100.0 * two / n);
        System.out.printf("typos fixed right %.1f%%, wrongly %.1f%% (of %d, %.2f ms)   good words spoiled %.2f%%   unknown words changed %.1f%% of %d: %s%n",
            100.0 * right / typos, 100.0 * other / typos, typos, time / 1e6 / typos, 100.0 * spoiled / known, 100.0 * changed / Math.max(1, strange), strange, show(bad.toString()));
    }

    private static List<Case> cases(List<String> lines, int count, Random z, boolean odd) {
        List<Case> l = new ArrayList<>();
        while (l.size() < count) {
            String[] p = lines.get(z.nextInt(lines.size())).split(" ");
            int i = z.nextInt(p.length);
            if (p[i].equals(".") || p[i].equals("?") || !odd && p[i].startsWith("~")) continue;
            StringBuilder b = new StringBuilder();
            for (int q = Math.max(0, i - 4); q < i; q++) b.append(p[q].equals("?") ? "7" : p[q].startsWith("~") ? p[q].substring(1) : p[q]).append(' ');
            l.add(new Case(b.toString(), p[i]));
        }
        return l;
    }

    private static void tune(Words w, float[][] k, List<String> lines) {
        for (float a : new float[] { 0.3f, 0.5f, 0.7f, 0.9f }) for (float b : new float[] { 0, 0.5f, 1, 1.5f }) {
            Words.sentence = a;
            Words.longer = b;
            float[] r = run(w, k, 1f, 400, 3, lines, true);
            System.out.printf("sentence %.1f longer %.1f: %.1f%% %.1f%%%n", a, b, r[0], r[1]);
        }
    }

    private static final class Real { String before, word; float[] x, y, t; }

    /** سوایپ‌های واقعیِ آدم‌ها روی کیبورد انگلیسی. */
    private static boolean real(Words w, float[][] k, String file, boolean tune) throws Exception {
        List<Real> all = new ArrayList<>();
        try (DataInputStream d = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            while (true) {
                int a;
                try { a = d.readUnsignedShort(); } catch (EOFException e) { break; }
                byte[] b = new byte[a], c = new byte[d.readUnsignedShort()];
                int n = d.readUnsignedShort();
                d.readFully(b);
                d.readFully(c);
                Real r = new Real();
                r.before = new String(b, StandardCharsets.UTF_8) + (a == 0 ? "" : " ");
                r.word = new String(c, StandardCharsets.UTF_8);
                r.x = new float[n]; r.y = new float[n]; r.t = new float[n];
                for (int i = 0; i < n; i++) { r.x[i] = d.readFloat() * 1080; r.y[i] = d.readFloat() * 450; r.t[i] = d.readFloat(); }
                all.add(r);
            }
        }
        if (tune) for (float a : new float[] { 0.3f, 0.5f, 0.7f, 0.9f }) for (float b : new float[] { 0, 0.5f, 1, 1.5f }) {
            Words.sentence = a;
            Words.longer = b;
            float[] r = real(w, k, all.subList(0, 400), true);
            System.out.printf("real: sentence %.1f longer %.1f: %.1f%% %.1f%%%n", a, b, r[0], r[1]);
        }
        float[] r = real(w, k, all, true), q = real(w, k, all, false);
        System.out.printf("REAL en swipes (%d): first %.1f%%  in three %.1f%%  %.2f ms each, %.1f%% not in the word list; without the sentence: %.1f%% %.1f%%%n", all.size(), r[0], r[1], r[2], r[3], q[0], q[1]);
        return r[0] >= REAL;
    }
    private static final float REAL = 58;

    private static float[] real(Words w, float[][] k, List<Real> all, boolean sentence) {
        int first = 0, three = 0, no = 0;
        long time = 0;
        for (Real r : all) {
            String want = Words.plain(r.word);
            if (w.code(r.word) == null) no++;
            long t = System.nanoTime();
            List<String> l = swipe(w, r.x, r.y, r.t, k, sentence ? w.context(r.before) : NONE);
            time += System.nanoTime() - t;
            for (int i = 0; i < l.size(); i++) if (Words.plain(l.get(i)).equals(want)) { three++; if (i == 0) first++; break; }
        }
        float n = all.size();
        return new float[] { 100 * first / n, 100 * three / n, time / 1e6f / n, 100 * no / n };
    }

    private static List<String> swipe(Words w, float[] x, float[] y, float[] t, float[][] k, int[] at) { return w.swipe(net, x, y, t, x.length, k[0], k[1], k[2][0], k[2][1], at, 3); }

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

    private static float[] run(Words w, float[][] k, float hand, int count, int seed, List<String> lines, boolean sentence) {
        Random z = new Random(seed);
        List<Case> cases = lines == null ? null : cases(lines, count * 2, z, false);
        double all = 0;
        double[] sum = new double[w.size() + 1];
        if (cases == null) for (int i = 1; i < sum.length; i++) { byte[] c = w.keys(i); if (c != null && c.length > 1) all += Math.exp(w.weight(i) * 0.8); sum[i] = all; } // ۰٫۸: کلمه‌های کمیاب هم سهم داشته باشند
        int first = 0, three = 0, n = 0;
        long time = 0;
        for (int step = 0; n < count && step < count * 2; step++) {
            byte[] c;
            String want;
            int[] at = NONE;
            if (cases != null) {
                Case e = cases.get(step);
                want = Words.plain(e.word);
                c = w.code(e.word);
                if (c == null || c.length < 2) continue;
                if (sentence) at = w.context(e.before);
            } else {
                double p = z.nextDouble() * all;
                int lo = 1, hi = sum.length - 1;
                while (lo < hi) { int m = (lo + hi) / 2; if (sum[m] < p) lo = m + 1; else hi = m; }
                c = w.keys(lo);
                want = Words.plain(w.word(lo));
            }
            n++;
            List<float[]> g = draw(c, k, hand, new Random(seed * 100003L + step));
            float[] x = new float[g.size()], y = new float[g.size()], at2 = new float[g.size()];
            for (int i = 0; i < x.length; i++) { x[i] = g.get(i)[0]; y[i] = g.get(i)[1]; at2[i] = i * 11; }
            long t = System.nanoTime();
            List<String> l = swipe(w, x, y, at2, k, at);
            time += System.nanoTime() - t;
            for (int i = 0; i < l.size(); i++) if (Words.plain(l.get(i)).equals(want)) { three++; if (i == 0) first++; break; }
        }
        return new float[] { 100f * first / n, 100f * three / n, time / 1e6f / n };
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
            float d = (float) Math.hypot((px[i + 1] - px[i]) / w, (py[i + 1] - py[i]) / h);
            // هر ۱۱ هزارم ثانیه یک نقطه؛ انگشت نزدیک حرف‌ها کند می‌شود
            int s = Math.max(3, (int) ((70 + 75 * Math.sqrt(d)) * (0.8 + 0.4 * z.nextDouble()) / 11));
            for (int j = 0; j < s; j++) {
                float u = (float) j / s, q = 0.45f * u + 0.55f * u * u * (3 - 2 * u);
                g.add(new float[] { px[i] + (px[i + 1] - px[i]) * q, py[i] + (py[i + 1] - py[i]) * q });
            }
        }
        g.add(new float[] { px[n - 1], py[n - 1] });
        for (int pass = 0; pass < Math.round(3 * hand); pass++) // گوشه‌ها گرد می‌شوند
            for (int i = 1; i + 1 < g.size(); i++) for (int c = 0; c < 2; c++) g.get(i)[c] = (g.get(i - 1)[c] + 2 * g.get(i)[c] + g.get(i + 1)[c]) / 4;
        for (float[] q : g) { q[0] += z.nextGaussian() * 0.02 * hand * w; q[1] += z.nextGaussian() * 0.02 * hand * h; }
        return g;
    }
}
