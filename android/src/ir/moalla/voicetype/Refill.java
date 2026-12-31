package ir.moalla.voicetype;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;

/**
 * مدل گاهی وسط حرفِ پیوسته چند ثانیه را رد می‌کند. زمان هر کلمه معلوم است، پس جای خالی پیدا می‌شود:
 * اگر بین دو کلمه فاصله افتاده و در آن فاصله واقعاً صدای حرف هست، همان تکه دوباره به مدل داده می‌شود.
 * همان روش و همان عددهای نسخه‌ی ویندوز (src/Refill.cs)؛ هر تغییر باید روی حرفِ بلندِ بدون تکرار دوباره اندازه‌گیری شود.
 */
final class Refill {
    private static final int RATE = 16000, FRAME = 320, DEEPEST = 3;
    private final long model;
    private final byte[] lang, hints;
    private final double minGap, minVoice;
    private float[] pcm = new float[RATE * 40];
    private int count;
    private long first;     // شماره‌ی اولین نمونه‌ای که نگه داشته‌ایم
    private double end;     // تا این ثانیه تکلیف متن روشن است
    private double loud;    // بلندی معمول صدای گوینده
    private double asked = -1;

    /** نتیجه‌ی lonely: شروع و پایان کلمه‌ی تنها. */
    double wordFrom, wordTo;

    /**
     * @param gap   فاصله‌ی کوتاه‌تر از این، مکث معمولی حساب می‌شود (ثانیه)
     * @param voice دست‌کم این‌قدر صدای بلند باید در فاصله باشد (ثانیه)
     */
    Refill(long model, byte[] lang, String hints, double gap, double voice) {
        this.model = model;
        this.lang = lang;
        this.hints = hints == null || hints.trim().isEmpty() ? null : hints.getBytes(StandardCharsets.UTF_8);
        minGap = gap;
        minVoice = voice;
    }

    double heard() { return (first + count) / (double) RATE; }

    void hear(float[] x) {
        if (count + x.length > pcm.length) pcm = Arrays.copyOf(pcm, Math.max(pcm.length * 3 / 2, count + x.length));
        System.arraycopy(x, 0, pcm, count, x.length);
        count += x.length;
    }

    /** کلمه‌های تازه‌ی مدل را می‌گیرد و جاهای خالی‌اش را پر می‌کند. upTo: تا کجای صدا بعد از آخرین کلمه هم بررسی شود. */
    List<Word> fix(List<Word> words, double upTo) throws JSONException {
        List<Word> o = new ArrayList<>();
        learn(words);
        for (Word w : words) {
            if (w.start - end >= minGap) insert(o, again(end, w.start, 0), w);
            o.add(w);
            end = Math.max(end, w.end);
        }
        if (upTo > end) {
            if (upTo - end >= minGap) insert(o, again(end, upTo, 0), null);
            end = upTo;
        }
        forget();
        return o;
    }

    /** کلمه‌ای که درست لبِ مرز است ممکن است دو بار شنیده شده باشد؛ فقط یکی می‌ماند. */
    private static void insert(List<Word> o, List<Word> found, Word next) {
        if (!found.isEmpty() && !o.isEmpty() && twice(o.get(o.size() - 1), found.get(0))) found.remove(0);
        if (!found.isEmpty() && next != null && twice(found.get(found.size() - 1), next)) found.remove(found.size() - 1);
        o.addAll(found);
    }

    private static boolean twice(Word a, Word b) {
        return b.start - a.end < 0.3 && TextFix.plain(a.text).equals(TextFix.plain(b.text));
    }

    private List<Word> again(double a, double b, int depth) throws JSONException {
        List<Word> o = new ArrayList<>();
        if (b - a < minGap || voice(a, b) < minVoice) return o;
        List<Word> got = listen(a, b, hints);
        if (got.isEmpty()) {
            // تکه‌ی بلند را از ساکت‌ترین جای وسطش نصف کن
            if (depth >= DEEPEST || b - a < 4) return o;
            double mid = calm(a + (b - a) * 0.3, a + (b - a) * 0.7);
            o.addAll(again(a, mid, depth + 1));
            o.addAll(again(mid, b, depth + 1));
            return o;
        }
        double at = a;
        for (Word w : got) {
            if (depth < DEEPEST && w.start - at >= minGap) o.addAll(again(at, w.start, depth + 1));
            o.add(w);
            at = Math.max(at, w.end);
        }
        if (depth < DEEPEST && b - at >= minGap) o.addAll(again(at, b, depth + 1));
        return o;
    }

