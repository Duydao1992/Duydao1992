package com.nhipngay.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.util.Base64;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private WebView web;
    private static final long MAX_LOG = 512 * 1024;
    private ValueCallback<Uri[]> filePick;
    private ActivityResultLauncher<Intent> picker;
    private ActivityResultLauncher<Intent> creator;
    private byte[] pendingBytes;

    /* ---------------- nhật ký ---------------- */
    private File logFile() { return logFile(this); }
    /** Dùng chung cho Service: ghi cùng một file nhật ký. */
    static File logFile(Context c) {
        File dir = c.getExternalFilesDir(null);
        if (dir == null) dir = c.getFilesDir();
        return new File(dir, "nhatky-nhipngay.txt");
    }
    static synchronized void log(Context c, String line) {
        try {
            File f = logFile(c);
            /* quá 512 KB: GIỮ 256 KB mới nhất (trước đây xoá trắng cả file, mất hết nhật ký) */
            if (f.exists() && f.length() > MAX_LOG) {
                long giu = MAX_LOG / 2;
                byte[] b = new byte[(int) giu];
                RandomAccessFile ra = new RandomAccessFile(f, "r");
                ra.seek(f.length() - giu); ra.readFully(b); ra.close();
                int nl = 0; while (nl < b.length && b[nl] != '\n') nl++;
                FileOutputStream w = new FileOutputStream(f, false);
                if (nl + 1 < b.length) w.write(b, nl + 1, b.length - nl - 1);
                w.close();
            }
            FileOutputStream out = new FileOutputStream(f, true);
            out.write((line + "\n").getBytes(Charset.forName("UTF-8")));
            out.close();
        } catch (Throwable ignored) { }
    }

    private void writeLog(String line) { log(this, line); }   /* một chỗ ghi duy nhất, một khoá */

    private File writeTo(String name, String text) throws Exception {
        File dir = getExternalFilesDir(null);
        if (dir == null) dir = getFilesDir();
        File f = new File(dir, name);
        FileOutputStream out = new FileOutputStream(f);
        out.write(text.getBytes(Charset.forName("UTF-8")));
        out.close();
        return f;
    }

    /* ---------------- cầu nối JS: window.NhipNgay ---------------- */
    public class Bridge {
        @JavascriptInterface public void append(String line) { writeLog(line); }
        @JavascriptInterface public String path() { return logFile().getAbsolutePath(); }
        /** Nhật ký do DỊCH VỤ NỀN ghi — phần web không thấy, phải đọc từ file ra. */
        @JavascriptInterface public String readLog() {
            try {
                File f = logFile();
                if (!f.exists()) return "";
                byte[] all = new byte[(int) Math.min(f.length(), 200000L)];
                java.io.RandomAccessFile ra = new java.io.RandomAccessFile(f, "r");
                ra.seek(Math.max(0, f.length() - all.length));
                ra.readFully(all); ra.close();
                StringBuilder sb = new StringBuilder();
                for (String ln : new String(all, Charset.forName("UTF-8")).split("\n"))
                    if (ln.contains("NỀN")) sb.append(ln).append("\n");
                return sb.toString();
            } catch (Throwable t) { return ""; }
        }
        /** Doc TOAN BO duoi file nhat ky, khong loc. File native moi la ban luu ben vung. */
        @JavascriptInterface public String readLogAll() {
            try {
                File f = logFile();
                if (!f.exists()) return "";
                byte[] all = new byte[(int) Math.min(f.length(), 400000L)];
                java.io.RandomAccessFile ra = new java.io.RandomAccessFile(f, "r");
                ra.seek(Math.max(0, f.length() - all.length));
                ra.readFully(all); ra.close();
                return new String(all, Charset.forName("UTF-8"));
            } catch (Throwable t) { return ""; }
        }
        /** Chep thang file nhat ky ra file moi, KHONG day chuoi lon qua cau noi JS
         *  (day ca chuoi qua cau noi la cho bi cat cut truoc day). */
        @JavascriptInterface public String saveLogCopy(String header) {
            try {
                File src = logFile();
                String n = "nhatky-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt";
                File dir = getExternalFilesDir(null);
                if (dir == null) dir = getFilesDir();
                File out = new File(dir, n);
                FileOutputStream os = new FileOutputStream(out);
                if (header != null) os.write(header.getBytes(Charset.forName("UTF-8")));
                if (src.exists()) {
                    java.io.FileInputStream is = new java.io.FileInputStream(src);
                    byte[] buf = new byte[8192]; int k;
                    while ((k = is.read(buf)) > 0) os.write(buf, 0, k);
                    is.close();
                }
                os.close();
                return out.getAbsolutePath();
            } catch (Throwable t) { return "Lỗi: " + t.getMessage(); }
        }
        /** Tạm dừng toàn bộ (khẩn cấp): im mọi tiếng đọc ngay, báo dịch vụ nền im theo, nhớ qua lần tắt app. */
        @JavascriptInterface public void dungHet(boolean on) {
            Speaker.datIm(on);
            try { getSharedPreferences("nhipngay_voice", MODE_PRIVATE).edit().putBoolean("dungHet", on).apply(); } catch (Throwable ignored) { }
            writeLog("[" + new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "] INFO   " + (on ? "⏸ Tạm dừng toàn bộ — tắt mọi tiếng đọc" : "▶ Tiếp tục tất cả"));
            if (!nenBat) return;
            try {
                Intent it = new Intent(MainActivity.this, QuestService.class);
                it.setAction(QuestService.ACT_DUNG);
                it.putExtra("on", on);
                startService(it);
            } catch (Throwable t) { writeLog("[dungHet] loi: " + t); }
        }
        /** Lưu nhật ký: anh CHỌN chỗ lưu (ACTION_CREATE_DOCUMENT); nội dung lấy thẳng từ file đầy đủ ở phía
            Java, không đẩy chuỗi dài qua cầu nối (chuỗi dài qua cầu nối / bộ nhớ tạm là chỗ dễ bị cắt cụt). */
        @JavascriptInterface public String saveLogAs(String header) {
            try {
                File src = logFile();
                java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                if (header != null) b.write(header.getBytes(Charset.forName("UTF-8")));
                if (src.exists()) {
                    java.io.FileInputStream is = new java.io.FileInputStream(src);
                    byte[] buf = new byte[8192]; int k;
                    while ((k = is.read(buf)) > 0) b.write(buf, 0, k);
                    is.close();
                }
                pendingBytes = b.toByteArray();
                String n = "nhatky-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date()) + ".txt";
                launchCreate(n, "text/plain");
                return "OK " + pendingBytes.length;
            } catch (Throwable t) { return "Lỗi: " + t.getMessage(); }
        }
        /** Chép nhật ký vào bộ nhớ tạm bằng ClipboardManager của Android (navigator.clipboard không chạy trong
            WebView). Bộ nhớ tạm có giới hạn, nên chép phần MỚI NHẤT tối đa 250 KB và báo rõ nếu đã bỏ phần cũ. */
        @JavascriptInterface public String copyLog(String header) {
            try {
                File src = logFile();
                long len = src.exists() ? src.length() : 0, giu = Math.min(len, 250 * 1024);
                byte[] b = new byte[(int) giu];
                if (giu > 0) { RandomAccessFile ra = new RandomAccessFile(src, "r"); ra.seek(len - giu); ra.readFully(b); ra.close(); }
                String body = new String(b, Charset.forName("UTF-8"));
                if (len > giu) { int nl = body.indexOf('\n'); if (nl >= 0) body = body.substring(nl + 1); }
                final String txt = (header == null ? "" : header) + (len > giu ? "(… bỏ phần cũ, chỉ chép phần mới nhất …)\n" : "") + body;
                final int dong = txt.split("\n", -1).length;
                runOnUiThread(new Runnable() { @Override public void run() {
                    try {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Nhật ký Nhịp Ngày", txt));
                    } catch (Throwable t) { writeLog("[copyLog] loi: " + t); }
                } });
                return "OK " + dong + " dòng" + (len > giu ? " (phần mới nhất; muốn đủ hết thì bấm Lưu file)" : "");
            } catch (Throwable t) { return "Lỗi: " + t.getMessage(); }
        }
        @JavascriptInterface public void clear() {
            try { new FileOutputStream(logFile(), false).close(); } catch (Throwable ignored) { }
        }
        @JavascriptInterface public String save(String text) {
            try {
                String n = "nhatky-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt";
                return writeTo(n, text).getAbsolutePath();
            } catch (Throwable t) { return "Lỗi: " + t.getMessage(); }
        }
        /** Lưu có cho chọn chỗ lưu (Storage Access Framework). */
        @JavascriptInterface public void saveAs(String text, String name, String mime) {
            pendingBytes = text.getBytes(Charset.forName("UTF-8"));
            launchCreate(name, mime == null ? "text/plain" : mime);
        }
        /** Lưu ảnh PNG, có cho chọn chỗ lưu. */
        @JavascriptInterface public void savePng(String b64, String name) {
            try { pendingBytes = Base64.decode(b64, Base64.DEFAULT); }
            catch (Throwable t) { writeLog("[png] decode loi: " + t); return; }
            launchCreate(name, "image/png");
        }
        /** Lưu ảnh PNG tự động cuối tuần, không hỏi, vào thư mục của app. */
        @JavascriptInterface public String savePngAuto(String b64, String name) {
            try {
                File dir = getExternalFilesDir(null);
                if (dir == null) dir = getFilesDir();
                File sub = new File(dir, "theo-doi-tuan");
                if (!sub.exists()) sub.mkdirs();
                File f = new File(sub, name);
                FileOutputStream out = new FileOutputStream(f);
                out.write(Base64.decode(b64, Base64.DEFAULT));
                out.close();
                return f.getAbsolutePath();
            } catch (Throwable t) { return "Lỗi: " + t.getMessage(); }
        }
        /** Xoay ngang để đọc đủ tên nhiệm vụ trong bảng theo dõi. */
        @JavascriptInterface public void rotate(final boolean landscape) {
            runOnUiThread(new Runnable() { @Override public void run() {
                setRequestedOrientation(landscape
                        ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            }});
        }

        @JavascriptInterface public String backup(String text, String name) {
            try { return writeTo(name, text).getAbsolutePath(); }
            catch (Throwable t) { return "Lỗi: " + t.getMessage(); }
        }
        @JavascriptInterface public void share(final String text, final String name) {
            runOnUiThread(new Runnable() { @Override public void run() {
                try {
                    File f = writeTo(name, text);
                    Uri u = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".files", f);
                    Intent it = new Intent(Intent.ACTION_SEND);
                    it.setType("application/json");
                    it.putExtra(Intent.EXTRA_STREAM, u);
                    it.putExtra(Intent.EXTRA_SUBJECT, name);
                    it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(it, "Gửi bản sao lưu"));
                } catch (Throwable t) { writeLog("[share] loi: " + t); }
            }});
        }

        @JavascriptInterface public boolean speak(String text, double vol, double rate, String voice) {
            ttsVol = (float) vol; ttsRate = (float) rate; ttsVoice = voice == null ? "" : voice;
            return Speaker.say(text, (float) vol, (float) rate, voice);
        }
        @JavascriptInterface public String voices() { return Speaker.voicesJson(); }
        /** Giọng Edge đọc từ phía Java (WebView không còn kết nối được tới máy chủ Edge).
            Xong gọi lại JS: edgeKetQua(id, ok, loi). Không tự chuyển giọng máy — để JS quyết. */
        @JavascriptInterface public boolean edgeSpeak(final String id, String text, String voice, double rate, double vol) {
            /* lớp web chờ tối đa 10 giây; quá 9 giây thì bên này thôi phát để khỏi chồng lên giọng máy */
            Speaker.sayEdge(MainActivity.this, text, voice, (float) vol, (float) rate, ttsVoice, false, 8000,
                System.currentTimeMillis() + 9000L, new Speaker.KetQua() { @Override public void xong(final boolean ok, final String loi) {
                    runOnUiThread(new Runnable() { @Override public void run() {
                        try {
                            web.evaluateJavascript("window.edgeKetQua&&edgeKetQua(" + q(id) + "," + ok + "," + q(loi) + ")", null);
                        } catch (Throwable ignored) { }
                    } });
                } });
            return true;
        }
        @JavascriptInterface public void edgeReset() { Speaker.edgeThuLai(); }
        @JavascriptInterface public void daTraLoi(String id) {
            Intent it = new Intent(MainActivity.this, QuestService.class);
            it.setAction(QuestService.ACT_TRA_LOI);
            it.putExtra("id", id);
            startSvc(it);
        }
        @JavascriptInterface public void askFsi() {
            runOnUiThread(new Runnable() { @Override public void run() {
                try {
                    if (Build.VERSION.SDK_INT >= 34)
                        startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                Uri.parse("package:" + getPackageName())));
                    else startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName())));
                } catch (Throwable t) {
                    try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName()))); } catch (Throwable ignored) { }
                }
            } });
        }
        @JavascriptInterface public void askOverlay() {
            runOnUiThread(new Runnable() { @Override public void run() {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName())));
                } catch (Throwable t) {
                    try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName()))); } catch (Throwable ignored) { }
                }
            } });
        }
        @JavascriptInterface public void voiceCfg(String engine, String edgeVoice) {
            getSharedPreferences("nhipngay_voice", MODE_PRIVATE).edit()
                .putString("engine", engine == null ? "device" : engine)
                .putString("edgeVoice", edgeVoice == null || edgeVoice.isEmpty() ? "vi-VN-HoaiMyNeural" : edgeVoice)
                .apply();
        }
        @JavascriptInterface public int alarmVol() { return Speaker.alarmVolPct(); }
        @JavascriptInterface public void openSound() {
            runOnUiThread(new Runnable() { @Override public void run() {
                try { startActivity(new Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)); }
                catch (Throwable ignored) { }
            } });
        }

        @JavascriptInterface public void notify(String title, String body) {
            /* TRUOC DAY: gui thong bao bang cach thay CA lich nen bang 1 moc "ngay bay gio".
               Hau qua: (1) huy het bao thuc he thong ("Nhan 1 moc · dat 0 bao thuc"),
               (2) nen doc to phan than thong bao ("07:00 · 285 phut") = doc sai va doc trung.
               Nay chi dang thong bao, khong doc, khong dung toi lich nen. */
            Intent it = new Intent(MainActivity.this, QuestService.class);
            it.setAction(QuestService.ACT_NOTE);
            it.putExtra("ntitle", title);
            it.putExtra("nbody", body);
            startSvc(it);
        }

        @JavascriptInterface public void plan2(String eventsJson, String title, boolean bg,
                                               double vol, double rate, String voice) {
            plan2(eventsJson, title, bg, vol, rate, voice, false);
        }

        @JavascriptInterface public void plan2(String eventsJson, String title, boolean bg,
                                               double vol, double rate, String voice, boolean appVisible) {
            ttsVol = (float) (vol >= 0 && vol <= 1 ? vol : 0.9);   /* 0% là 0%, không đổi thành 90% (23/12) */
            ttsRate = (float) (rate > 0 ? rate : 1);
            ttsVoice = voice == null ? "" : voice;
            /* 24/12: "app có đang hiện không" lấy theo vòng đời màn hình (onStart/onStop), KHÔNG theo lớp web.
               Lớp web báo trễ / sai (vd vừa ẩn mà lần gửi lịch cuối vẫn ghi "đang hiện") thì nền tưởng app đang mở,
               không đọc, còn app đang ẩn cũng không đọc -> chỉ còn thông báo chữ, mất tiếng. */
            if (appVisible != hienThat) {
                long bay = System.currentTimeMillis();
                if (bay - lechGhiLuc > 600000L) { lechGhiLuc = bay; log(MainActivity.this, "[" + new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "] INFO   Lớp web báo app " + (appVisible ? "đang hiện" : "đang ẩn") + " nhưng màn hình thật " + (hienThat ? "đang hiện" : "đang ẩn") + " → theo màn hình thật"); }
            }
            appOnTop = hienThat;
            plan(eventsJson, title, bg);
        }

        @JavascriptInterface public void plan(String eventsJson, String title, boolean bg) {
            Intent it = new Intent(MainActivity.this, QuestService.class);
            nenBat = bg;
            if (!bg) { stopService(it); return; }
            it.putExtra("events", eventsJson);
            it.putExtra("title", title == null ? "" : title);
            it.putExtra("vol", ttsVol); it.putExtra("rate", ttsRate); it.putExtra("voice", ttsVoice);
            it.putExtra("vis", appOnTop);     /* app đang hiện -> nền không đọc, tránh đọc 2 lần */
            startSvc(it);
        }

        /* App khoa doc. Rieng tab Theo doi tuan duoc xoay ngang de xem bang rong. */
        @JavascriptInterface public void orient(final boolean doc) {
            runOnUiThread(new Runnable() { @Override public void run() {
                try { setRequestedOrientation(doc
                        ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        : ActivityInfo.SCREEN_ORIENTATION_FULL_USER); }
                catch (Throwable t) { writeLog("[orient] loi: " + t); }
            }});
        }

        @JavascriptInterface public void keepAwake(final boolean on) {
            runOnUiThread(new Runnable() { @Override public void run() {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }});
        }

        @JavascriptInterface public void lock() {
            runOnUiThread(new Runnable() { @Override public void run() {
                try { startLockTask(); } catch (Throwable t) { writeLog("[lock] loi: " + t); }
            }});
        }
        @JavascriptInterface public void unlock() {
            runOnUiThread(new Runnable() { @Override public void run() {
                try { stopLockTask(); } catch (Throwable t) { writeLog("[unlock] loi: " + t); }
            }});
        }
        /** KHOÁ THEO THỜI GIAN (24/12): ghim màn hình tới mốc denMs rồi TỰ mở. Hẹn giờ chạy ở phía Android,
            không phụ thuộc lớp web (lớp web có thể bị máy cho ngủ lúc tắt màn hình). Không có cách mở sớm trong app. */
        @JavascriptInterface public void lockFor(final double denMs) {
            runOnUiThread(new Runnable() { @Override public void run() { batKhoaHen((long) denMs, true); }});
        }
        /** App có đang bị ghim màn hình không (người dùng có thể tự gỡ bằng thao tác của hệ thống). */
        @JavascriptInterface public boolean dangGhim() { return dangGhimMan(); }

        @JavascriptInterface public void askNotify() {
            runOnUiThread(new Runnable() { @Override public void run() { askNotifyPermission(); }});
        }
        @JavascriptInterface public void askBattery() {
            runOnUiThread(new Runnable() { @Override public void run() {
                try {
                    PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                            && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                        Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    } else {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    }
                } catch (Throwable t) { writeLog("[battery] loi: " + t); }
            }});
        }
        @JavascriptInterface public void askAlarm() {
            runOnUiThread(new Runnable() { @Override public void run() {
                try {
                    if (Build.VERSION.SDK_INT >= 31) {
                        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
                        if (!am.canScheduleExactAlarms())
                            startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM));
                        else startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName())));
                    } else startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName())));
                } catch (Throwable t) { writeLog("[alarm] loi: " + t); }
            }});
        }
    }

    private void launchCreate(final String name, final String mime) {
        runOnUiThread(new Runnable() { @Override public void run() {
            try {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType(mime);
                i.putExtra(Intent.EXTRA_TITLE, name);
                creator.launch(i);
            } catch (Throwable t) { writeLog("[saveAs] loi: " + t); }
        }});
    }

    private boolean appOnTop = false;
    private volatile boolean hienThat = false;   /* theo onStart / onStop */
    private long lechGhiLuc = 0;
    private float ttsVol = 0.9f, ttsRate = 1f;
    private String ttsVoice = "";

    private static String q(String s) {
        if (s == null) s = "";
        return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + '"';
    }

    private void startSvc(Intent it) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(it);
            else startService(it);
        } catch (Throwable t) { writeLog("[service] loi: " + t); }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);

        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                writeLog("[" + new Date() + "] CRASH  " + sw);
                if (prev != null) prev.uncaughtException(t, e);
            }
        });

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }

        Speaker.init(this);
        askNotifyPermission();

        picker = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (filePick == null) return;
            Uri[] out = null;
            Intent data = result.getData();
            if (result.getResultCode() == RESULT_OK && data != null && data.getData() != null)
                out = new Uri[]{data.getData()};
            filePick.onReceiveValue(out);
            filePick = null;
        });

        creator = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), res -> {
            byte[] data = pendingBytes; pendingBytes = null;
            if (res.getResultCode() != RESULT_OK || res.getData() == null || data == null) return;
            try {
                OutputStream os = getContentResolver().openOutputStream(res.getData().getData());
                os.write(data); os.flush(); os.close();
                writeLog("[" + new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "] INFO   Đã lưu file theo nơi anh chọn (" + data.length + " byte)");
            } catch (Throwable t) { writeLog("[saveAs] ghi loi: " + t); }
        });

        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (filePick != null) filePick.onReceiveValue(null);
                filePick = cb;
                try {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    picker.launch(Intent.createChooser(i, "Chọn file sao lưu"));
                    return true;
                } catch (ActivityNotFoundException e) {
                    filePick = null;
                    return false;
                }
            }
        });
        web.setBackgroundColor(0xFF0D1016);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(new Bridge(), "NhipNgay");
        web.loadUrl("file:///android_asset/index.html");

        writeLog("[" + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new Date())
                + "] INFO   Mo app ngay " + new java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.US).format(new Date())
                + ", Android " + Build.VERSION.RELEASE + " / " + Build.MODEL);

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (web.canGoBack()) web.goBack();
                else { setEnabled(false); getOnBackPressedDispatcher().onBackPressed(); }
            }
        });
    }

    private void askNotifyPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    /* Báo cho dịch vụ nền NGAY lúc app hiện / ẩn. Trước đây nền chỉ biết qua lần gửi lịch kế tiếp (tới 20 giây):
       app vừa mở mà nền tưởng còn ẩn -> nền và app cùng đọc 1 câu; app vừa ẩn mà nền tưởng còn mở -> không ai đọc. */
    private volatile boolean nenBat = false;
    private void baoHienAn(boolean hien) {
        appOnTop = hien; hienThat = hien;
        if (!nenBat) return;
        try {
            Intent it = new Intent(this, QuestService.class);
            it.setAction(QuestService.ACT_VIS);
            it.putExtra("vis", hien);
            startService(it);     /* dịch vụ nền đang chạy (tiền cảnh) nên gọi thẳng được, kể cả lúc app vừa ẩn */
        } catch (Throwable t) { writeLog("[vis] loi: " + t); }
    }
    @Override protected void onStart() { super.onStart(); baoHienAn(true); kiemKhoaHen(); }

    private final android.os.Handler hKhoa = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable moKhoaHen = new Runnable() { @Override public void run() { kiemKhoaHen(); } };
    private boolean dangGhimMan() {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (Build.VERSION.SDK_INT >= 23) return am.getLockTaskModeState() != android.app.ActivityManager.LOCK_TASK_MODE_NONE;
            return am.isInLockTaskMode();
        } catch (Throwable t) { return false; }
    }
    private void batKhoaHen(long den, boolean ghim) {
        getSharedPreferences("nhipngay_voice", MODE_PRIVATE).edit().putLong("khoaDen", den).apply();
        if (ghim && !dangGhimMan()) { try { startLockTask(); } catch (Throwable t) { writeLog("[lockFor] loi: " + t); } }
        hKhoa.removeCallbacks(moKhoaHen);
        long con = den - System.currentTimeMillis();
        hKhoa.postDelayed(moKhoaHen, Math.max(500L, Math.min(con, 60000L)));   /* kiểm lại tối đa mỗi phút */
        log(this, "[" + new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "] INFO   🔒 Khoá theo thời gian tới "
                + new SimpleDateFormat("HH:mm", Locale.US).format(new Date(den)));
    }
    /** Hết giờ thì bỏ ghim, xoá hẹn, báo lớp web; chưa hết thì hẹn kiểm lại. */
    private void kiemKhoaHen() {
        long den = getSharedPreferences("nhipngay_voice", MODE_PRIVATE).getLong("khoaDen", 0);
        if (den <= 0) return;
        long con = den - System.currentTimeMillis();
        if (con > 0) {
            hKhoa.removeCallbacks(moKhoaHen);
            hKhoa.postDelayed(moKhoaHen, Math.max(500L, Math.min(con, 60000L)));
            return;
        }
        getSharedPreferences("nhipngay_voice", MODE_PRIVATE).edit().remove("khoaDen").apply();
        try { if (dangGhimMan()) stopLockTask(); } catch (Throwable t) { writeLog("[moKhoaHen] loi: " + t); }
        log(this, "[" + new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "] INFO   🔓 Hết giờ khoá — đã tự mở");
        try { if (web != null) web.evaluateJavascript("window.khoaHetGio&&khoaHetGio()", null); } catch (Throwable ignored) { }
    }
    @Override protected void onStop() { baoHienAn(false); super.onStop(); }

    @Override protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
