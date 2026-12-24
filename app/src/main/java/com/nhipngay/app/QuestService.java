package com.nhipngay.app;

import android.app.AlarmManager;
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
    private static final String ACT_FIRE = "com.nhipngay.app.FIRE";
    static final String ACT_NOTE = "com.nhipngay.app.NOTE";
    /* moc da doc (gio|tieu de): lich gui lai van chua moc vua qua thi khong doc lan nua */
    private final java.util.HashMap<String, Long> daDoc = new java.util.HashMap<>();
    private static final int RQ_BASE = 7000;
    private static final int MAX_ALARM = 150;   /* 22/12: 48 làm rơi mốc thứ 49 trở đi (nhận 53–60 mốc) */

    static class Ev { long at; String title; String text; boolean fired; boolean wake; String hoi; String xong; }
    /* đã đọc mốc này chưa: cùng tiêu đề, cùng câu (hoặc cùng mốc "xong thẻ") và lệch nhau dưới 90 giây.
       Trước đây so khớp đúng từng mili-giây: mốc "xong thẻ" tính lại mỗi lần app gửi lịch nên lệch vài trăm
       mili-giây -> báo thức đặt lại -> đọc lần nữa (log 22/12 20:12:50 và 20:12:51). */
    private final java.util.HashMap<String, String> daDocCau = new java.util.HashMap<>();
    private boolean daDocRoi(Ev e) {
        for (java.util.Map.Entry<String, Long> en : daDoc.entrySet()) {
            String k = en.getKey(); int p = k.indexOf('|');
            if (p < 0 || !k.substring(p + 1).equals(e.title)) continue;
            if (Math.abs(en.getValue() - e.at) >= 90000L) continue;
            String cau = daDocCau.get(k);
            if (e.xong != null || cau == null || cau.equals(e.text)) return true;
        }
        return false;
    }
    static final String ACT_TRA_LOI = "com.nhipngay.app.TRA_LOI";
    static final String ACT_VIS = "com.nhipngay.app.VIS";
    static final String ACT_DUNG = "com.nhipngay.app.DUNG";
    /** Tạm dừng toàn bộ: nền không đọc, không bật màn hình, không mở app, không rung, không đặt báo thức. */
    private volatile boolean dung = false;
    /* thẻ cố định hết giờ đang chờ anh chọn gia hạn / hủy — nhắc mỗi phút tới khi anh chọn */
    private String hoiCho = null, hoiTitle = "", hoiText = "";
    private String lichCuoi = ""; private long lichGhiLuc = 0;
    private final java.util.HashMap<String, Long> daDocTieuDe = new java.util.HashMap<>();
    private Runnable hoiLap = null;

    private boolean appOnTop = false;
    private final List<Ev> events = new ArrayList<>();
    private String questTitle = "";
    private float vol = 0.9f, rate = 1f;
    private String voice = "";
    private Handler h;
    private PowerManager.WakeLock lock;

    private final Runnable loop = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            for (int i = 0; i < events.size(); i++) {      /* lưới dự phòng khi máy đang thức */
                Ev e = events.get(i);
                if (!e.fired && now >= e.at) fireOne(i);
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
        try {   /* app bị tắt lúc đang tạm dừng toàn bộ: dịch vụ chạy lại vẫn phải im */
            dung = getSharedPreferences("nhipngay_voice", MODE_PRIVATE).getBoolean("dungHet", false);
            if (dung) Speaker.datIm(true);
        } catch (Throwable ignored) { }
    }

    @Override public int onStartCommand(Intent it, int flags, int startId) {
        if (it != null && ACT_FIRE.equals(it.getAction())) {
            fireOne(it.getIntExtra("idx", -1));
            return START_STICKY;
        }
        if (it != null && ACT_DUNG.equals(it.getAction())) {
            boolean on = it.getBooleanExtra("on", false);
            dung = on; Speaker.datIm(on);
            if (on) {
                hoiCho = null;
                if (hoiLap != null && h != null) h.removeCallbacks(hoiLap);
                events.clear(); scheduleAlarms();
                MainActivity.log(this, "[" + gio() + "] NỀN   ⏸ Tạm dừng toàn bộ — nền im: không đọc, không bật màn hình, không mở app, huỷ hết báo thức");
            } else MainActivity.log(this, "[" + gio() + "] NỀN   ▶ Tiếp tục tất cả — nền chạy lại theo lịch mới");
            updateOngoing();
            return START_STICKY;
        }
        if (it != null && ACT_VIS.equals(it.getAction())) {
            boolean v = it.getBooleanExtra("vis", false);
            if (v != appOnTop) MainActivity.log(this, "[" + gio() + "] NỀN   App " + (v ? "đang MỞ → nền im, app tự đọc" : "đã ẨN → nền đọc"));
            appOnTop = v;
            return START_STICKY;
        }
        if (it != null && ACT_TRA_LOI.equals(it.getAction())) {
            String id = it.getStringExtra("id");
            if (hoiCho != null && (id == null || id.equals(hoiCho))) {
                hoiCho = null;
                if (hoiLap != null && h != null) h.removeCallbacks(hoiLap);
                MainActivity.log(this, "[" + gio() + "] NỀN   Anh đã trả lời câu hỏi hết giờ — thôi nhắc");
            }
            return START_STICKY;
        }
        if (it != null && ACT_NOTE.equals(it.getAction())) {
            String t = it.getStringExtra("ntitle"), b = it.getStringExtra("nbody");
            alert(t == null ? "Nhịp Ngày" : t, b == null ? "" : b, false);
            MainActivity.log(this, "[" + gio() + "] NỀN   Thông báo \"" + t + "\" (không đọc, lịch nền giữ nguyên)");
            return START_STICKY;
        }
        if (it != null && it.hasExtra("events")) {
            questTitle = it.getStringExtra("title");
            vol = it.getFloatExtra("vol", 0.9f);
            rate = it.getFloatExtra("rate", 1f);
            voice = it.getStringExtra("voice");
            if (voice == null) voice = "";
            appOnTop = it.getBooleanExtra("vis", false);
            String evJs = it.getStringExtra("events");
            parse(evJs);
            int dat = scheduleAlarms();       /* báo thức cấp hệ thống: kêu cả khi tắt màn hình */
            /* App gửi lại lịch mỗi 20 giây (có lúc 5 lần trong 1 giây): trước đây mỗi lần đều ghi 1 dòng
               "Nhận 37 mốc", lấp đầy nhật ký. Nay chỉ ghi khi lịch THẬT SỰ đổi, hoặc 30 phút một lần. */
            String khoa = (evJs == null ? "" : evJs) + "|" + dat + "|" + canExact();
            long bayGio = System.currentTimeMillis();
            if (!khoa.equals(lichCuoi) || bayGio - lichGhiLuc > 30 * 60000L) {
                lichCuoi = khoa; lichGhiLuc = bayGio;
                MainActivity.log(this, "[" + gio() + "] NỀN   Nhận " + events.size()
                        + " mốc · đặt " + dat + " báo thức hệ thống" + (canExact() ? "" : " (CHƯA có quyền báo thức chính xác)"));
            }
            updateOngoing();
            taiSanEdge();
        }
        return START_STICKY;
    }

    /* cấu hình giọng do app lưu (Edge hay giọng máy) */
    private String engine() {
        return getSharedPreferences("nhipngay_voice", MODE_PRIVATE).getString("engine", "device");
    }
    private String edgeVoice() {
        return getSharedPreferences("nhipngay_voice", MODE_PRIVATE).getString("edgeVoice", "vi-VN-HoaiMyNeural");
    }
    /** Tải sẵn tiếng Edge cho các mốc trong 4 giờ tới (lúc còn mạng), để tới giờ ở nền khỏi cần mạng. */
    private void taiSanEdge() {
        if (!"edge".equals(engine())) return;
        long now = System.currentTimeMillis(); int n = 0;
        for (Ev e : events) {
            if (e.fired || e.at < now || e.at > now + 4 * 3600000L || e.text == null) continue;
            if (EdgeTts.daCo(e.text, edgeVoice(), rate) != null) continue;
            Speaker.taiSan(e.text, edgeVoice(), rate);
            if (++n >= 12) break;
        }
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
                /* chi moc SANG THE MOI moi duoc bat sang man hinh */
                e.wake = o.optBoolean("w", false);
                e.hoi = o.has("hoi") ? o.optString("hoi", null) : null;
                e.xong = o.has("xong") ? o.optString("xong", null) : null;
                if (daDocRoi(e)) e.fired = true;
                if (e.at > System.currentTimeMillis() - 60000) events.add(e);
            }
        } catch (Throwable ignored) { }
    }

    /** Đặt báo thức chính xác cho từng mốc — không phụ thuộc vòng lặp, chạy được trong Doze. */
    private boolean canExact() {
        try {
            if (Build.VERSION.SDK_INT < 31) return true;
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            return am != null && am.canScheduleExactAlarms();
        } catch (Throwable t) { return true; }
    }

    private int scheduleAlarms() {
        int dat = 0;
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am == null) return 0;
        for (int i = 0; i < MAX_ALARM; i++) {
            PendingIntent old = alarmPi(i, false);
            if (old != null) { try { am.cancel(old); old.cancel(); } catch (Throwable ignored) { } }
        }
        long now = System.currentTimeMillis();
        int n = Math.min(events.size(), MAX_ALARM);
        for (int i = 0; i < n; i++) {
            Ev e = events.get(i);
            if (e.fired || e.at <= now) continue;
            PendingIntent pi = alarmPi(i, true);
            if (pi == null) continue;
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, e.at, pi);
                else
                    am.setExact(AlarmManager.RTC_WAKEUP, e.at, pi);
                dat++;
            } catch (SecurityException se) {                 /* chưa cho quyền báo thức chính xác */
                try { am.set(AlarmManager.RTC_WAKEUP, e.at, pi); dat++; } catch (Throwable ignored) { }
            } catch (Throwable ignored) { }
        }
        return dat;
    }

    private PendingIntent alarmPi(int idx, boolean create) {
        Intent it = new Intent(this, QuestService.class).setAction(ACT_FIRE).putExtra("idx", idx);
        it.setData(android.net.Uri.parse("nhipngay://ev/" + idx));
        int fl = create ? PendingIntent.FLAG_UPDATE_CURRENT : PendingIntent.FLAG_NO_CREATE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) fl |= PendingIntent.FLAG_IMMUTABLE;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                return PendingIntent.getForegroundService(this, RQ_BASE + idx, it, fl);
            return PendingIntent.getService(this, RQ_BASE + idx, it, fl);
        } catch (Throwable t) { return null; }
    }

    private void fireOne(int idx) {
        if (dung) return;                     /* tạm dừng toàn bộ: bỏ qua mọi mốc */
        if (idx < 0 || idx >= events.size()) return;
        Ev e = events.get(idx);
        if (e.fired) return;
        e.fired = true;
        String khoa = e.at + "|" + e.title;
        if (daDocRoi(e)) return;
        long bo = System.currentTimeMillis() - 6 * 3600000L;
        java.util.Iterator<java.util.Map.Entry<String, Long>> itr = daDoc.entrySet().iterator();
        while (itr.hasNext()) { java.util.Map.Entry<String, Long> en = itr.next(); if (en.getValue() < bo) { daDocCau.remove(en.getKey()); itr.remove(); } }
        daDoc.put(khoa, e.at); daDocCau.put(khoa, e.text);
        /* thẻ đã chạy hết giờ (xong) thì thôi hỏi gia hạn thẻ đó
           (log 22/12: Thể dục xong 18:17 mà nền vẫn hỏi gia hạn mỗi phút tới 18:42) */
        if (e.xong != null && e.xong.equals(hoiCho)) {
            hoiCho = null;
            if (hoiLap != null && h != null) h.removeCallbacks(hoiLap);
            MainActivity.log(this, "[" + gio() + "] NỀN   \"" + e.title + "\" đã chạy hết giờ — thôi hỏi");
        }
        /* app đang hiện thì lớp web đã đọc rồi — nền im để khỏi đọc hai lần */
        if (e.hoi != null) { batDauHoi(e); updateOngoing(); return; }
        /* chặn đọc lặp: cùng một "Tới giờ: X" đã đọc trong 10 phút qua thì không đọc lại
           (22/12 12:26–12:31: thẻ trễ có giờ bắt đầu trôi theo phút, mỗi phút một mốc mới) */
        if (e.title != null && e.title.startsWith("Tới giờ:")) {
            Long truoc = daDocTieuDe.get(e.title);
            long bay = System.currentTimeMillis();
            if (truoc != null && bay - truoc < 10 * 60000L) {
                MainActivity.log(this, "[" + gio() + "] NỀN   Bỏ qua \"" + e.title + "\" — đã đọc lúc " + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(new java.util.Date(truoc)));
                return;
            }
            daDocTieuDe.put(e.title, bay);
        }
        /* 22/12 07:00: app ẩn, máy tắt màn hình -> máy chặn mạng của app nền; Edge lỗi ngay
           ("speech.platform.bing.com" = không phân giải được tên máy chủ), câu nhắc phải chờ rồi mới
           chuyển giọng máy, và nhật ký ghi "đọc: CÓ" dù không biết có đọc thật không.
           Nay: lúc báo giờ ở nền KHÔNG chờ mạng — có tiếng Edge tải sẵn thì phát, chưa có thì đọc giọng máy NGAY. */
        boolean doc = false; String cach = "";
        if (!appOnTop) {
            byte[] san = "edge".equals(engine()) ? EdgeTts.daCo(e.text, edgeVoice(), rate) : null;
            if (san != null && Speaker.playMp3(this, san, vol, e.text)) { doc = true; cach = "Edge (tải sẵn)"; }
            else {
                doc = Speaker.say(e.text, vol, rate, voice);
                cach = "edge".equals(engine()) ? "giọng máy (Edge chưa tải sẵn câu này)" : "giọng máy";
            }
        }
        if (!doc && !appOnTop && h != null) {                 /* bộ đọc chưa sẵn sàng: thử lại vài lần */
            final String tx = e.text;
            for (int k = 1; k <= 3; k++) h.postDelayed(new Runnable() {
                @Override public void run() { if (!appOnTop && !Speaker.vuaDoc(tx)) Speaker.say(tx, vol, rate, voice); }   /* đã đọc được rồi thì thôi, không đọc lại */
            }, k * 1500L);
        }
        MainActivity.log(this, "[" + gio() + "] NỀN   Tới mốc \"" + e.title + "\" · đọc: "
                + (appOnTop ? "KHÔNG (app đang mở, lớp web đọc)"
                            : (doc ? "giao cho " + cach : "KHÔNG (bộ đọc chưa sẵn sàng, thử lại sau 1,5 giây)"))
                + " · loa báo thức " + Speaker.alarmVolPct() + "%" + (e.wake ? " · " + tinhTrangMay() : ""));
        /* LƯỚI AN TOÀN (24/12 "chỉ báo chữ mà không có âm thanh"): nền nhường app đọc mà 25 giây sau vẫn chưa
           có câu nào được đọc (app treo / bị máy cho ngủ / báo sai đang mở) -> nền tự đọc. */
        if (appOnTop && h != null && e.text != null) {
            final String tx2 = e.text; final long luc = System.currentTimeMillis(); final String td = e.title;
            h.postDelayed(new Runnable() { @Override public void run() {
                if (dung || Speaker.docTuLuc() >= luc || Speaker.dangDoc() || Speaker.vuaDoc(tx2)) return;
                byte[] san = "edge".equals(engine()) ? EdgeTts.daCo(tx2, edgeVoice(), rate) : null;
                boolean ok = (san != null && Speaker.playMp3(QuestService.this, san, vol, tx2)) || Speaker.say(tx2, vol, rate, voice);
                MainActivity.log(QuestService.this, "[" + gio() + "] NỀN   \"" + td + "\": app báo đang mở mà 25 giây chưa đọc → nền đọc thay" + (ok ? "" : " (bộ đọc chưa sẵn sàng)"));
            }}, 25000L);
        }
        alert(e.title == null ? "Nhịp Ngày" : e.title, e.text, e.wake);
        /* thông báo toàn màn hình có thể bị máy chặn (Android 14+ / Không làm phiền / Xiaomi):
           màn hình đang TẮT thì tự mở app — app có cờ bật màn hình — để màn hình sáng lên */
        if (e.wake && !appOnTop && !manHinhBat()) moApp();
        updateOngoing();
    }

    /** Hỏi gia hạn: bật màn hình, mở app đè lên app khác, đọc câu hỏi; lặp mỗi phút tới khi anh chọn. */
    private void batDauHoi(Ev e) {
        hoiCho = e.hoi; hoiTitle = e.title == null ? "Nhịp Ngày" : e.title; hoiText = e.text == null ? "" : e.text;
        MainActivity.log(this, "[" + gio() + "] NỀN   " + hoiTitle + " · đọc câu hỏi hết giờ (đúng các nút trên hộp), nhắc mỗi phút tới khi anh chọn");
        if (hoiLap != null && h != null) h.removeCallbacks(hoiLap);
        hoiLap = new Runnable() { @Override public void run() {
            if (hoiCho == null || dung) return;
            /* đang đọc câu khác (Lời Pháp, tới giờ…) thì chờ đọc xong mới hỏi — trước đây câu hỏi cắt ngang
               (log 22/12 17:52:00 Lời Pháp đoạn 28 bị cắt sau 1 giây, 18:22:00 "Tới giờ Quán Sáng 1h" sau 4 giây) */
            if (!appOnTop && Speaker.dangDoc()) { if (h != null) h.postDelayed(this, 5000L); return; }
            if (!appOnTop) {
                moApp();
                alert(hoiTitle, hoiText, true);
                byte[] san = "edge".equals(engine()) ? EdgeTts.daCo(hoiText, edgeVoice(), rate) : null;
                if (san == null || !Speaker.playMp3(QuestService.this, san, vol, hoiText)) Speaker.say(hoiText, vol, rate, voice);
            }
            if (h != null) h.postDelayed(this, 60000L);
        } };
        if (h != null) h.post(hoiLap);
    }

    private boolean manHinhBat() {
        try { PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE); return pm != null && pm.isInteractive(); }
        catch (Throwable t) { return true; }
    }
    /** Tình trạng máy lúc báo giờ — để biết vì sao màn hình không sáng / không nghe tiếng. */
    private String tinhTrangMay() {
        StringBuilder sb = new StringBuilder();
        sb.append("màn hình ").append(manHinhBat() ? "BẬT" : "TẮT");
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                int f = nm.getCurrentInterruptionFilter();
                sb.append(" · Không làm phiền ").append(f == NotificationManager.INTERRUPTION_FILTER_ALL ? "TẮT" : "BẬT (" + f + ")");
                if (Build.VERSION.SDK_INT >= 34) sb.append(" · thông báo toàn màn hình ").append(nm.canUseFullScreenIntent() ? "được phép" : "BỊ CHẶN");
            }
        } catch (Throwable ignored) { }
        try { sb.append(" · hiện đè app khác ").append(android.provider.Settings.canDrawOverlays(this) ? "được phép" : "CHƯA cho"); } catch (Throwable ignored) { }
        return sb.toString();
    }

    /** Mở app lên trên cùng (cần quyền "hiện đè lên app khác"; không có thì dựa vào thông báo toàn màn hình). */
    private void moApp() {
        try {
            Intent a = new Intent(this, MainActivity.class);
            a.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(a);
        } catch (Throwable t) {
            MainActivity.log(this, "[" + gio() + "] NỀN   Không mở được app đè lên (" + t.getClass().getSimpleName() + ") — dùng thông báo toàn màn hình");
        }
    }

    private static String gio() {
        return new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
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
        if (dung) tx = "⏸ Đang tạm dừng toàn bộ — bấm Tiếp tục tất cả trong app";
        else if (next == Long.MAX_VALUE) tx = "Không có mốc nào sắp tới";
        else {
            long s = Math.max(0, (next - System.currentTimeMillis()) / 1000);
            tx = "Mốc kế tiếp sau " + (s / 60) + " phút " + (s % 60) + " giây";
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(ID_FG, buildOngoing(tx));
        } catch (Throwable ignored) { }
    }

    private void alert(String title, String body, boolean wake) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationCompat.Builder b = new NotificationCompat.Builder(this, CH_ALERT)
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                    .setAutoCancel(true)
                    .setContentIntent(open());
            /* setFullScreenIntent bat sang man hinh va bung app len. Truoc day MOI moc deu dung no,
               nen Loi Phap va bao nghi cung lam sang man. Nay chi moc sang the moi moi dung. */
            if (wake) b.setPriority(NotificationCompat.PRIORITY_HIGH)
                       .setCategory(NotificationCompat.CATEGORY_ALARM)
                       .setFullScreenIntent(open(), true);
            else      b.setPriority(NotificationCompat.PRIORITY_DEFAULT)
                       .setCategory(NotificationCompat.CATEGORY_REMINDER);
            if (nm != null) nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
        } catch (Throwable ignored) { }
    }

    @Override public void onDestroy() {
        MainActivity.log(this, "[" + gio() + "] NỀN   Dịch vụ nhắc việc BỊ DỪNG (máy thu hồi hoặc bị tắt)");
        if (h != null) { h.removeCallbacksAndMessages(null); h = null; }
        try { if (lock != null && lock.isHeld()) lock.release(); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent it) { return null; }
}
