package ir.moalla.voicetype;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

/** متنِ فایل‌های صوتی و صفِ کارشان؛ همه در حافظه‌ی خصوصی برنامه. فقط روی نخ اصلی صدا زده می‌شود. */
final class Notes implements Engine.Reader, Models.Listener {
    interface Listener { void notesChanged(Note n); }

    private static Notes one;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService COPY = Executors.newSingleThreadExecutor();

    private final Context context;
    private final File folder, sounds;
    private final List<Note> all = new ArrayList<>();
    private final List<Listener> listeners = new ArrayList<>();

    static Notes get(Context c) { if (one == null) one = new Notes(c.getApplicationContext()); return one; }

    private Notes(Context c) {
        context = c;
        folder = new File(c.getFilesDir(), "notes");
        sounds = new File(c.getFilesDir(), "sounds");
        folder.mkdirs();
        sounds.mkdirs();
        File[] l = folder.listFiles((d, n) -> n.endsWith(".json"));
        if (l != null) for (File f : l) {
            try {
                Note n = Note.of(f.getName().substring(0, f.getName().length() - 5), new JSONObject(new String(bytes(f), StandardCharsets.UTF_8)));
                // خودش دوباره شروع نمی‌شود: اگر همین فایل برنامه را بسته باشد، هر بار می‌بندد
                if (n.state == Note.WORKING || n.state == Note.WAITING && n.own && !new File(Uri.parse(n.uri).getPath()).exists()) { n.state = Note.FAILED; n.why = "نیمه‌کاره ماند."; }
                all.add(n);
            } catch (IOException | JSONException | RuntimeException e) { Log.w("VoiceType", "note " + f.getName(), e); }
        }
        Collections.sort(all, (a, b) -> Long.compare(b.time, a.time));
        Models.listen(this);
        MAIN.post(this::pump);
    }

