package com.nhipngay.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Chạy nền: giữ đếm ngược và đọc nhắc kể cả khi tắt màn hình. */
public class QuestService extends Service {

    public static final String CH_RUN = "nhipngay_run";
    public static final String CH_ALERT = "nhipngay";
    private static final int ID_FG = 1001;

    static class Ev { long at; String title; String text; boolean fired; }

    private final List<Ev> events = new ArrayList<>();
    private String questTitle = "";
    private float vol = 0.9f, rate = 1f;
    private String voice = "";
    private Handler h;
    private PowerManager.WakeLock lock;

    private final Runnable loop = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            for (Ev e : events) {
                if (!e.fired && now >= e.at) {
                    e.fired = true;
                    Speaker.say(e.text, vol, rate, voice);
                    alert(e.title == null ? "Nhịp Ngày" : e.title, e.text);
                }
            }
            updateOngoing();
            if (h != null) h.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        Speaker.init(this);
        channels();
        startForeground(buildOngoing("Nhịp Ngày đang theo dõi lịch của bạn"));
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nhipngay:quest");
            lock.acquire(12 * 60 * 60 * 1000L);
        } catch (Throwable ignored) { }
        h = new Handler(Looper.getMainLooper());
        h.postDelayed(loop, 1000);
    }

    @Override public int onStartCommand(Intent it, int flags, int startId) {
        if (it != null && it.hasExtra("events")) {
            questTitle = it.getStringExtra("title");
            vol = it.getFloatExtra("vol", 0.9f);
            rate = it.getFloatExtra("rate", 1f);
            voice = it.getStringExtra("voice");
            if (voice == null) voice = "";
            parse(it.getStringExtra("events"));
            updateOngoing();
        }
        return START_STICKY;
    }

    private void parse(String json) {
        events.clear();
        try {
            JSONArray a = new JSONArray(json == null ? "[]" : json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Ev e = new Ev();
                e.at = o.optLong("at");
                e.title = o.optString("title");
                e.text = o.optString("text");
                if (e.at > System.currentTimeMillis() - 60000) events.add(e);
            }
        } catch (Throwable ignored) { }
    }

    private void channels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel run = new NotificationChannel(CH_RUN, "Đang chạy", NotificationManager.IMPORTANCE_LOW);
            run.setShowBadge(false);
            NotificationChannel al = new NotificationChannel(CH_ALERT, "Nhắc việc", NotificationManager.IMPORTANCE_HIGH);
            al.setDescription("Thông báo khi tới giờ công việc, thói quen");
            if (nm != null) { nm.createNotificationChannel(run); nm.createNotificationChannel(al); }
        }
    }

    private PendingIntent open() {
        Intent it = new Intent(this, MainActivity.class);
        it.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int fl = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) fl |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(this, 0, it, fl);
    }

    private Notification buildOngoing(String text) {
        return new NotificationCompat.Builder(this, CH_RUN)
                .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
                .setContentTitle(questTitle == null || questTitle.isEmpty() ? "Nhịp Ngày" : questTitle)
                .setContentText(text)
                .setOngoing(true)
                .setSilent(true)
                .setContentIntent(open())
                .build();
    }

    private void startForeground(Notification n) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                ServiceCompat.startForeground(this, ID_FG, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(ID_FG, n);
            }
        } catch (Throwable t) {
            try { startForeground(ID_FG, n); } catch (Throwable ignored) { }
        }
    }

    private void updateOngoing() {
        long next = Long.MAX_VALUE;
        for (Ev e : events) if (!e.fired && e.at < next) next = e.at;
        String tx;
        if (next == Long.MAX_VALUE) tx = "Không có mốc nào sắp tới";
        else {
            long s = Math.max(0, (next - System.currentTimeMillis()) / 1000);
            tx = "Mốc kế tiếp sau " + (s / 60) + " phút " + (s % 60) + " giây";
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(ID_FG, buildOngoing(tx));
        } catch (Throwable ignored) { }
    }

    private void alert(String title, String body) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationCompat.Builder b = new NotificationCompat.Builder(this, CH_ALERT)
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setContentIntent(open())
                    .setFullScreenIntent(open(), true);
            if (nm != null) nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
        } catch (Throwable ignored) { }
    }

    @Override public void onDestroy() {
        if (h != null) { h.removeCallbacksAndMessages(null); h = null; }
        try { if (lock != null && lock.isHeld()) lock.release(); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent it) { return null; }
}
