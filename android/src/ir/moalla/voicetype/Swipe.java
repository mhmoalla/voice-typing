package ir.moalla.voicetype;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * مدلِ فهمِ سوایپ: از مسیر انگشت می‌گوید در هر لحظه کدام کلید منظور بوده است.
 * با حدود یک میلیون سوایپِ واقعیِ آدم‌ها یاد گرفته (swipe/train.py) و جای کلیدها جدا به آن داده می‌شود، پس برای هر چیدمانی کار می‌کند.
 */
final class Swipe {
    /** تعداد نقطه‌های ورودی و لحظه‌های خروجی. */
    static final int IN = 64, STEPS = IN / 2;
    private static final int MODES = 8, REACH = 3;

    private static final class Layer { int out, in; float[] w, b; }

    private final int width;
    private final int[] dilations;
    private final Layer[] layers;

    Swipe(InputStream s) throws IOException {
        try (DataInputStream d = new DataInputStream(new BufferedInputStream(s, 1 << 16))) {
            if (d.readInt() != 0x53574E31) throw new IOException("bad swipe model");
            width = d.readInt();
            dilations = new int[d.readInt()];
            layers = new Layer[d.readInt()];
            for (int i = 0; i < dilations.length; i++) dilations[i] = d.readInt();
            for (int i = 0; i < layers.length; i++) {
                Layer l = layers[i] = new Layer();
                l.out = d.readInt();
                l.in = d.readInt();
                float[] scale = floats(d, l.out);
                l.b = floats(d, l.out);
                byte[] q = new byte[l.out * l.in];
                d.readFully(q);
                l.w = new float[q.length];
                for (int k = 0; k < q.length; k++) l.w[k] = q[k] * scale[k / l.in];
            }
        }
    }

    private static float[] floats(DataInputStream d, int n) throws IOException {
        float[] v = new float[n];
        for (int i = 0; i < n; i++) v[i] = d.readFloat();
        return v;
    }

    /** مسیر را به نقطه‌هایی با فاصله‌ی زمانی برابر تبدیل می‌کند؛ مکث و سرعتِ انگشت همین‌طور به مدل می‌رسد. */
    static float[][] even(float[] x, float[] y, float[] t, int n) {
        float[][] o = new float[2][IN];
        double all = t[n - 1] - t[0];
        for (int i = 0, k = 0; i < IN; i++) {
            double at = t[0] + all * i / (IN - 1);
            while (k < n - 2 && t[k + 1] < at) k++;
            int next = Math.min(k + 1, n - 1);
            double gap = t[next] - t[k], q = gap <= 0 ? 0 : Math.max(0, Math.min(1, (at - t[k]) / gap));
            o[0][i] = (float) (x[k] + (x[next] - x[k]) * q);
            o[1][i] = (float) (y[k] + (y[next] - y[k]) * q);
        }
        return o;
    }

    /**
     * @param p      خروجیِ even؛ صفر تا یک از چپ به راست و از بالا به پایینِ سه ردیفِ حرف‌ها
     * @param kx,ky  وسط هر کلید، به همان مقیاس
     * @param keys   تعداد کلیدها
     * @return برای هر لحظه: احتمالِ «هیچ کلیدی» و بعد احتمال هر کلید
     */
    float[][] run(float[][] p, float[] kx, float[] ky, int keys) {
        float[] h = first(features(p));
        for (int i = 0; i < dilations.length; i++) block(h, 1 + i * 5, dilations[i]);
        int n = layers.length;
        float[] gate = points(layers[n - 2], h), wave = points(layers[n - 1], h);
        float[] base = new float[MODES * MODES];
        float[][] r = new float[STEPS][keys + 1];
        for (int k = 0; k < keys; k++) {
            for (int u = 0; u < MODES; u++) for (int v = 0; v < MODES; v++) base[u * MODES + v] = (float) (Math.cos(Math.PI * u * kx[k]) * Math.cos(Math.PI * v * ky[k]));
            for (int t = 0; t < STEPS; t++) {
                float s = 0;
                for (int m = 0; m < base.length; m++) s += wave[m * STEPS + t] * base[m];
                r[t][k + 1] = s;
            }
        }
        for (int t = 0; t < STEPS; t++) {
            float top = -Float.MAX_VALUE, sum = 0, on = sigmoid(gate[t]);
            for (int k = 1; k <= keys; k++) top = Math.max(top, r[t][k]);
            for (int k = 1; k <= keys; k++) sum += r[t][k] = (float) Math.exp(r[t][k] - top);
            for (int k = 1; k <= keys; k++) r[t][k] *= on / sum;
            r[t][0] = 1 - on;
        }
        return r;
    }

