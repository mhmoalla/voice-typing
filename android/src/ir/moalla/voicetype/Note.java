package ir.moalla.voicetype;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** متنِ یک فایل صوتی: تکه‌تکه، و هر تکه با زمانی که در فایل گفته شده است. */
final class Note {
    static final int WAITING = 0, WORKING = 1, DONE = 2, FAILED = 3;
    /** تکه‌ی تازه: بعد از این‌همه ثانیه و پایان جمله، بعد از یک مکث بلند، یا در هر حال بعد از LONGEST. */
    private static final double LONG = 25, LONGEST = 70, PAUSE = 3, SHORTEST = 8;

    static final class Part {
        double at;
        String text;
        Part(double at, String text) { this.at = at; this.text = text; }
    }

    String id, name, uri;
    /** چرا ناتمام ماند؛ جمله‌ای برای کاربر، یا null. */
    String why;
    long time;
    double seconds;
    Models.Lang lang = Models.Lang.FA;
    int state = WAITING;
    /** صدا در حافظه‌ی خود برنامه کپی شده است و با متن پاک می‌شود. */
    boolean own;
    final List<Part> parts = new ArrayList<>();

    // فقط تا وقتی برنامه باز است
    boolean copying;
    double progress, heard;
    long began;
    Engine.Job job;

    String text() {
        StringBuilder b = new StringBuilder();
        for (Part p : parts) if (!p.text.trim().isEmpty()) b.append(b.length() == 0 ? "" : "\n\n").append(p.text.trim());
        return b.toString();
    }

    String timed() {
        StringBuilder b = new StringBuilder();
        for (Part p : parts) if (!p.text.trim().isEmpty()) b.append(b.length() == 0 ? "" : "\n\n").append('[').append(clock(p.at)).append("]\n").append(p.text.trim());
        return b.toString();
    }

    static String clock(double s) {
        int n = (int) s, h = n / 3600;
        String m = n % 3600 / 60 + "", x = (n % 60 < 10 ? "0" : "") + n % 60;
        return TextFix.persianDigits(h > 0 ? h + ":" + (m.length() < 2 ? "0" : "") + m + ":" + x : m + ":" + x);
    }

    void add(List<Word> words, boolean latinDigits) {
        Part p = parts.isEmpty() ? null : parts.get(parts.size() - 1);
        double start = p == null ? 0 : p.at;
        String before = p == null ? "" : p.text;
        List<Word> group = new ArrayList<>();
        for (Word w : words) {
            if (parts.isEmpty() && group.isEmpty()) start = w.start;
            else if (!w.glued && ends(before, w.start - start, w.start - heard)) {
                put(group, latinDigits);
                group.clear();
                parts.add(new Part(w.start, ""));
                start = w.start;
            }
            group.add(w);
            before = w.text;
            heard = w.end;
        }
        put(group, latinDigits);
    }

    private static boolean ends(String before, double age, double pause) {
        boolean closed = !before.isEmpty() && ".!?؟…".indexOf(before.charAt(before.length() - 1)) >= 0;
        return age >= LONGEST || age >= LONG && closed || age >= SHORTEST && pause >= PAUSE;
    }

    private void put(List<Word> l, boolean latinDigits) {
        if (l.isEmpty()) return;
        String s = TextFix.clean(Word.join(l), latinDigits);
        if (s.isEmpty()) return;
        if (parts.isEmpty()) parts.add(new Part(l.get(0).start, ""));
        Part p = parts.get(parts.size() - 1);
        p.text += (p.text.isEmpty() ? "" : " ") + s;
    }

    JSONObject json() throws JSONException {
        JSONArray a = new JSONArray();
        for (Part p : parts) a.put(new JSONObject().put("at", p.at).put("s", p.text));
        return new JSONObject().put("name", name).put("uri", uri).put("why", why).put("time", time).put("seconds", seconds)
            .put("lang", lang.code).put("state", state).put("own", own).put("parts", a);
    }

    static Note of(String id, JSONObject o) throws JSONException {
        Note n = new Note();
        n.id = id;
        n.name = o.getString("name");
        n.uri = o.getString("uri");
        n.why = o.has("why") ? o.getString("why") : null;
        n.time = o.getLong("time");
        n.seconds = o.getDouble("seconds");
        n.lang = Models.Lang.of(!o.getString("lang").equals(Models.Lang.EN.code));
        n.state = o.getInt("state");
        n.own = o.getBoolean("own");
        JSONArray a = o.getJSONArray("parts");
        for (int i = 0; i < a.length(); i++) n.parts.add(new Part(a.getJSONObject(i).getDouble("at"), a.getJSONObject(i).getString("s")));
        return n;
    }
}
