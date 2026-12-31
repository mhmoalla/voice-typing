package ir.moalla.voicetype;

import android.accessibilityservice.InputMethod;
import android.annotation.TargetApi;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.SurroundingText;

/** نوشتن از راه میکروفون شناور در اندروید ۱۳ به بعد: مثل کیبورد می‌نویسد، بی‌آن‌که کیبورد کاربر عوض شود. */
@TargetApi(33)
final class EditorConn implements Conn {
    /** خبرِ باز و بسته شدن کادرها را هم از همین راه می‌گیریم. */
    static final class Method extends InputMethod {
        private final BubbleService service;
        Method(BubbleService s) { super(s); service = s; }
        @Override public void onStartInput(EditorInfo info, boolean restarting) { super.onStartInput(info, restarting); service.inputStarted(info, restarting); }
        @Override public void onFinishInput() { super.onFinishInput(); service.inputFinished(); }
    }

    private final InputMethod.AccessibilityInputConnection ic;
    private final EditorInfo info;
    private final BubbleService service;

    private EditorConn(BubbleService s, InputMethod.AccessibilityInputConnection ic, EditorInfo info) {
        service = s;
        this.ic = ic;
        this.info = info;
    }

    static Conn of(BubbleService s) {
        InputMethod m = s.getInputMethod();
        if (m == null || !m.getCurrentInputStarted() || m.getCurrentInputConnection() == null) return null;
        return new EditorConn(s, m.getCurrentInputConnection(), m.getCurrentInputEditorInfo());
    }

    @Override public String before(int n) {
        SurroundingText t = ic.getSurroundingText(n, 0, 0);
        if (t == null) return null;
        int at = Math.max(0, Math.min(t.getSelectionStart(), t.getText().length()));
        return t.getText().subSequence(Math.max(0, at - n), at).toString();
    }

    @Override public void put(String old, String fixed, String live) {
        // فقط آن بخشِ متن زنده که عوض شده پاک و دوباره نوشته می‌شود تا نوشته نپرد
        String now = fixed + live;
        int same = 0, most = Math.min(old.length(), now.length());
        while (same < most && old.charAt(same) == now.charAt(same)) same++;
        if (old.length() > same) erase(old.length() - same);
        if (now.length() > same) ic.commitText(now.substring(same), 1, null);
    }

    @Override public void keep() { }
    @Override public void delete(int n) { erase(n); }

    /**
     * کیبورد کاربر آخرین کلمه را «در حال نوشتن» علامت می‌زند و پاک کردن از روی چنین کلمه‌ای می‌پرد و کلمه‌ی قبلش را برمی‌دارد.
     * نوشتنِ متن خالی این علامت را برمی‌دارد، بعد همان حرف‌های خودمان پاک می‌شوند.
     */
    private void erase(int n) {
        ic.commitText("", 1, null);
        ic.deleteSurroundingText(n, 0);
    }
    @Override public void enter() { if (!service.pressSend()) ic.performEditorAction(ImeConn.action(info)); }
    @Override public boolean finalOnly() { return false; }
}
