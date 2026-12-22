package com.nhipngay.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Giọng Edge (HoaiMy/NamMinh) gọi từ phía Java.
 *
 * Vì sao không gọi từ WebView nữa: máy chủ Edge nay đòi các header (Origin của Edge,
 * User-Agent Edge, cookie muid, Sec-WebSocket-Version...) mà WebSocket của trình duyệt
 * KHÔNG cho đặt, và mã Sec-MS-GEC đã đổi sang thuật toán "2-". Kết quả trên máy anh:
 * "Edge lỗi (WebSocketConnectionClosedException)" ngay lập tức, mọi câu rơi về giọng máy.
 * Phần dưới làm đúng như thư viện edge-tts 7.4.2 (rany2): tự bắt tay WebSocket để đặt đủ header.
 */
public final class EdgeTts {
    private EdgeTts() { }

    static final String HOST = "speech.platform.bing.com";
    static final String TRUSTED = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    static final String CHROMIUM_FULL = "143.0.3650.75";
    static final String CHROMIUM_MAJOR = "143";
    static final String GEC_VERSION = "2-" + CHROMIUM_FULL;
    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
            + " (KHTML, like Gecko) Chrome/" + CHROMIUM_MAJOR + ".0.0.0 Safari/537.36"
            + " Edg/" + CHROMIUM_MAJOR + ".0.0.0";
    static final String ORIGIN = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold";

    /* lệch đồng hồ so với máy chủ (giây) — sửa khi máy chủ trả 403 kèm Date */
    static volatile double skew = 0;

    // ------------------------------------------------------------------ mã Sec-MS-GEC v2
    private static final long M = 0xFFFFFFFFL;
    private static final long[] INIT = {0x6A09E667L, 0xBB67AE85L, 0x3C6EF372L, 0xA54FF53AL,
            0x510E527FL, 0x9B05688CL, 0x1F83D9ABL, 0x5BE0CD19L};
    private static final long[] STATE = {0xFD9FBEA2L, 0x91243CE7L, 0xBE499094L, 0xCD2E1E0AL,
            0x6C006F49L, 0x04BD35ABL, 0xFEB0A7E4L, 0x03EFFBD2L};
    private static final long[] SCHED = {0xEB24BF9EL, 0x1558691FL, 0xA0C09EE2L, 0x0CFA32BAL,
            0xA622EE8CL, 0xD1DD9491L, 0xC0DD25A0L, 0xF9E70AB6L, 0xF0C31573L, 0x7058CE4EL,
            0x7188E606L, 0x00E5AB33L, 0xD258B060L, 0x72766564L};
    private static final long[] K = {
            0x428A2F98L, 0x71374491L, 0xB5C0FBCFL, 0xE9B5DBA5L, 0x3956C25BL, 0x59F111F1L, 0x923F82A4L, 0xAB1C5ED5L,
            0xD807AA98L, 0x12835B01L, 0x243185BEL, 0x550C7DC3L, 0x72BE5D74L, 0x80DEB1FEL, 0x9BDC06A7L, 0xC19BF174L,
            0xE49B69C1L, 0xEFBE4786L, 0x0FC19DC6L, 0x240CA1CCL, 0x2DE92C6FL, 0x4A7484AAL, 0x5CB0A9DCL, 0x76F988DAL,
            0x983E5152L, 0xA831C66DL, 0xB00327C8L, 0xBF597FC7L, 0xC6E00BF3L, 0xD5A79147L, 0x06CA6351L, 0x14292967L,
            0x27B70A85L, 0x2E1B2138L, 0x4D2C6DFCL, 0x53380D13L, 0x650A7354L, 0x766A0ABBL, 0x81C2C92EL, 0x92722C85L,
            0xA2BFE8A1L, 0xA81A664BL, 0xC24B8B70L, 0xC76C51A3L, 0xD192E819L, 0xD6990624L, 0xF40E3585L, 0x106AA070L,
            0x19A4C116L, 0x1E376C08L, 0x2748774CL, 0x34B0BCB5L, 0x391C0CB3L, 0x4ED8AA4AL, 0x5B9CCA4FL, 0x682E6FF3L,
            0x748F82EEL, 0x78A5636FL, 0x84C87814L, 0x8CC70208L, 0x90BEFFFAL, 0xA4506CEBL, 0xBEF9A3F7L, 0xC67178F2L};
    private static final long ADJ = 0xC9DC06A7L;
    private static final long SIG0_ADJ = 0x059C0B80L, SIG1_ADJ = 0x000B92C0L;
    private static final long[][] CS = {
            {0xE82E91B1L, 0xB32700D0L}, {0x44DE24C6L, 0x88DFF51DL}, {0x3BEB65BCL, 0x29514038L},
            {0xC89C5933L, 0xB328CBDFL}, {0x8D1EC211L, 0xD405B4D5L}, {0x314EF5D5L, 0x26E55F3CL},
            {0xE92491B1L, 0x607801C6L}, {0xF0A5B9D5L, 0x82B2C1FBL}, {0x06064CF3L, 0xFA51A3DAL},
            {0xDA79FA60L, 0x207CC464L}, {0xBED20560L, 0x3C3C74F3L}, {0x89F9C9F8L, 0xD2D14B61L},
            {0x35FA38C6L, 0xBB04A2C1L}, {0xCB49E3C6L, 0xC5626167L}};
    private static final long CS_FACTOR = 0x82893933L, CS_ADJ0 = 0xF2F90B1AL, CS_ADJ1 = 0x0B1A0000L;