    /** آخرین چیزی که گفته شد یک کلمه‌ی کوتاهِ تنها بود (قبلش مکث، بعدش سکوت)؟ هر کلمه فقط یک بار. */
    boolean lonely() {
        final double look = 3, after = 0.9, before = 0.25, hole = 0.16, shortest = 0.16, longest = 0.95, step = FRAME / (double) RATE;
        double now = heard(), from = Math.max(first / (double) RATE, now - look);
        double[] l = levels(from, now);
        if (l.length * step < after + shortest) return false;
        double[] s = l.clone();
        Arrays.sort(s);
        double limit = Math.max(0.003, Math.max(s[s.length / 10] * 3, s[s.length * 98 / 100] * 0.12));
        int last = l.length - 1;
        while (last >= 0 && l[last] <= limit) last--;
        if (last < 0 || (l.length - 1 - last) * step < after) return false;
        int start = last, quiet = 0, i = last;
        for (; i >= 0 && quiet * step < before; i--)
            if (l[i] > limit) { start = i; quiet = 0; } else quiet++;
        // مکث‌های کوتاهِ داخل خود کلمه مهم نیست؛ ولی اگر پیش از آن حرفِ پیوسته بود، کلمه تنها نیست
        if (quiet * step < before && from + (i + 1) * step > 0.05) return false;
        wordFrom = from + start * step;
        wordTo = from + (last + 1) * step;
        if (wordTo - asked < hole) return false;
        asked = wordTo;
        return wordTo - wordFrom >= shortest && wordTo - wordFrom <= longest;
    }

    /** همین تکه‌ی صدا را بدون واژه‌های کمکی دوباره می‌شنود. */
    String hearAgain(double a, double b) throws JSONException { return Word.join(listen(a, b, null)); }

    private List<Word> listen(double a, double b, byte[] hints) throws JSONException {
        List<Word> o = new ArrayList<>();
        int from = index(a - 0.15), to = index(b + 0.15);
        float[] x = new float[to - from + RATE / 2];
        System.arraycopy(pcm, from, x, 0, to - from);
        double zero = (first + from) / (double) RATE;
        // پهنای ۱ در اندازه‌گیری کمتر از بقیه حرف جا انداخت و تندتر هم هست
        long f = Native.fileNew(model, lang, 1);
        if (f == 0) return o;
        try {
            if (hints != null) Native.fileContext(f, hints);
            Native.filePush(f, x);
            Native.fileFinish(f);
            byte[] json;
            while ((json = Native.fileNext(f)) != null)
                for (Word w : Word.list(new JSONArray(new String(json, StandardCharsets.UTF_8)))) {
                    w.start += zero;
                    w.end += zero;
                    double middle = (w.start + w.end) / 2;
                    if (middle < a - 0.05 || middle > b + 0.05) continue; // کلمه‌ی همسایه که از قبل داریم
                    if (w.text.endsWith("...")) w.text = w.text.substring(0, w.text.length() - 3);
                    if (w.text.isEmpty()) continue;
                    if (o.isEmpty()) w.glued = false;
                    o.add(w);
                }
        } finally {
            Native.fileFree(f);
        }
        return o;
    }

    // ---------- بلندی صدا ----------

    private int index(double t) { return (int) Math.max(0, Math.min(count, (long) (t * RATE) - first)); }

    private double[] levels(double a, double b) {
        int from = index(a), n = Math.max(0, (index(b) - from) / FRAME);
        double[] l = new double[n];
        for (int k = 0; k < n; k++) {
            double s = 0;
            for (int i = from + k * FRAME, to = i + FRAME; i < to; i++) s += pcm[i] * pcm[i];
            l[k] = Math.sqrt(s / FRAME);
        }
        return l;
    }

    private void learn(List<Word> words) {
        double[] all = new double[0];
        for (Word w : words) {
            double[] l = levels(w.start, w.end);
            int n = all.length;
            all = Arrays.copyOf(all, n + l.length);
            System.arraycopy(l, 0, all, n, l.length);
        }
        if (all.length < 10) return;
        Arrays.sort(all);
        double m = all[all.length / 2];
        loud = loud == 0 ? m : loud * 0.7 + m * 0.3;
    }

    /** در این فاصله چند ثانیه صدایی به بلندی حرف زدن هست. */
    private double voice(double a, double b) {
        double[] l = levels(a + 0.1, b - 0.1);
        double limit = loud * 0.25;
        if (loud == 0) {
            double[] s = l.clone();
            Arrays.sort(s);
            limit = s.length == 0 ? 1 : Math.max(0.004, s[s.length * 8 / 10] * 0.4);
        }
        int n = 0;
        for (double x : l) if (x > limit) n++;
        return n * FRAME / (double) RATE;
    }

    private double calm(double a, double b) {
        final int wide = 8;
        double[] l = levels(a, b);
        double best = Double.MAX_VALUE, at = (a + b) / 2;
        for (int i = 0; i + wide <= l.length; i++) {
            double s = 0;
            for (int k = 0; k < wide; k++) s += l[i + k];
            if (s < best) { best = s; at = a + (i + wide / 2) * FRAME / (double) RATE; }
        }
        return at;
    }

    private void forget() {
        int drop = index(end - 1);
        if (drop < RATE * 5) return;
        count -= drop;
        System.arraycopy(pcm, drop, pcm, 0, count);
        first += drop;
    }
}
