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

    public static synchronized void init(Context ctx) {
        if (tts != null) return;
        final Context app = ctx.getApplicationContext();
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
                    if (pending != null) { String p = pending; pending = null; say(p, pVol, pRate, pVoice); }
                }
            }
        });
    }

    public static synchronized boolean say(String text, float vol, float rate, String voiceName) {
        if (text == null || text.trim().isEmpty()) return false;
        pVol = vol; pRate = rate; pVoice = voiceName == null ? "" : voiceName;
        if (tts == null) { pending = text; return false; }
        if (!ready) { pending = text; return false; }
        try {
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
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, b, "nhipngay");
            return true;
        } catch (Throwable t) {
            return false;
        }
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