    private static long rol16(long v) { v &= M; return ((v << 16) | (v >>> 16)) & M; }
    private static long sig0(long v) { return ((v >>> 7) ^ (v << 25) ^ (v >>> 18) ^ (v << 14) ^ (v >>> 3)) & M; }
    private static long sig1(long v) { return ((v >>> 17) ^ (v << 15) ^ (v >>> 19) ^ (v << 13) ^ (v >>> 10)) & M; }
    private static long bigS1(long e) { long r = e * 0x100000001L; return (r >>> 6) ^ (r >>> 11) ^ (r >>> 25); }
    private static long bigS0(long a) { long r = a * 0x100000001L; return (r >>> 2) ^ (r >>> 13) ^ (r >>> 22); }

    private static void expand(long[] w, int first) {
        for (int i = first; i < 64; i++) {
            long x = w[i - 2], y = w[i - 15];
            long s1 = (x >>> 17) ^ (x << 15) ^ (x >>> 19) ^ (x << 13) ^ (x >>> 10);
            long s0 = (y >>> 7) ^ (y << 25) ^ (y >>> 18) ^ (y << 14) ^ (y >>> 3);
            w[i] = (s1 + w[i - 7] + s0 + w[i - 16]) & M;
        }
    }

    /** Các vòng SHA-256 thường; với first==14 dùng bảng hằng số có ADJ ở vị trí 14 (như bản gốc). */
    private static long[] rounds(long[] st, long[] w, int first) {
        long a = st[0], b = st[1], c = st[2], d = st[3], e = st[4], f = st[5], g = st[6], h = st[7];
        for (int i = first; i < 64; i++) {
            long k = (first == 14 && i == 14) ? ADJ : K[i];
            long t1 = h + bigS1(e) + (g ^ (e & (f ^ g))) + k + w[i];
            long t2 = bigS0(a) + ((a & b) | (c & (a | b)));
            h = g; g = f; f = e; e = (d + t1) & M; d = c; c = b; b = a; a = (t1 + t2) & M;
        }
        return new long[]{a, b, c, d, e, f, g, h};
    }

    private static long be(byte[] d, int off, int n) {
        long v = 0;
        for (int i = 0; i < n; i++) v = (v << 8) | (d[off + i] & 0xFF);
        return v;
    }

