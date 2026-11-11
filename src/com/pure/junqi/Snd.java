package com.pure.junqi;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Handler;
import android.os.Looper;

/**
 * 音效：实时合成的木质碰撞声（非谐性模态 + 噪声瞬态 + 低频共鸣），运行时不依赖任何资源文件。
 * 落子为棋子磕木盘的“嗒”声；提子更重；选中为轻点声。
 */
public final class Snd {

    private static SoundPool pool;
    private static Handler ui;
    private static int sMove = -1, sCapture = -1, sTap = -1;
    private static int sFlip = -1, sBoom = -1, sWin = -1, sLose = -1;
    private static boolean enabled = true;

    public static void init(Context ctx) {
        if (pool != null) return;
        if (ui == null) ui = new Handler(Looper.getMainLooper());
        pool = new SoundPool.Builder()
                .setMaxStreams(5)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .build();
        sMove = load(woodKnock(360, 0.17f, 0.95f));
        sCapture = load(woodKnock(300, 0.22f, 1.0f));
        sTap = load(woodKnock(680, 0.05f, 0.35f));
        sFlip = load(woodKnock(520, 0.09f, 0.6f));   // 翻子：清脆短促
        sBoom = load(explosion());                     // 炸弹 / 同归于尽
        sWin = load(chime(true));                      // 扛旗胜利
        sLose = load(chime(false));                    // 落败
    }

