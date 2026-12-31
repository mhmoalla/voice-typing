package test.host;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** کادرهایی شبیه برنامه‌های واقعی؛ متنشان در log نوشته می‌شود. */
public final class HostActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private String last = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String mode = getIntent().getStringExtra("mode");
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        if ("web".equals(mode)) web(all); else chat(all, "password".equals(mode));
        all.setFitsSystemWindows(true);
        setContentView(all);
    }

    private void web(LinearLayout all) {
        WebView w = new WebView(this);
        w.getSettings().setJavaScriptEnabled(true);
        w.loadData("<body style='margin:0'><div style='height:20vh'></div><textarea id=t dir=auto style='width:96%;height:20vh;font-size:18px'></textarea>", "text/html", "utf-8");
        all.addView(w, new LinearLayout.LayoutParams(-1, -1));
        h.postDelayed(new Runnable() {
            @Override public void run() {
                w.evaluateJavascript("document.getElementById('t').value", v -> say(v));
                h.postDelayed(this, 300);
            }
        }, 1000);
    }

    private void chat(LinearLayout all, boolean password) {
        TextView sent = new TextView(this);
        sent.setTextSize(18);
        all.addView(sent, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.BOTTOM);
        EditText e = new EditText(this);
        e.setHint("پیام");
        e.setMaxLines(6);
        e.setInputType(InputType.TYPE_CLASS_TEXT | (password ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES));
        String text = getIntent().getStringExtra("text");
        if (text != null) { e.setText(text); e.setSelection(e.length()); }
        row.addView(e, new LinearLayout.LayoutParams(0, -2, 1));
        Button s = new Button(this);
        s.setText(">");
        s.setContentDescription("Send");
        s.setOnClickListener(v -> {
            Log.i("HOST", "SENT [" + e.getText().toString().replace("\n", "\\n") + "]");
            sent.setText(e.getText());
            e.setText("");
        });
        // تلگرام و واتساپ هم به فرمان ارسالِ کیبورد جواب می‌دهند، با این‌که دکمه‌اش را اعلام نمی‌کنند
        e.setOnEditorActionListener((v, action, key) -> action == android.view.inputmethod.EditorInfo.IME_ACTION_SEND && s.performClick());
        row.addView(s);
        all.addView(row);
        h.post(new Runnable() {
            @Override public void run() { say(e.getText().toString().replace("\n", "\\n")); h.postDelayed(this, 200); }
        });
    }

    private void say(String t) { if (!t.equals(last)) { last = t; Log.i("HOST", "TEXT [" + t + "]"); } }
}
