package ir.moalla.voicetype;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** فایل صوتی (پیام صوتیِ پیام‌رسان‌ها، ضبط‌شده‌ی گوشی، صدای ویدئو) را به صدای ۱۶ کیلوهرتزِ موتور تبدیل می‌کند. */
final class Sound {
    interface To {
        /** @return ادامه بدهد؟ */
        boolean hear(float[] x, double seconds, double all) throws Exception;
    }

    private static final int RATE = 16000, WAIT_US = 10000, SIDE = 24;

    private int from, channels, encoding;
    // نمونه‌های نرخ اصلی که هنوز لازم‌اند؛ پیش از اولین نمونه سکوت فرض می‌شود
    private float[] old = new float[1 << 16];
    private int have;
    private double at;

    static void read(Context c, Uri file, To to) throws Exception {
        MediaExtractor x = new MediaExtractor();
        MediaCodec d = null;
        try {
            x.setDataSource(c, file, null);
            MediaFormat f = null;
            for (int i = 0; i < x.getTrackCount() && f == null; i++) {
                MediaFormat t = x.getTrackFormat(i);
                if (t.getString(MediaFormat.KEY_MIME).startsWith("audio/")) { f = t; x.selectTrack(i); }
            }
            if (f == null) throw new IOException("no audio");
            double all = f.containsKey(MediaFormat.KEY_DURATION) ? f.getLong(MediaFormat.KEY_DURATION) / 1e6 : 0;
            d = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            d.configure(f, null, null, 0);
            d.start();
            new Sound().run(x, d, all, to);
        } finally {
            if (d != null) d.release();
            x.release();
        }
    }

    private void run(MediaExtractor x, MediaCodec d, double all, To to) throws Exception {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean fed = false;
        double said = 0;
        format(d.getOutputFormat());
        while (true) {
            if (!fed) {
                int i = d.dequeueInputBuffer(WAIT_US);
                if (i >= 0) {
                    int n = x.readSampleData(d.getInputBuffer(i), 0);
                    fed = n < 0;
                    d.queueInputBuffer(i, 0, Math.max(0, n), fed ? 0 : x.getSampleTime(), fed ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    if (!fed) x.advance();
                }
            }
            int o = d.dequeueOutputBuffer(info, WAIT_US);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format(d.getOutputFormat());
            if (o < 0) continue;
            boolean end = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            ByteBuffer b = d.getOutputBuffer(o);
            b.position(info.offset).limit(info.offset + info.size);
            float[] y = turn(mono(b.order(ByteOrder.nativeOrder())), end);
            d.releaseOutputBuffer(o, false);
            said += y.length / (double) RATE;
            if (y.length > 0 && !to.hear(y, said, all) || end) return;
        }
    }

    private void format(MediaFormat f) {
        if (!f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) return;
        from = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        encoding = f.containsKey(MediaFormat.KEY_PCM_ENCODING) ? f.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
    }

    private float[] mono(ByteBuffer b) throws IOException {
        boolean real = encoding == AudioFormat.ENCODING_PCM_FLOAT;
        if (!real && encoding != AudioFormat.ENCODING_PCM_16BIT) throw new IOException("encoding " + encoding);
        float[] m = new float[b.remaining() / (real ? 4 : 2) / channels];
        for (int i = 0; i < m.length; i++) {
            float s = 0;
            for (int k = 0; k < channels; k++) s += real ? b.getFloat() : b.getShort() / 32768f;
            m[i] = s / channels;
        }
        return m;
    }

    /** تبدیل نرخ با پالایه‌ی پایین‌گذر (sinc با پنجره‌ی هَن) تا صدای زیر به حرف‌ها نریزد. */
    private float[] turn(float[] x, boolean end) {
        if (from == RATE) return x;
        double step = from / (double) RATE, cut = Math.min(1, RATE / (double) from) * 0.94, side = SIDE / Math.min(1, RATE / (double) from);
        if (have == 0) { have = (int) side + 1; at = have; }
        int more = end ? (int) side + 1 : 0;
        if (have + x.length + more > old.length) old = java.util.Arrays.copyOf(old, Math.max(old.length * 2, have + x.length + more));
        System.arraycopy(x, 0, old, have, x.length);
        java.util.Arrays.fill(old, have + x.length, have + x.length + more, 0);
        have += x.length + more;
        int n = Math.max(0, (int) Math.ceil((have - side - 1 - at) / step));
        float[] y = new float[n];
        for (int i = 0; i < n; i++, at += step) {
            double s = 0, w = 0;
            for (int k = (int) Math.ceil(at - side); k <= at + side; k++) {
                double t = k - at, a = Math.PI * t * cut, q = (a == 0 ? 1 : Math.sin(a) / a) * (0.5 + 0.5 * Math.cos(Math.PI * t / side));
                s += old[k] * q;
                w += q;
            }
            y[i] = (float) (s / w);
        }
        int drop = Math.max(0, (int) (at - side) - 1);
        System.arraycopy(old, drop, old, 0, have - drop);
        have -= drop;
        at -= drop;
        return y;
    }
}
