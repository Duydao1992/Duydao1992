package com.nhipngay.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Bộ đọc tiếng Việt dùng chung cho cả Activity và Service. */
public class Speaker {
    private static TextToSpeech tts;
    private static boolean ready = false;
    private static String pending = null;
    private static float pVol = 0.9f, pRate = 1f;
    private static String pVoice = "";
    private static AudioManager am;
    private static Object focusReq;          /* AudioFocusRequest trên API 26+ */
    private static Context appCtx;
    private static String nhanCuoi = "";       /* câu vừa giao cho bộ đọc — để ghi nhật ký đọc xong/lỗi */
    private static void ghi(String s) {
        try { if (appCtx != null) MainActivity.log(appCtx, "[" + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date()) + "] ĐỌC   " + s); } catch (Throwable ignored) { }   /* cả lớp web lẫn nền đều qua đây: không ghi "NỀN" nữa */
    }

    public static synchronized void init(Context ctx) {
        if (tts != null) return;
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        try { am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE); } catch (Throwable ignored) { }
        tts = new TextToSpeech(app, new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                ready = (status == TextToSpeech.SUCCESS);
                if (ready) {
                    try { tts.setLanguage(new Locale("vi", "VN")); } catch (Throwable ignored) { }
                    /* Đọc qua LOA BÁO THỨC, không qua loa nhạc: to rõ, không bị âm lượng nhạc kéo nhỏ */
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            tts.setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_ALARM)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .setLegacyStreamType(AudioManager.STREAM_ALARM)
                                    .build());
                        }
                    } catch (Throwable ignored) { }
                    /* ghi lại bộ đọc CÓ đọc thật hay không (trước đây chỉ ghi "đọc: CÓ" lúc giao việc) */
                    try {
                        tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                            @Override public void onStart(String id) { if (id != null && id.startsWith("nen")) ghi("Giọng máy BẮT ĐẦU đọc: " + nhanCuoi); }
                            @Override public void onDone(String id) { if (id != null && id.startsWith("nen")) ghi("Giọng máy đọc XONG"); }
                            @Override public void onError(String id) { if (id != null && id.startsWith("nen")) ghi("Giọng máy LỖI khi đọc: " + nhanCuoi); }
                            @Override public void onError(String id, int code) { if (id != null && id.startsWith("nen")) ghi("Giọng máy LỖI " + code + " khi đọc: " + nhanCuoi); }
                        });
                    } catch (Throwable ignored) { }
                    ghi("Bộ đọc giọng máy đã sẵn sàng");
                    if (pending != null) { String p = pending; pending = null; say(p, pVol, pRate, pVoice); }
                } else {
                    ghi("Bộ đọc giọng máy KHÔNG khởi động được (mã " + status + ")");
                }
            }
        });
    }

    /* 22/12: "có lúc 2 giọng cùng đọc 1 lúc, cùng 1 câu". Mọi tiếng đọc (lớp web, dịch vụ nền, Edge, giọng máy)
       đều đi qua lớp này, nên chặn ở đây:
       - cùng MỘT câu đã bắt đầu đọc trong 20 giây qua thì không đọc lại (nền + web cùng đọc 1 mốc / câu hỏi gia hạn,
         nền thử đọc lại 3 lần, Edge trả tiếng trễ sau khi đã đọc bằng giọng máy);
       - câu mới bắt đầu thì câu cũ PHẢI dừng: trước đây giọng máy bắt đầu không dừng tiếng Edge đang phát -> 2 giọng chồng nhau. */
    static final long TRUNG_MS = 20000L;
    private static String cauVua = ""; private static long cauVuaLuc = 0;
    private static String chuan(String t) { return t == null ? "" : t.trim().replaceAll("\\s+", " "); }
    static synchronized boolean vuaDoc(String text) {
        return !cauVua.isEmpty() && cauVua.equals(chuan(text)) && System.currentTimeMillis() - cauVuaLuc < TRUNG_MS;
    }
    private static void ghiNhanDoc(String text) { cauVua = chuan(text); cauVuaLuc = System.currentTimeMillis(); docLuc = cauVuaLuc; }
    private static volatile long docLuc = 0;
    /** Lúc gần nhất có câu bắt đầu đọc (bất kể câu nào, ai đọc). */
    static long docTuLuc() { return docLuc; }
    private static void boQuaTrung(String cach, String text) {
        String n = text.length() > 60 ? text.substring(0, 60) + "…" : text;
        ghi("Bỏ qua (" + cach + "): câu này vừa bắt đầu đọc " + Math.round((System.currentTimeMillis() - cauVuaLuc) / 1000.0) + " giây trước — " + n);
    }
    /** Có tiếng đang phát (Edge hoặc giọng máy) không. */
    static synchronized boolean dangDoc() {
        try { if (mp != null && mp.isPlaying()) return true; } catch (Throwable ignored) { }
        try { if (tts != null && ready && tts.isSpeaking()) return true; } catch (Throwable ignored) { }
        return false;
    }
    /* TẠM DỪNG TOÀN BỘ (anh chốt 23/12): bật thì im hết — dừng câu đang đọc, không đọc câu nào nữa,
       dù câu đến từ lớp web, dịch vụ nền hay Edge trả tiếng trễ. */
    static volatile boolean im = false;
    public static synchronized void datIm(boolean on) {
        im = on;
        if (on) {
            pending = null;
            dungMp3();
            try { if (tts != null) tts.stop(); } catch (Throwable ignored) { }
        }
    }
    private static void dungMp3() {
        if (mp != null) { try { mp.stop(); } catch (Throwable ignored) { } try { mp.release(); } catch (Throwable ignored) { } mp = null; }
    }

    public static synchronized boolean say(String text, float vol, float rate, String voiceName) {
        if (text == null || text.trim().isEmpty()) return false;
        if (im) { ghi("Đang tạm dừng toàn bộ — không đọc"); return true; }
        if (vuaDoc(text)) { boQuaTrung("giọng máy", text); return true; }
        pVol = vol; pRate = rate; pVoice = voiceName == null ? "" : voiceName;
        if (tts == null) { pending = text; return false; }
        if (!ready) { pending = text; return false; }
        try {
            dungMp3();                               /* câu mới: dừng tiếng Edge đang phát (trước đây không dừng) */
            if (!pVoice.isEmpty()) {
                for (Voice v : tts.getVoices()) {
                    if (pVoice.equals(v.getName())) { tts.setVoice(v); break; }
                }
            }
            tts.setSpeechRate(rate <= 0 ? 1f : rate);
            grabFocus();
            Bundle b = new Bundle();
            b.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, Math.max(0.05f, Math.min(1f, vol)));
            b.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_ALARM);
            nhanCuoi = text.length() > 60 ? text.substring(0, 60) + "…" : text;
            int kq = tts.speak(text, TextToSpeech.QUEUE_FLUSH, b, "nen" + System.currentTimeMillis());
            if (kq == TextToSpeech.SUCCESS) ghiNhanDoc(text);
            return kq == TextToSpeech.SUCCESS;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------------- giọng Edge (MP3 từ EdgeTts)
    private static android.media.MediaPlayer mp;
    private static final java.util.concurrent.ExecutorService EDGE =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static int edgeLoiLienTiep = 0;
    private static long edgeTatToi = 0;           /* lỗi 2 lần liền: tạm dùng giọng máy 1 giờ */
    static volatile String edgeLoiCuoi = "";

    public interface KetQua { void xong(boolean edgeOk, String loi); }

    public static synchronized void edgeThuLai() { edgeLoiLienTiep = 0; edgeTatToi = 0; cauVua = ""; }   /* Nghe thử: cho đọc lại ngay */

    /** Phát MP3 qua LOA BÁO THỨC (giống giọng máy). */
    static synchronized boolean playMp3(Context ctx, byte[] mp3, float vol) { return playMp3(ctx, mp3, vol, null); }
    static synchronized boolean playMp3(Context ctx, byte[] mp3, float vol, String text) {
        if (im) { ghi("Đang tạm dừng toàn bộ — không phát Edge"); return true; }
        if (text != null && vuaDoc(text)) { boQuaTrung("Edge", text); return true; }
        try {
            java.io.File f = new java.io.File(ctx.getCacheDir(), "edge_" + System.nanoTime() + ".mp3");
            java.io.FileOutputStream o = new java.io.FileOutputStream(f);
            o.write(mp3); o.close();
            dungMp3();
            try { if (tts != null) tts.stop(); } catch (Throwable ignored) { }
            final android.media.MediaPlayer p = new android.media.MediaPlayer();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                p.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            } else {
                p.setAudioStreamType(AudioManager.STREAM_ALARM);
            }
            p.setDataSource(f.getAbsolutePath());
            float v = Math.max(0.05f, Math.min(1f, vol));
            p.setVolume(v, v);
            final java.io.File ff = f;
            final int dai = mp3.length;
            p.setOnCompletionListener(new android.media.MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(android.media.MediaPlayer m) {
                    try { ff.delete(); } catch (Throwable ignored) { }
                    ghi("Edge đọc XONG");
                }
            });
            p.setOnErrorListener(new android.media.MediaPlayer.OnErrorListener() {
                @Override public boolean onError(android.media.MediaPlayer m, int what, int extra) {
                    ghi("Edge LỖI khi phát (" + what + "/" + extra + ")"); return false;
                }
            });
            p.prepare();
            grabFocus();
            p.start();
            mp = p;
            if (text != null) ghiNhanDoc(text);
            ghi("Edge BẮT ĐẦU phát (" + (dai / 1024) + " KB, " + Math.round(p.getDuration() / 1000.0) + " giây)");
            return true;
        } catch (Throwable t) {
            edgeLoiCuoi = "Phát MP3 lỗi: " + t.getClass().getSimpleName();
            return false;
        }
    }

    /**
     * Đọc bằng Edge (chạy luồng riêng, chờ mạng tối đa timeoutMs). Không được thì:
     * - fallback=true: tự đọc bằng giọng máy (dùng cho dịch vụ nền);
     * - fallback=false: chỉ báo lại, để lớp web tự chuyển giọng máy.
     */
    public static void sayEdge(final Context ctx, final String text, final String edgeVoice,
                               final float vol, final float rate, final String devVoice,
                               final boolean fallback, final int timeoutMs, final KetQua kq) {
        sayEdge(ctx, text, edgeVoice, vol, rate, devVoice, fallback, timeoutMs, 0L, kq);
    }
    /** hanChot (ms, 0 = không hạn): quá giờ này mới có tiếng thì KHÔNG phát nữa. Lớp web chỉ chờ 10 giây rồi tự
        đọc bằng giọng máy; trước đây Edge (chờ hàng đợi + thử lại) có khi trả tiếng sau đó vẫn phát -> 2 giọng. */
    public static void sayEdge(final Context ctx, final String text, final String edgeVoice,
                               final float vol, final float rate, final String devVoice,
                               final boolean fallback, final int timeoutMs, final long hanChot, final KetQua kq) {
        synchronized (Speaker.class) {
            if (edgeTatToi > System.currentTimeMillis()) {
                String l = "Edge đang tạm tắt (lỗi gần nhất: " + edgeLoiCuoi + ")";
                if (fallback) say(text, vol, rate, devVoice);
                if (kq != null) kq.xong(false, l);
                return;
            }
        }
        EDGE.execute(new Runnable() { @Override public void run() {
            String loi = null;
            try {
                byte[] mp3 = EdgeTts.synth(text, edgeVoice, rate, timeoutMs);
                long tre = hanChot > 0 ? System.currentTimeMillis() - hanChot : 0;
                if (tre > 0) { loi = "Edge trả tiếng quá chậm (trễ " + tre + " ms) — không phát, để giọng máy đọc"; ghi(loi); }
                else if (!playMp3(ctx, mp3, vol, text)) loi = edgeLoiCuoi;
            } catch (Throwable t) {
                loi = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            }
            synchronized (Speaker.class) {
                if (loi == null) { edgeLoiLienTiep = 0; }
                else {
                    edgeLoiCuoi = loi;
                    if (++edgeLoiLienTiep >= 2) edgeTatToi = System.currentTimeMillis() + 3600000L;
                }
            }
            if (loi != null && fallback) say(text, vol, rate, devVoice);
            if (kq != null) kq.xong(loi == null, loi == null ? "" : loi);
        } });
    }

    /** Tải sẵn tiếng Edge cho câu sắp đọc (vào bộ đệm), để tới giờ đọc ngay không chờ mạng. */
    private static final java.util.concurrent.ExecutorService TAI =
            java.util.concurrent.Executors.newSingleThreadExecutor();   /* luồng riêng: tải sẵn không làm chậm câu đang cần đọc */
    public static void taiSan(final String text, final String edgeVoice, final float rate) {
        TAI.execute(new Runnable() { @Override public void run() {
            try { EdgeTts.synth(text, edgeVoice, rate, 8000); } catch (Throwable ignored) { }
        } });
    }

    /** Mượn quyền phát tiếng để nhạc đang nghe tự nhỏ lại trong lúc đọc. */
    private static void grabFocus() {
        if (am == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (focusReq == null) {
                    focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                            .setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_ALARM)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                            .build();
                }
                am.requestAudioFocus((AudioFocusRequest) focusReq);
            } else {
                am.requestAudioFocus(null, AudioManager.STREAM_ALARM,
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
            }
        } catch (Throwable ignored) { }
    }

    /** Mức âm lượng loa báo thức hiện tại của máy, 0..100, để app nhắc nếu đang để nhỏ. */
    public static synchronized int alarmVolPct() {
        try {
            if (am == null) return -1;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
            if (max <= 0) return -1;
            return Math.round(am.getStreamVolume(AudioManager.STREAM_ALARM) * 100f / max);
        } catch (Throwable t) { return -1; }
    }

    /** Danh sách giọng tiếng Việt máy đang có (để người dùng chọn giọng Nam nếu đã cài). */
    public static synchronized String voicesJson() {
        List<String> out = new ArrayList<>();
        try {
            if (tts != null && ready) {
                for (Voice v : tts.getVoices()) {
                    String lang = v.getLocale() == null ? "" : v.getLocale().getLanguage();
                    if ("vi".equalsIgnoreCase(lang)) out.add(v.getName());
                }
            }
        } catch (Throwable ignored) { }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < out.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(out.get(i).replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        return sb.append(']').toString();
    }
}
