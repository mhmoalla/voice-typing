package ir.moalla.voicetype;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.InputMethod;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings.Secure;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.inputmethod.EditorInfo;
import android.widget.TextView;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * میکروفون شناور: هر جا کیبورد باز شود کنار کادر می‌آید و متن مستقیم همان‌جا نوشته می‌شود.
 * از محتوای صفحه فقط جای کادر و متنِ همان کادر خوانده می‌شود؛ اینترنت فقط برای گرفتنِ مدل گفتار است.
 */
public final class BubbleService extends AccessibilityService implements Dictation.Host {
    static volatile boolean running;
    private static final Set<String> SEND = new HashSet<>(Arrays.asList("ارسال", "ارسال پیام", "فرستادن", "send", "send message"));

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable look = this::look, hideTip = this::hideTip, lost = this::lost;
    private WindowManager windows;
    private Dictation dictation;
    private Bubble bubble;
    private WindowManager.LayoutParams place;
    private TextView tip;
    private boolean shown, dragging, started, secret, waiting, losing;
    private AccessibilityNodeInfo node;     // کادر فعلی، اگر برنامه‌اش آن را معرفی کند
    private int nodeId, anchorX, anchorY;

    // ---------- شروع و پایان ----------

    @Override protected void onServiceConnected() {
        Settings.open(this);
        dictation = Dictation.get(this);
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        running = true;
        bubble = new Bubble(this);
        place = params();
        listenTouch();
        lookSoon(0);
    }

    @Override public boolean onUnbind(Intent i) { end(); return super.onUnbind(i); }
    @Override public void onDestroy() { end(); super.onDestroy(); }
    @Override public void onInterrupt() { }

    private void end() {
        running = false;
        main.removeCallbacksAndMessages(null);
        if (dictation != null && dictation.mine(this)) dictation.stop();
        hideTip();
        hide();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (bubble != null) bubble.restyle();
        lookSoon(300);
    }

    @Override public InputMethod onCreateInputMethod() { return new EditorConn.Method(this); }

    void inputStarted(EditorInfo info, boolean restarting) {
        started = true;
        int kind = info.inputType & (InputType.TYPE_MASK_CLASS | InputType.TYPE_MASK_VARIATION);
        secret = kind == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
            || kind == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
            || kind == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
            || kind == (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        if (!restarting && dictation != null) dictation.fieldChanged(this);
        lookSoon(150);
    }

    void inputFinished() { started = false; secret = false; lookSoon(150); }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { lookSoon(e.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ? 250 : 120); }

    private void lookSoon(int ms) {
        if (waiting && ms > 0) return;
        waiting = true;
        main.postDelayed(look, ms);
    }

    // ---------- پیدا کردن کادر ----------

    private void look() {
        waiting = false;
        if (!running || dragging) return;
        Rect keyboard = keyboard();
        AccessibilityNodeInfo n = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (n != null && !n.isEditable()) n = null;
        // در صفحه‌های وبِ اندرویدهای قدیمی، فوکوس به خودِ کادر گزارش نمی‌شود
        if (n == null && keyboard != null && Build.VERSION.SDK_INT < 33) n = focused(getRootInActiveWindow(), 0);
        boolean hidden = secret || (n != null && n.isPassword()) || ownKeyboard();
        boolean field = !hidden && keyboard != null && (n != null || (Build.VERSION.SDK_INT >= 33 && started));
        if (!field || !Settings.bubble()) {
            node = null;
            if (dictation.mine(this)) { if (!losing) { losing = true; main.postDelayed(lost, 1200); } } // شاید فقط کادر عوض می‌شود
            else hide();
            return;
        }
        main.removeCallbacks(lost);
        losing = false;
        node = n;
        int id = n == null ? 0 : n.hashCode();
        if (Build.VERSION.SDK_INT < 33 && id != nodeId) dictation.fieldChanged(this);
        nodeId = id;
        Rect f = new Rect();
        if (n != null) n.getBoundsInScreen(f);
        anchor(f, keyboard);
        if (!shown) dictation.preload(this);
        show();
    }

    private static AccessibilityNodeInfo focused(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 40) return null;
        if (n.isEditable() && n.isFocused()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo x = focused(n.getChild(i), depth + 1);
            if (x != null) return x;
        }
        return null;
    }

    private void lost() {
        losing = false;
        if (dictation.mine(this)) dictation.stop();
        lookSoon(0);
    }

