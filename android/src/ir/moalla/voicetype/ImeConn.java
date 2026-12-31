package ir.moalla.voicetype;

import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

/** نوشتن از راه کیبورد صوتی. */
final class ImeConn implements Conn {
    private final InputConnection ic;
    private final EditorInfo info;

    ImeConn(InputConnection ic, EditorInfo info) {
        this.ic = ic;
        this.info = info;
    }

    @Override public String before(int n) {
        CharSequence s = ic.getTextBeforeCursor(n, 0);
        return s == null ? null : s.toString();
    }

    @Override public void put(String old, String fixed, String live) {
        ic.beginBatchEdit();
        if (!fixed.isEmpty()) ic.commitText(fixed, 1); // جای متن زنده‌ی قبلی می‌نشیند
        if (!live.isEmpty()) ic.setComposingText(live, 1);
        else if (fixed.isEmpty()) ic.commitText("", 1);
        ic.endBatchEdit();
    }

    @Override public void keep() { ic.finishComposingText(); }
    @Override public void delete(int n) { ic.finishComposingText(); ic.deleteSurroundingText(n, 0); }
    @Override public void enter() { ic.finishComposingText(); ic.performEditorAction(action(info)); }
    @Override public boolean finalOnly() { return info != null && (info.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_NULL; }

    /**
     * تلگرام و مانند آن دکمه‌ی فرستادن را اعلام نمی‌کنند ولی به SEND جواب می‌دهند؛ کادرهای معمولی با آن به خط بعد می‌روند.
     * در کادر چندخطی، اندروید خودش «انجام شد» را می‌گذارد که فقط کیبورد را می‌بندد.
     */
    static int action(EditorInfo info) {
        int a = info == null ? 0 : info.imeOptions & EditorInfo.IME_MASK_ACTION;
        boolean lines = info != null && (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0 && (a == EditorInfo.IME_ACTION_DONE || a == EditorInfo.IME_ACTION_NEXT);
        return lines || a == EditorInfo.IME_ACTION_UNSPECIFIED || a == EditorInfo.IME_ACTION_NONE ? EditorInfo.IME_ACTION_SEND : a;
    }
}
