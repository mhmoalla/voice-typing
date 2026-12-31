package ir.moalla.voicetype;

import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;

/** نوشتن از راه میکروفون شناور در اندروید ۷ تا ۱۲: کل متنِ کادر با متن تازه جایگزین می‌شود. */
final class NodeConn implements Conn {
    private final BubbleService service;
    private final AccessibilityNodeInfo node;

    NodeConn(BubbleService s, AccessibilityNodeInfo node) {
        service = s;
        this.node = node;
    }

    private String text() {
        node.refresh();
        CharSequence t = node.getText();
        // بعضی کادرهای خالی، نوشته‌ی راهنما را به‌جای متن می‌دهند
        if (t == null || (Build.VERSION.SDK_INT >= 26 && node.isShowingHintText())) return "";
        return t.toString();
    }

    private int cursor(String t) {
        int at = node.getTextSelectionStart();
        return at < 0 || at > t.length() ? t.length() : at;
    }

    @Override public String before(int n) {
        String t = text();
        int at = cursor(t);
        return t.substring(Math.max(0, at - n), at);
    }

    private void replace(int back, String with) {
        String t = text();
        int at = cursor(t), from = Math.max(0, at - back), to = Math.max(at, Math.min(node.getTextSelectionEnd(), t.length()));
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t.substring(0, from) + with + t.substring(to));
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) return;
        b = new Bundle();
        b.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, from + with.length());
        b.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, from + with.length());
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, b);
    }

    @Override public void put(String old, String fixed, String live) { replace(old.length(), fixed + live); }
    @Override public void keep() { }
    @Override public void delete(int n) { replace(n, ""); }
    @Override public void enter() {
        if (service.pressSend()) return;
        if (Build.VERSION.SDK_INT >= 30 && node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId())) return;
        if (node.isMultiLine()) replace(0, "\n");
    }
    @Override public boolean finalOnly() { return false; }
}