    private Rect keyboard() {
        for (AccessibilityWindowInfo w : getWindows())
            if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                Rect r = new Rect();
                w.getBoundsInScreen(r);
                if (r.height() > 0) return r;
            }
        return null;
    }

    private boolean ownKeyboard() {
        String id = Secure.getString(getContentResolver(), Secure.DEFAULT_INPUT_METHOD);
        return id != null && id.startsWith(getPackageName() + "/");
    }

    /** دکمه‌ی فرستادنِ همان برنامه، وقتی کاربر گفته «ارسال کن» یا «تمام». */
    boolean pressSend() {
        AccessibilityNodeInfo root = node == null ? getRootInActiveWindow() : root(node);
        return root != null && press(root, 0);
    }

    private static AccessibilityNodeInfo root(AccessibilityNodeInfo n) {
        AccessibilityWindowInfo w = n.getWindow();
        return w == null ? null : w.getRoot();
    }

    private static boolean press(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 40) return false;
        if (n.isClickable() && n.isEnabled() && n.isVisibleToUser() && !n.isEditable() && (send(n.getContentDescription()) || send(n.getText())))
            return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        for (int i = n.getChildCount() - 1; i >= 0; i--) if (press(n.getChild(i), depth + 1)) return true;
        return false;
    }

    private static boolean send(CharSequence s) { return s != null && SEND.contains(s.toString().trim().toLowerCase(java.util.Locale.ROOT)); }

    // ---------- جای میکروفون ----------

    private Point screen() {
        Point p = new Point();
        windows.getDefaultDisplay().getRealSize(p);
        return p;
    }

    /** بالای کادر، سمت راست؛ اگر کادر تا بالای صفحه است، درست بالای کیبورد. */
    private void anchor(Rect f, Rect keyboard) {
        int w = bubble.wide(), h = bubble.high(), gap = h / 8;
        Point s = screen();
        int top = f.isEmpty() ? 0 : f.top - h - gap / 2;
        if (top < h * 2 || top > keyboard.top - h) top = keyboard.top - h - gap;
        anchorX = (f.isEmpty() ? s.x : f.right) - gap;
        anchorY = top;
        int x = anchorX + Settings.bubbleX() - w, y = anchorY + Settings.bubbleY();
        place.x = Math.max(gap, Math.min(x, s.x - w - gap));
        place.y = Math.max(h, Math.min(y, s.y - h - gap));
    }

    private WindowManager.LayoutParams params() {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.setTitle("VoiceType");
        if (Build.VERSION.SDK_INT >= 30) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        else if (Build.VERSION.SDK_INT >= 28) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        return p;
    }

    private void show() {
        bubble.show(dictation, dictation.mine(this) ? dictation.state() : Dictation.State.IDLE);
        place.width = bubble.wide();
        place.height = bubble.high();
        try {
            if (shown) windows.updateViewLayout(bubble, place);
            else { windows.addView(bubble, place); shown = true; }
        } catch (WindowManager.BadTokenException e) { Log.w("VoiceType", "bubble", e); return; }
        if (Flavor.TEST) Log.i("VoiceType", "BUBBLE " + (place.x + place.width / 2) + " " + (place.y + place.height / 2));
    }

    private void hide() {
        if (!shown) return;
        shown = false;
        windows.removeView(bubble);
        if (Flavor.TEST) Log.i("VoiceType", "BUBBLE hidden");
    }

    private void listenTouch() {
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        float[] at = new float[4];
        bubble.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    at[0] = e.getRawX(); at[1] = e.getRawY(); at[2] = place.x; at[3] = place.y;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - at[0], dy = e.getRawY() - at[1];
                    if (!dragging && Math.hypot(dx, dy) < slop) return true;
                    dragging = true;
                    place.x = (int) (at[2] + dx);
                    place.y = (int) (at[3] + dy);
                    if (shown) windows.updateViewLayout(bubble, place);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging) Settings.bubbleAt(place.x + bubble.wide() - anchorX, place.y - anchorY);
                    else v.performClick();
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return true;
            }
            return false;
        });
        bubble.setOnClickListener(v -> {
            Ui.tap(v);
            if (!dictation.mine(this) && !Models.ready(lang())) { startActivity(new Intent(this, ModelActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; }
            if (!Dictation.allowed(this)) { openApp(); return; }
            hideTip();
            dictation.toggle(this);
        });
    }

    private void openApp() {
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("mic", true));
    }

    // ---------- Dictation.Host ----------

    /** این‌جا زبانِ کیبوردِ دیگری معلوم نیست: همان زبانِ آخر، یا هر کدام که مدلش هست. */
    @Override public Models.Lang lang() {
        Models.Lang l = Models.Lang.of(Settings.persian()), other = Models.Lang.of(!Settings.persian());
        return !Models.ready(l) && Models.ready(other) ? other : l;
    }

    @Override public Conn conn() {
        Conn c = Build.VERSION.SDK_INT >= 33 ? EditorConn.of(this) : null;
        return c != null ? c : node != null ? new NodeConn(this, node) : null;
    }

    private Dictation.State last = Dictation.State.IDLE;

    @Override public void changed() {
        Dictation.State s = dictation.mine(this) ? dictation.state() : Dictation.State.IDLE;
        bubble.show(dictation, s);
        if (s != last) { last = s; if (!dragging) { bubble.requestLayout(); lookSoon(0); } }
    }

    @Override public void message(String text) {
        hideTip();
        if (!shown) return;
        Ui ui = new Ui(this);
        tip = ui.label(text, 13, ui.text, 0);
        tip.setBackground(ui.round(ui.card, 12, ui.line));
        tip.setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9));
        tip.setTextDirection(TextView.TEXT_DIRECTION_RTL);
        tip.setMaxWidth(ui.dp(300));
        WindowManager.LayoutParams p = params();
        p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        p.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        p.y = screen().y - place.y + ui.dp(8);
        windows.addView(tip, p);
        main.postDelayed(hideTip, 5000);
    }

    private void hideTip() {
        main.removeCallbacks(hideTip);
        if (tip == null) return;
        windows.removeView(tip);
        tip = null;
    }
}