    private static long[] init7(byte[] d) {
        long[] w = new long[64];
        w[14] = be(d, 0, 3);
        w[15] = be(d, 3, 4);
        for (int i = 16; i < 30; i++) {
            long v = SCHED[i - 16];
            if (i - 2 >= 14) v += (i == 16) ? (sig1(w[i - 2]) ^ SIG1_ADJ) : sig1(w[i - 2]);
            if (i - 7 >= 14) v += w[i - 7];
            if (i - 15 >= 14) v += (i == 29) ? (sig0(w[i - 15]) ^ SIG0_ADJ) : sig0(w[i - 15]);
            w[i] = v & M;
        }
        w[30] = (sig1(w[28]) + w[23] + sig0(w[15]) + w[14] + ADJ - K[14]) & M;
        expand(w, 31);
        long[] wk = rounds(STATE, w, 14);
        long[] out = new long[8];
        for (int i = 0; i < 8; i++) out[i] = (INIT[i] + wk[i]) & M;
        return out;
    }

    static byte[] sha(byte[] data) {
        int length = 57 + data.length;
        int pad = Math.floorMod(55 - length, 64);
        int restLen = data.length - 7;
        byte[] p = new byte[restLen + 1 + pad + 8];
        System.arraycopy(data, 7, p, 0, restLen);
        p[restLen] = (byte) 0x80;
        long bits = (long) length * 8;
        for (int i = 0; i < 8; i++) p[p.length - 1 - i] = (byte) (bits >>> (8 * i));
        long[] st = init7(data);
        for (int off = 0; off < p.length; off += 64) {
            long[] w = new long[64];
            for (int i = 0; i < 16; i++) w[i] = be(p, off + 4 * i, 4);
            expand(w, 16);
            long[] wk = rounds(st, w, 0);
            for (int i = 0; i < 8; i++) st[i] = (st[i] + wk[i]) & M;
        }
        byte[] out = new byte[32];
        for (int i = 0; i < 8; i++) for (int j = 0; j < 4; j++) out[4 * i + j] = (byte) (st[i] >>> (24 - 8 * j));
        return out;
    }

    private static long le32(byte[] d, int off) {
        return (d[off] & 0xFFL) | ((d[off + 1] & 0xFFL) << 8) | ((d[off + 2] & 0xFFL) << 16) | ((d[off + 3] & 0xFFL) << 24);
    }