    private static float sigmoid(float x) { return (float) (1 / (1 + Math.exp(-x))); }

    /** جا، سرعت، شتاب، تندی و پیچ؛ همان train.py. */
    private static float[] features(float[][] p) {
        float[] f = new float[8 * IN];
        for (int t = 0; t < IN; t++) {
            float[] v = new float[2], a = new float[2];
            for (int c = 0; c < 2; c++) {
                float at = 0;
                for (int i = -REACH; i <= REACH; i++) {
                    float q = p[c][Math.max(0, Math.min(IN - 1, t + i))];
                    at += q * (7 - i * i) / 21f;
                    v[c] += q * i / 28f;
                    a[c] += q * (i * i - 4) / 42f;
                }
                f[c * IN + t] = at * 2 - 1;
                f[(2 + c) * IN + t] = v[c] * 20;
                f[(4 + c) * IN + t] = a[c] * 60;
            }
            float speed = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + 1e-10f);
            f[6 * IN + t] = speed * 20;
            f[7 * IN + t] = Math.max(-2, Math.min(2, (v[0] * a[1] - v[1] * a[0]) / (speed * speed + 1e-5f)));
        }
        return f;
    }

    private float[] first(float[] f) {
        Layer l = layers[0];
        float[] h = new float[width * STEPS];
        for (int o = 0; o < width; o++) for (int t = 0; t < STEPS; t++) {
            float s = l.b[o];
            for (int i = 0; i < 8; i++) s += l.w[o * 16 + i * 2] * f[i * IN + 2 * t] + l.w[o * 16 + i * 2 + 1] * f[i * IN + 2 * t + 1];
            h[o * STEPS + t] = Math.max(0, s);
        }
        return h;
    }

    private void block(float[] h, int at, int dilation) {
        Layer deep = layers[at], wide = layers[at + 1], back = layers[at + 2], ask = layers[at + 3], say = layers[at + 4];
        float[] x = new float[h.length];
        int k = deep.in, half = k / 2;
        for (int c = 0; c < width; c++) for (int t = 0; t < STEPS; t++) {
            float s = deep.b[c];
            for (int i = 0; i < k; i++) {
                int q = t + (i - half) * dilation;
                if (q >= 0 && q < STEPS) s += deep.w[c * k + i] * h[c * STEPS + q];
            }
            x[c * STEPS + t] = s;
        }
        x = points(wide, x);
        int n = back.in * STEPS;
        float[] y = new float[n];
        for (int i = 0; i < n; i++) y[i] = x[i] * sigmoid(x[n + i]);
        y = points(back, y);
        float[] mean = new float[width], mid = new float[ask.out];
        for (int c = 0; c < width; c++) { float s = 0; for (int t = 0; t < STEPS; t++) s += y[c * STEPS + t]; mean[c] = s / STEPS; }
        for (int o = 0; o < ask.out; o++) { float s = ask.b[o]; for (int i = 0; i < width; i++) s += ask.w[o * width + i] * mean[i]; mid[o] = Math.max(0, s); }
        for (int c = 0; c < width; c++) {
            float s = say.b[c];
            for (int i = 0; i < say.in; i++) s += say.w[c * say.in + i] * mid[i];
            s = sigmoid(s);
            for (int t = 0; t < STEPS; t++) h[c * STEPS + t] += y[c * STEPS + t] * s;
        }
    }

    /** ضربِ هر لحظه در وزن‌ها. چهار ورودی با هم، تا گوشی بتواند حلقه را برداری اجرا کند. */
    private static float[] points(Layer l, float[] x) {
        float[] y = new float[l.out * STEPS], row = new float[STEPS];
        for (int o = 0; o < l.out; o++) {
            java.util.Arrays.fill(row, l.b[o]);
            int w = o * l.in;
            for (int i = 0; i < l.in; i += 4) {
                float a = l.w[w + i], b = l.w[w + i + 1], c = l.w[w + i + 2], d = l.w[w + i + 3];
                int p = i * STEPS, q = p + STEPS, r = q + STEPS, s = r + STEPS;
                for (int t = 0; t < STEPS; t++) row[t] += a * x[p + t] + b * x[q + t] + c * x[r + t] + d * x[s + t];
            }
            System.arraycopy(row, 0, y, o * STEPS, STEPS);
        }
        return y;
    }
}