    private static int load(short[] pcm) {
        try {
            PcmLoader loader = new PcmLoader(pcm);
            byte[] bytes = new byte[loader.available()];
            loader.read(bytes, 0, bytes.length);
            java.io.File tmp = java.io.File.createTempFile("snd", ".wav");
            java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp);
            fo.write(bytes);
            fo.close();
            int id = pool.load(tmp.getAbsolutePath(), 1);
            tmp.deleteOnExit();
            return id;
        } catch (Throwable t) {
            return -1;
        }
    }

    public static void setEnabled(Context c, boolean e) { enabled = e; }

    private static void play(int id, float vol) {
        if (!enabled || pool == null || id < 0) return;
        try {
            pool.play(id, vol, vol, 1, 0, 1.0f);
        } catch (Throwable ignored) {
        }
    }

    /** 落子声 */
    public static void move(Context c) { play(sMove, 0.85f); }

    /** 提子声（更重） */
    public static void capture(Context c) { play(sCapture, 1.0f); }

    /** 选中轻点 */
    public static void tap(Context c) { play(sTap, 0.5f); }

    /** 翻子声 */
    public static void flip(Context c) { play(sFlip, 0.7f); }

    /** 炸弹 / 同归于尽 */
    public static void boom(Context c) { play(sBoom, 1.0f); }

    /** 扛旗胜利 */
    public static void win(Context c) { play(sWin, 1.0f); }

    /** 落败 */
    public static void lose(Context c) { play(sLose, 0.9f); }

    /** 爆炸：低频轰鸣 + 宽带噪声瞬态 */
    private static short[] explosion() {
        int sr = 44100;
        float dur = 0.42f;
        int n = (int) (sr * dur);
        double[] out = new double[n];
        java.util.Random r = new java.util.Random(7717L);
        double max = 0;
        for (int i = 0; i < n; i++) {
            double t = (double) i / sr;
            double env = Math.exp(-9 * t);
            double low = Math.sin(2 * Math.PI * (70 - 30 * t) * t) * 0.8;
            double noise = (r.nextDouble() * 2 - 1) * Math.exp(-16 * t);
            double snap = t < 0.008 ? (r.nextDouble() * 2 - 1) * (1 - t / 0.008) : 0;
            out[i] = (low + noise * 0.7 + snap * 0.8) * env;
            max = Math.max(max, Math.abs(out[i]));
        }
        short[] pcm = new short[n];
        if (max <= 0) return pcm;
        double scale = 30000 / max;
        for (int i = 0; i < n; i++) pcm[i] = (short) Math.max(-32767, Math.min(32767, out[i] * scale));
        return pcm;
    }

    /** 胜负提示音：三音上行（胜）/ 下行（负） */
    private static short[] chime(boolean up) {
        int sr = 44100;
        float dur = 0.62f;
        int n = (int) (sr * dur);
        double[] out = new double[n];
        double[] freq = up ? new double[]{523.25, 659.25, 783.99} : new double[]{392.0, 329.63, 261.63};
        double max = 0;
        for (int i = 0; i < n; i++) {
            double t = (double) i / sr;
            int seg = Math.min(2, (int) (t / 0.19));
            double lt = t - seg * 0.19;
            double env = Math.exp(-7 * lt) * (1 - Math.exp(-120 * lt));
            out[i] = (Math.sin(2 * Math.PI * freq[seg] * lt)
                    + 0.35 * Math.sin(2 * Math.PI * freq[seg] * 2 * lt)) * env * 0.6;
            max = Math.max(max, Math.abs(out[i]));
        }
        short[] pcm = new short[n];
        if (max <= 0) return pcm;
        double scale = 26000 / max;
        for (int i = 0; i < n; i++) pcm[i] = (short) Math.max(-32767, Math.min(32767, out[i] * scale));
        return pcm;
    }

    private static short[] woodKnock(double base, float durSec, float amp) {
        int sr = 44100;
        int n = (int) (sr * durSec);
        double[] out = new double[n];
        double[] mul = {1.0, 2.31, 3.87, 5.62};
        double[] dec = {48, 72, 105, 150};
        double[] gain = {1.0, 0.55, 0.30, 0.16};
        double max = 0;
        for (int i = 0; i < n; i++) {
            double t = (double) i / sr;
            double v = 0;
            for (int k = 0; k < mul.length; k++) {
                v += Math.sin(2 * Math.PI * base * mul[k] * t) * Math.exp(-dec[k] * t) * gain[k];
            }
            v += Math.sin(2 * Math.PI * base * 0.42 * t) * Math.exp(-26 * t) * 0.45;
            if (t < 0.006) v += (Math.random() * 2 - 1) * (1 - t / 0.006) * 0.55;
            out[i] = v;
            double a = Math.abs(v);
            if (a > max) max = a;
        }
        short[] pcm = new short[n];
        if (max <= 0) return pcm;
        double scale = amp * 30000 / max;
        for (int i = 0; i < n; i++) {
            pcm[i] = (short) Math.max(-32767, Math.min(32767, out[i] * scale));
        }
        return pcm;
    }

    /** 把 PCM 短数组包装成可被 SoundPool.load 读取的 WAV 输入流 */
    static class PcmLoader extends java.io.InputStream {
        private final byte[] data;
        private int pos = 0;

        PcmLoader(short[] pcm) {
            int dataLen = pcm.length * 2;
            data = new byte[44 + dataLen];
            writeHeader(data, pcm.length);
            for (int i = 0; i < pcm.length; i++) {
                data[44 + i * 2] = (byte) (pcm[i] & 0xFF);
                data[44 + i * 2 + 1] = (byte) ((pcm[i] >> 8) & 0xFF);
            }
        }

        private static void writeHeader(byte[] h, int samples) {
            int sr = 44100, ch = 1, bits = 16;
            int byteRate = sr * ch * bits / 8;
            int dataLen = samples * 2;
            put(h, 0, "RIFF");
            putInt(h, 4, 36 + dataLen);
            put(h, 8, "WAVE");
            put(h, 12, "fmt ");
            putInt(h, 16, 16);
            h[20] = 1; h[21] = 0;
            h[22] = (byte) ch; h[23] = 0;
            putInt(h, 24, sr);
            putInt(h, 28, byteRate);
            h[32] = (byte) (ch * bits / 8); h[33] = 0;
            h[34] = (byte) bits; h[35] = 0;
            put(h, 36, "data");
            putInt(h, 40, dataLen);
        }

        private static void put(byte[] h, int off, String s) {
            for (int i = 0; i < s.length(); i++) h[off + i] = (byte) s.charAt(i);
        }

        private static void putInt(byte[] h, int off, int v) {
            h[off] = (byte) (v & 0xFF);
            h[off + 1] = (byte) ((v >> 8) & 0xFF);
            h[off + 2] = (byte) ((v >> 16) & 0xFF);
            h[off + 3] = (byte) ((v >> 24) & 0xFF);
        }

        @Override
        public int read() {
            if (pos >= data.length) return -1;
            return data[pos++] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (pos >= data.length) return -1;
            int n = Math.min(len, data.length - pos);
            System.arraycopy(data, pos, b, off, n);
            pos += n;
            return n;
        }

        @Override
        public int available() {
            return data.length - pos;
        }
    }
}