    static long[] cs64(byte[] data, byte[] digest) {
        long ka = le32(digest, 0) | 1, kb = le32(digest, 4) | 1;
        long f0 = (ka * CS_FACTOR) & M, f1 = (kb * CS_FACTOR) & M;
        byte[] z = new byte[data.length + 1];
        System.arraycopy(data, 0, z, 1, data.length);
        int padded = (z.length + 3) / 4 * 4;
        byte[] zz = new byte[padded];
        System.arraycopy(z, 0, zz, 0, z.length);
        int nw = padded / 4;
        if (nw % 2 == 1) nw++;
        long[] words = new long[nw];
        for (int i = 0; i < padded / 4; i++) words[i] = le32(zz, 4 * i);
        int n = CS.length + nw;
        long[] terms = new long[n], offs = new long[n];
        for (int i = 0; i < CS.length; i++) { terms[i] = (CS[i][0] * (i % 2 == 0 ? f0 : f1)) & M; offs[i] = CS[i][1]; }
        for (int i = 0; i < nw; i++) {
            long wd = words[i];
            long term = wd * (i % 2 == 0 ? ka : kb);
            long off = rol16(wd) * (i % 2 == 0 ? 0xEF0569FBL : 0xC31713DBL);
            if (i == 0) { term += CS_ADJ0 * f0; off += CS_ADJ1; }
            terms[CS.length + i] = term & M;
            offs[CS.length + i] = off & M;
        }
        long swapAcc = 0, swapLast = 0, state = 0, acc = 0;
        for (int i = 0; i < n; i += 2) {
            long x = terms[i], y = terms[i + 1];
            long t = rol16((offs[i] + x) & M);
            long q = (t * 0x76F50F34L) & M;
            swapAcc += (rol16(q) * 0xC3EFEA97L + q) & M;
            t = rol16((offs[i + 1] + y) & M);
            q = (t * 0x1881CE3CL) & M;
            swapLast = (rol16(q) * 0x35BD1EC9L + q) & M;
            swapAcc = (swapAcc + swapLast) & M;
            state = (state * ka + x) & M;
            state = (rol16(state) * 0xCF98B111L) & M;
            state = (rol16(state) * 0x87085B9FL) & M;
            state = (rol16(state) * 0x12CEB96DL) & M;
            state = (rol16(state) * 0x257E1D83L) & M;
            acc += state;
            t = (state * kb + y) & M;
            t = (rol16(t) * 0xA27416F5L) & M;
            t = (rol16(t) * 0xD38396FFL) & M;
            state = (rol16((rol16(t) * 0x7C932B89L) & M) * 0xBFA49F69L) & M;
            acc = (acc + state) & M;
        }
        return new long[]{(swapLast ^ state) & M, (swapAcc ^ acc) & M};
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.US, "%02X", x & 0xFF));
        return sb.toString();
    }

    /** Sec-MS-GEC theo edge-tts 7.4.2 (generate_sec_ms_gec_v2). */
    static String gec(double unixSeconds) {
        double ticks = unixSeconds + 11644473600.0;
        ticks -= ticks % 300;
        ticks *= 1e9 / 100;
        String s = String.format(Locale.US, "%.0f", ticks) + TRUSTED;
        byte[] data = s.getBytes(StandardCharsets.US_ASCII);
        byte[] dg = sha(data);
        long[] c = cs64(data, dg);
        byte[] cb = new byte[8];
        for (int i = 0; i < 4; i++) { cb[i] = (byte) (c[0] >>> (8 * i)); cb[4 + i] = (byte) (c[1] >>> (8 * i)); }
        return hex(cb) + "-" + hex(dg);
    }

    // ------------------------------------------------------------------ tổng hợp tiếng
    private static final SecureRandom RNG = new SecureRandom();
    private static String rndHex(int n) { byte[] b = new byte[n]; RNG.nextBytes(b); return hex(b); }

    /* bộ nhớ đệm câu đã đọc: câu nhắc lặp lại (mỗi phút) khỏi phải gọi mạng */
    private static final Map<String, byte[]> CACHE = new LinkedHashMap<String, byte[]>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, byte[]> e) { return size() > 60; }
    };

    static String esc(String t) {
        return t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String ssml(String text, String voice, float rate) {
        int r = Math.round((rate - 1f) * 100f);
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>"
                + "<voice name='" + tenDayDu(voice) + "'><prosody pitch='+0Hz' rate='" + (r >= 0 ? "+" : "") + r
                + "%' volume='+0%'>" + esc(text) + "</prosody></voice></speak>";
    }

    /* "vi-VN-HoaiMyNeural" -> "Microsoft Server Speech Text to Speech Voice (vi-VN, HoaiMyNeural)" như edge-tts */
    static String tenDayDu(String v) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([a-z]{2,})-([A-Z]{2,})-(.+Neural)$").matcher(v);
        if (!m.matches()) return v;
        return "Microsoft Server Speech Text to Speech Voice (" + m.group(1) + "-" + m.group(2) + ", " + m.group(3) + ")";
    }

    static String jsDate() {
        SimpleDateFormat f = new SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date()) + " GMT+0000 (Coordinated Universal Time)";
    }

    /** MP3 đã tải sẵn cho câu này (null nếu chưa có) — không gọi mạng. */
    public static byte[] daCo(String text, String voice, float rate) {
        if (voice == null || voice.isEmpty()) voice = "vi-VN-HoaiMyNeural";
        synchronized (CACHE) { return CACHE.get(voice + "|" + rate + "|" + text); }
    }

    /** Lấy MP3 cho một câu. Ném IOException kèm lý do ngắn gọn nếu không được. */
    public static byte[] synth(String text, String voice, float rate, int timeoutMs) throws IOException {
        if (voice == null || voice.isEmpty()) voice = "vi-VN-HoaiMyNeural";
        String key = voice + "|" + rate + "|" + text;
        synchronized (CACHE) { byte[] c = CACHE.get(key); if (c != null) return c; }
        IOException last = null;
        for (int lan = 0; lan < 2; lan++) {
            try {
                byte[] mp3 = synthOnce(text, voice, rate, timeoutMs);
                synchronized (CACHE) { CACHE.put(key, mp3); }
                return mp3;
            } catch (SkewException se) {
                skew += se.serverMinusClient;          /* đồng hồ máy lệch: chỉnh rồi thử lại 1 lần */
                last = new IOException("HTTP 403 (đã chỉnh lệch giờ " + Math.round(se.serverMinusClient) + "s)");
            } catch (java.net.SocketException | java.io.EOFException | javax.net.ssl.SSLException ex) {
                /* 22/12: "Connection reset" lúc 11:33, 11:45, 11:48 — mạng chập chờn: thử lại 1 lần */
                last = new IOException(ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            }
        }
        throw last;
    }

    static final class SkewException extends IOException {
        final double serverMinusClient;
        SkewException(double d) { super("skew"); serverMinusClient = d; }
    }

    /* để test trên máy tính: cho phép trỏ tới máy chủ giả */
    static String testHost = null; static int testPort = 0; static boolean testPlain = false;

    private static byte[] synthOnce(String text, String voice, float rate, int timeoutMs) throws IOException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        String host = testHost != null ? testHost : HOST;
        int port = testHost != null ? testPort : 443;
        java.net.Socket sock;
        if (testPlain) {
            sock = new java.net.Socket();
            sock.connect(new java.net.InetSocketAddress(host, port), timeoutMs);
        } else {
            SSLSocket s = (SSLSocket) SSLSocketFactory.getDefault().createSocket();
            s.connect(new java.net.InetSocketAddress(host, port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            s.startHandshake();
            sock = s;
        }
        try {
            sock.setSoTimeout(Math.max(500, timeoutMs));
            double now = System.currentTimeMillis() / 1000.0 + skew;
            String path = "/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken=" + TRUSTED
                    + "&ConnectionId=" + rndHex(16).toLowerCase(Locale.US)
                    + "&Sec-MS-GEC=" + gec(now) + "&Sec-MS-GEC-Version=" + GEC_VERSION;
            byte[] keyB = new byte[16]; RNG.nextBytes(keyB);
            String wsKey = android.util.Base64.encodeToString(keyB, android.util.Base64.NO_WRAP);
            String req = "GET " + path + " HTTP/1.1\r\n"
                    + "Host: " + HOST + "\r\n"
                    + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + wsKey + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n"
                    + "Pragma: no-cache\r\nCache-Control: no-cache\r\n"
                    + "Origin: " + ORIGIN + "\r\n"
                    + "User-Agent: " + UA + "\r\n"
                    + "Accept: */*\r\n"
                    + "Accept-Encoding: gzip, deflate, br, zstd\r\n"
                    + "Accept-Language: en-US,en;q=0.9\r\n"
                    + "Cookie: muid=" + rndHex(16) + ";\r\n\r\n";
            OutputStream out = sock.getOutputStream();
            InputStream in = sock.getInputStream();
            out.write(req.getBytes(StandardCharsets.UTF_8));
            out.flush();
            String head = readHead(in);
            String first = head.split("\r\n", 2)[0];
            if (!first.contains(" 101")) {
                if (first.contains(" 403")) {
                    String date = header(head, "Date");
                    if (date != null) {
                        try {
                            SimpleDateFormat f = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
                            double srv = f.parse(date).getTime() / 1000.0;
                            double diff = srv - (System.currentTimeMillis() / 1000.0 + skew);
                            if (Math.abs(diff) > 60) throw new SkewException(diff);
                        } catch (java.text.ParseException ignored) { }
                    }
                }
                throw new IOException("Máy chủ từ chối: " + first.trim());
            }
            String reqId = rndHex(16).toLowerCase(Locale.US);
            String ts = jsDate();
            sendText(out, "X-Timestamp:" + ts + "\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n"
                    + "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"true\","
                    + "\"wordBoundaryEnabled\":\"false\"},\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n");
            sendText(out, "X-RequestId:" + reqId + "\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:" + ts
                    + "Z\r\nPath:ssml\r\n\r\n" + ssml(text, voice, rate));
            ByteArrayOutputStream audio = new ByteArrayOutputStream();
            ByteArrayOutputStream frag = null; int fragOp = 0;
            while (true) {
                if (System.currentTimeMillis() > deadline) throw new IOException("Timeout");
                int b0 = in.read(); if (b0 < 0) throw new IOException("Máy chủ đóng kết nối giữa chừng");
                int b1 = in.read(); if (b1 < 0) throw new IOException("Máy chủ đóng kết nối giữa chừng");
                boolean fin = (b0 & 0x80) != 0; int op = b0 & 0x0F;
                long len = b1 & 0x7F;
                if (len == 126) len = (readN(in, 1)[0] & 0xFF) << 8 | (readN(in, 1)[0] & 0xFF);
                else if (len == 127) { byte[] l8 = readN(in, 8); len = 0; for (byte x : l8) len = (len << 8) | (x & 0xFF); }
                if ((b1 & 0x80) != 0) readN(in, 4);           /* máy chủ không được che, nhưng cứ đọc bỏ */
                if (len > 8_000_000) throw new IOException("Khung quá lớn");
                byte[] pl = readN(in, (int) len);
                if (op == 0x8) throw new IOException("Máy chủ đóng kết nối" + (pl.length >= 2 ? " (mã " + (((pl[0] & 0xFF) << 8) | (pl[1] & 0xFF)) + ")" : ""));
                if (op == 0x9) { sendFrame(out, 0xA, pl); continue; }
                if (op == 0xA) continue;
                if (op == 0x0) { if (frag == null) continue; frag.write(pl); if (!fin) continue; pl = frag.toByteArray(); op = fragOp; frag = null; }
                else if (!fin) { frag = new ByteArrayOutputStream(); frag.write(pl); fragOp = op; continue; }
                if (op == 0x1) {
                    String msg = new String(pl, StandardCharsets.UTF_8);
                    if (msg.contains("Path:turn.end")) break;
                } else if (op == 0x2) {
                    if (pl.length < 2) continue;
                    int hl = ((pl[0] & 0xFF) << 8) | (pl[1] & 0xFF);
                    if (2 + hl > pl.length) continue;
                    String hd = new String(pl, 2, hl, StandardCharsets.UTF_8);
                    if (hd.contains("Path:audio")) audio.write(pl, 2 + hl, pl.length - 2 - hl);
                }
            }
            try { sendFrame(out, 0x8, new byte[]{0x03, (byte) 0xE8}); } catch (Throwable ignored) { }
            if (audio.size() == 0) throw new IOException("NoAudio (máy chủ không trả tiếng)");
            return audio.toByteArray();
        } finally {
            try { sock.close(); } catch (Throwable ignored) { }
        }
    }

    private static String header(String head, String name) {
        for (String ln : head.split("\r\n")) {
            int c = ln.indexOf(':');
            if (c > 0 && ln.substring(0, c).trim().equalsIgnoreCase(name)) return ln.substring(c + 1).trim();
        }
        return null;
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int st = 0;
        while (true) {
            int c = in.read();
            if (c < 0) throw new IOException("Máy chủ đóng kết nối khi bắt tay");
            b.write(c);
            st = (c == '\r' && (st == 0 || st == 2)) ? st + 1 : (c == '\n' && (st == 1 || st == 3)) ? st + 1 : 0;
            if (st == 4) break;
            if (b.size() > 32768) throw new IOException("Phản hồi bắt tay quá dài");
        }
        return new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] readN(InputStream in, int n) throws IOException {
        byte[] b = new byte[n]; int o = 0;
        while (o < n) { int r = in.read(b, o, n - o); if (r < 0) throw new IOException("Máy chủ đóng kết nối giữa chừng"); o += r; }
        return b;
    }

    private static void sendText(OutputStream out, String s) throws IOException {
        sendFrame(out, 0x1, s.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendFrame(OutputStream out, int op, byte[] pl) throws IOException {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.write(0x80 | op);
        int n = pl.length;
        if (n < 126) f.write(0x80 | n);
        else if (n < 65536) { f.write(0x80 | 126); f.write(n >>> 8); f.write(n & 0xFF); }
        else { f.write(0x80 | 127); for (int i = 7; i >= 0; i--) f.write((int) (((long) n) >>> (8 * i)) & 0xFF); }
        byte[] mask = new byte[4]; RNG.nextBytes(mask);
        f.write(mask);
        for (int i = 0; i < n; i++) f.write(pl[i] ^ mask[i & 3]);
        out.write(f.toByteArray());
        out.flush();
    }
}