    List<Note> all() { return all; }
    Note find(String id) { for (Note n : all) if (n.id.equals(id)) return n; return null; }
    void listen(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    void forget(Listener l) { listeners.remove(l); }
    /** صفحه‌ای از برنامه باز است. */
    boolean watched() { return !listeners.isEmpty(); }
    private void tell(Note n) { for (Listener l : new ArrayList<>(listeners)) l.notesChanged(n); }
    Note working() { for (Note n : all) if (n.state == Note.WORKING) return n; return null; }

    // ---------- کارها ----------

    /** @param ours اجازه‌ی خواندنِ فایل فقط تا بسته شدنِ صفحه است؛ پس صدا در برنامه کپی می‌شود */
    Note add(Uri file, Models.Lang lang, boolean ours) {
        Note n = new Note();
        n.time = System.currentTimeMillis();
        while (find(String.valueOf(n.time)) != null) n.time++;
        n.id = String.valueOf(n.time);
        n.name = name(file);
        n.uri = file.toString();
        n.lang = lang;
        boolean keep = false;
        if (!ours) try {
            context.getContentResolver().takePersistableUriPermission(file, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            keep = true;
        } catch (SecurityException e) { Log.i("VoiceType", "file is copied"); }
        all.add(0, n);
        if (keep || ContentResolver.SCHEME_FILE.equals(file.getScheme())) save(n);
        else copy(n, file);
        pump();
        tell(n);
        return n;
    }

    private void copy(Note n, Uri file) {
        n.copying = n.own = true;
        File to = new File(sounds, n.id);
        COPY.execute(() -> {
            String why = null;
            try (InputStream i = context.getContentResolver().openInputStream(file); OutputStream o = new FileOutputStream(to)) {
                if (i == null) throw new IOException("empty");
                byte[] b = new byte[1 << 16];
                for (int k; (k = i.read(b)) > 0; ) o.write(b, 0, k);
            } catch (IOException | RuntimeException e) { Log.w("VoiceType", "copy", e); why = "این فایل را نتوانستم بردارم."; }
            String bad = why;
            MAIN.post(() -> {
                n.copying = false;
                if (!all.contains(n)) { to.delete(); return; } // همان وسط حذف شد
                n.uri = Uri.fromFile(to).toString();
                if (bad != null) { n.state = Note.FAILED; n.why = bad; to.delete(); }
                save(n);
                pump();
                tell(n);
            });
        });
    }

    private String name(Uri u) {
        String s = null;
        if (ContentResolver.SCHEME_CONTENT.equals(u.getScheme())) {
            try (Cursor c = context.getContentResolver().query(u, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
                if (c != null && c.moveToFirst()) s = c.getString(0);
            } catch (RuntimeException e) { Log.w("VoiceType", "name", e); }
        }
        if (s == null) s = u.getLastPathSegment();
        if (s == null) s = "";
        int dot = s.lastIndexOf('.');
        if (dot > 0 && s.length() - dot <= 6) s = s.substring(0, dot);
        return s.trim().isEmpty() ? "فایل صدا" : s.trim();
    }

    /** از اول، با این زبان. */
    void again(Note n, Models.Lang lang) {
        drop(n);
        n.lang = lang;
        n.state = Note.WAITING;
        n.why = null;
        n.parts.clear();
        save(n);
        pump();
        tell(n);
    }

    void cancel(Note n) {
        drop(n);
        n.state = Note.FAILED;
        n.why = "متوقف شد.";
        save(n);
        pump();
        tell(n);
    }

    void delete(Note n) {
        drop(n);
        all.remove(n);
        if (!new File(folder, n.id + ".json").delete()) Log.w("VoiceType", "note not deleted");
        if (n.own) new File(sounds, n.id).delete();
        else try { context.getContentResolver().releasePersistableUriPermission(Uri.parse(n.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (SecurityException e) { Log.i("VoiceType", "no permission to give back"); }
        pump();
        tell(n);
    }

    private void drop(Note n) { if (n.job != null) n.job.cancelled = true; n.job = null; }

    /** کار بعدیِ صف؛ فایل‌ها یکی‌یکی و به ترتیبِ آمدن. */
    private void pump() {
        if (working() == null) for (int i = all.size() - 1; i >= 0; i--) {
            Note n = all.get(i);
            if (n.state != Note.WAITING || n.copying || !Models.ready(n.lang)) continue;
            n.state = Note.WORKING;
            n.parts.clear();
            n.heard = n.progress = 0;
            n.began = SystemClock.elapsedRealtime();
            save(n);
            n.job = Dictation.get(context).read(Uri.parse(n.uri), n.lang, this);
            WorkService.start(context);
            tell(n);
            break;
        }
        if (working() == null) WorkService.stop();
    }

    @Override public void modelsChanged() { pump(); }

    void save(Note n) {
        File f = new File(folder, n.id + ".json"), t = new File(folder, n.id + ".new");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(n.json().toString().getBytes(StandardCharsets.UTF_8)); }
        catch (IOException | JSONException e) { Log.e("VoiceType", "note not saved", e); return; }
        if (!t.renameTo(f)) Log.e("VoiceType", "note not saved");
    }

    // ---------- خبرهای موتور ----------

    private Note of(Engine.Job j) { for (Note n : all) if (n.job == j) return n; return null; }

    @Override public void piece(Engine.Job j, List<Word> words, double part) {
        Note n = of(j);
        if (n == null) return;
        n.progress = part;
        n.seconds = j.seconds;
        n.add(words, Settings.latinDigits() || n.lang == Models.Lang.EN);
        WorkService.show(n);
        tell(n);
    }

    @Override public void over(Engine.Job j, String why) {
        Note n = of(j);
        if (n == null) return;
        n.job = null;
        n.seconds = j.seconds;
        n.state = why == null ? Note.DONE : Note.FAILED;
        if (why != null) { Log.w("VoiceType", "sound " + why); n.why = "این فایل را نتوانستم بخوانم."; }
        save(n);
        if (Flavor.TEST) {
            String t = n.text().replace('\n', ' ');
            Log.i("VoiceType", "LENGTH " + t.length() + " parts " + n.parts.size());
            Log.i("VoiceType", "SOUND [" + t.substring(0, Math.min(1500, t.length())) + "]");
        }
        if (!watched()) WorkService.done(context, n);
        pump();
        tell(n);
    }

    private static byte[] bytes(File f) throws IOException {
        try (FileInputStream i = new FileInputStream(f)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int k; (k = i.read(b)) > 0; ) o.write(b, 0, k);
            return o.toByteArray();
        }
    }
}
