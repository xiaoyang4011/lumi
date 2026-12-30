package home.tvprobe;

/** Levels are dBFS estimates for a block of signed 16-bit PCM, not a voice classifier. */
final class AudioLevel {
    static final int FLOOR = -96;
    static final int SAMPLE_MS = 10000;

    static int rms(short[] pcm, int length) {
        if (length <= 0) return FLOOR;
        double sum = 0;
        for (int n = 0; n < length; n++) sum += (double) pcm[n] * pcm[n];
        if (sum == 0) return FLOOR;
        return Math.max(FLOOR, (int) Math.round(10 * Math.log10(sum / length / 1073741824.0)));
    }

    static int percent(int db) {
        return Math.max(0, Math.min(100, (db + 72) * 100 / 72));
    }

    static String energy(int max, boolean muted, int blocks) {
        if (blocks == 0) return "未读到音频";
        if (muted && max <= -75) return "系统报告静音";
        if (max <= -85) return "接近静音";
        if (max < -55) return "信号较弱";
        return "有声音信号";
    }
}
