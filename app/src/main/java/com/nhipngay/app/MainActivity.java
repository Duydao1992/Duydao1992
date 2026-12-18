package com.nhipngay.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private WebView web;
    private static final String CH = "nhipngay";
    private static final long MAX_LOG = 512 * 1024;   // 512 KB thì xoay vòng

    private File logFile() {
        File dir = getExternalFilesDir(null);
        if (dir == null) dir = getFilesDir();
        return new File(dir, "nhatky-nhipngay.txt");
    }

    private synchronized void writeLog(String line) {
        try {
            File f = logFile();
            if (f.exists() && f.length() > MAX_LOG) {
                RandomAccessFile raf = new RandomAccessFile(f, "rw");
                raf.setLength(0);
                raf.close();
            }
            FileOutputStream out = new FileOutputStream(f, true);
            out.write((line + "\n").getBytes(Charset.forName("UTF-8")));
            out.close();
        } catch (Throwable ignored) { }
    }

    /** Cầu nối cho trang web trong WebView: window.NhipNgay */
    public class Bridge {
        @JavascriptInterface public void append(String line) { writeLog(line); }

        @JavascriptInterface public String path() { return logFile().getAbsolutePath(); }

        @JavascriptInterface public void clear() {
            try { new FileOutputStream(logFile(), false).close(); } catch (Throwable ignored) { }
        }

        @JavascriptInterface public String save(String text) {
            try {
                File dir = getExternalFilesDir(null);
                if (dir == null) dir = getFilesDir();
                String name = "nhatky-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt";
                File f = new File(dir, name);
                FileOutputStream out = new FileOutputStream(f);
                out.write(text.getBytes(Charset.forName("UTF-8")));
                out.close();
                return f.getAbsolutePath();
            } catch (Throwable t) {
                return "Lỗi: " + t.getMessage();
            }
        }

        @JavascriptInterface public void notify(String title, String body) {
            try {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                Intent it = new Intent(MainActivity.this, MainActivity.class);
                it.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                int fl = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) fl |= PendingIntent.FLAG_IMMUTABLE;
                PendingIntent pi = PendingIntent.getActivity(MainActivity.this, 0, it, fl);
                NotificationCompat.Builder b = new NotificationCompat.Builder(MainActivity.this, CH)
                        .setSmallIcon(android.R.drawable.ic_popup_reminder)
                        .setContentTitle(title)
                        .setContentText(body)
                        .setAutoCancel(true)
                        .setContentIntent(pi)
                        .setPriority(NotificationCompat.PRIORITY_HIGH);
                nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
            } catch (Throwable t) {
                writeLog("[notify] loi: " + t);
            }
        }

        @JavascriptInterface public void keepAwake(final boolean on) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
            });
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);

        // Mọi lỗi không bắt được của app cũng ghi vào cùng file nhật ký
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                writeLog("[" + new Date() + "] CRASH  " + sw.toString());
                if (prev != null) prev.uncaughtException(t, e);
            }
        });

        createChannel();
        askNotifyPermission();

        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(false);   // để giọng đọc tự phát
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        web.setWebViewClient(new WebViewClient());
        web.setBackgroundColor(0xFF0D1016);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(new Bridge(), "NhipNgay");
        web.loadUrl("file:///android_asset/index.html");

        writeLog("[" + new Date() + "] INFO   Mo app, Android " + Build.VERSION.RELEASE + " / " + Build.MODEL);

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (web.canGoBack()) web.goBack();
                else { setEnabled(false); getOnBackPressedDispatcher().onBackPressed(); }
            }
        });
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel c = new NotificationChannel(CH, "Nhắc việc", NotificationManager.IMPORTANCE_HIGH);
            c.setDescription("Thông báo khi tới giờ công việc, thói quen");
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(c);
        }
    }

    private void askNotifyPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
