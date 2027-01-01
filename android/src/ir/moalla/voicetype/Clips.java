package ir.moalla.voicetype;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import java.util.List;

/** حافظه‌ی کپی: آخرین متن‌هایی که کاربر کپی کرده، فقط در همین گوشی. */
final class Clips implements ClipboardManager.OnPrimaryClipChangedListener {
    private static final int MOST = 30, LONGEST = 5000;
    private final Context context;
    private final ClipboardManager board;

    Clips(Context c) {
        context = c;
        board = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        board.addPrimaryClipChangedListener(this);
    }

    void close() { board.removePrimaryClipChangedListener(this); }

    /** متنی که همین حالا کپی است، یا null. */
    String now() {
        ClipData c = board.getPrimaryClip();
        if (c == null || c.getItemCount() == 0) return null;
        CharSequence s = c.getItemAt(0).coerceToText(context);
        return s == null || s.toString().trim().isEmpty() ? null : s.toString();
    }

    @Override public void onPrimaryClipChanged() {
        if (!Settings.keepClips()) return;
        ClipDescription d = board.getPrimaryClipDescription();
        if (d == null || !(d.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) || d.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML))) return;
        // رمزی که از برنامه‌ی نگه‌داریِ رمز کپی شده نباید جایی بماند
        if (Build.VERSION.SDK_INT >= 24 && d.getExtras() != null && d.getExtras().getBoolean("android.content.extra.IS_SENSITIVE")) return;
        String s = now();
        if (s == null || s.length() > LONGEST) return;
        List<String> l = Settings.list("clips");
        l.remove(s);
        l.add(0, s);
        while (l.size() > MOST) l.remove(l.size() - 1);
        Settings.list("clips", l);
    }
}
