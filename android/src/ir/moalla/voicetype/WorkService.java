package ir.moalla.voicetype;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

/** تا وقتی فایلی دارد متن می‌شود برنامه زنده می‌ماند، حتی با صفحه‌ی خاموش؛ پیشرفت را در اعلان‌ها نشان می‌دهد. */
public final class WorkService extends Service {
    private static final int BUSY = 1, READY = 2;
    private static final long LONGEST = 3 * 60 * 60 * 1000L;
    private static WorkService on;
    private static boolean wanted;
    private PowerManager.WakeLock awake;

    static void start(Context c) {
        wanted = true;
        if (on != null) return;
        Intent i = new Intent(c, WorkService.class);
        // از پس‌زمینه شاید اجازه ندهد؛ کار بدون اعلان هم جلو می‌رود
        try { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i); }
        catch (RuntimeException e) { Log.w("VoiceType", "service", e); }
    }

    static void stop() {
        wanted = false;
        if (on != null) on.stopSelf();
    }

    static void show(Note n) { if (on != null) manager(on).notify(BUSY, on.busy(n)); }

    /** صفحه‌ی برنامه باز نیست؛ خبر بده که متن آماده است. */
    static void done(Context c, Note n) {
        channel(c);
        Notification.Builder b = builder(c, n).setContentTitle(n.state == Note.DONE ? "متن آماده است" : "متن آماده نشد").setContentText(n.name).setAutoCancel(true);
        manager(c).notify(READY, b.build());
    }

    /** کاربر خودش به برنامه برگشت؛ خبرِ «آماده است» دیگر لازم نیست. */
    static void seen(Context c) { manager(c).cancel(READY); }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        channel(this);
        Note n = Notes.get(this).working();
        if (Build.VERSION.SDK_INT >= 29) startForeground(BUSY, busy(n), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(BUSY, busy(n));
        on = this;
        if (!wanted) { stopSelf(); return START_NOT_STICKY; }
        if (awake == null) {
            awake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "voicetype:file");
            awake.acquire(LONGEST);
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        on = null;
        if (awake != null && awake.isHeld()) awake.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    private Notification busy(Note n) {
        Notification.Builder b = builder(this, n).setContentTitle("دارم به فایل گوش می‌دهم").setOngoing(true).setOnlyAlertOnce(true);
        if (n != null) b.setContentText(n.name + "، " + TextFix.persianDigits(String.valueOf((int) (n.progress * 100))) + "٪").setProgress(100, (int) (n.progress * 100), false);
        return b.build();
    }

    private static NotificationManager manager(Context c) { return (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE); }

    private static void channel(Context c) {
        if (Build.VERSION.SDK_INT >= 26) manager(c).createNotificationChannel(new NotificationChannel("files", "تبدیل فایل به متن", NotificationManager.IMPORTANCE_LOW));
    }

    @SuppressWarnings("deprecation")
    private static Notification.Builder builder(Context c, Note n) {
        Intent i = n == null ? new Intent(c, MainActivity.class) : new Intent(c, SoundActivity.class).putExtra("id", n.id);
        PendingIntent p = PendingIntent.getActivity(c, n == null ? 0 : n.id.hashCode(), i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return (Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, "files") : new Notification.Builder(c)).setSmallIcon(R.drawable.ic_wave).setColor(c.getColor(R.color.brand)).setContentIntent(p);
    }
}
