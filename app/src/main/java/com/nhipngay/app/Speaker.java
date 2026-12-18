package com.nhipngay.app;

import android.content.Context;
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

    public static synchronized void init(Context ctx) {
        if (tts != null) return;
        final Context app = ctx.getApplicationContext();
        tts = new TextToSpeech(app, new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                ready = (status == TextToSpeech.SUCCESS);
                if (ready) {
                    try { tts.setLanguage(new Locale("vi", "VN")); } catch (Throwable ignored) { }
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
            Bundle b = new Bundle();
            b.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, Math.max(0f, Math.min(1f, vol)));
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, b, "nhipngay");
            return true;
        } catch (Throwable t) {
            return false;
        }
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
