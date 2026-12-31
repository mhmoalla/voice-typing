package ir.moalla.voicetype;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** یک کلمه با زمان شروع و پایانش (ثانیه). */
final class Word {
    String text;
    double start, end;
    /** به کلمه‌ی قبلی می‌چسبد و فاصله نمی‌خواهد. */
    boolean glued;

    static List<Word> list(JSONArray a) throws JSONException {
        List<Word> l = new ArrayList<>();
        if (a == null) return l;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Word w = new Word();
            w.text = o.optString("text", "");
            if (w.text.isEmpty()) continue;
            w.start = o.optDouble("start", 0);
            w.end = o.optDouble("end", w.start);
            w.glued = o.optBoolean("join", false);
            l.add(w);
        }
        return l;
    }

    static String join(List<Word> words) {
        StringBuilder b = new StringBuilder();
        for (Word w : words) {
            if (b.length() > 0 && !w.glued) b.append(' ');
            b.append(w.text);
        }
        return b.toString().trim();
    }
}
