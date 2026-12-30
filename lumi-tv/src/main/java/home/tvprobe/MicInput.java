package home.tvprobe;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.Arrays;

/** One bounded, user-initiated recording. No filesystem or network audio output. */
final class MicInput {
    private static final int MONO = AudioFormat.CHANNEL_IN_MONO;
    private static final int PCM = AudioFormat.ENCODING_PCM_16BIT;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private final Runnable discard = () -> { erase(); notifyUi(); };
    private Take live, sample;
    String info = "";
    private static final class Take {
        volatile boolean stop, abandon;
        volatile int db = AudioLevel.FLOOR, highest = AudioLevel.FLOOR;
        boolean muted;
        int rate, count, blocks;
        short[] audio;
        String error;
    }
    MicInput(Runnable changed) {
        this.changed = changed;
    }

    static String label(AudioDeviceInfo d) {
        if (d == null) return "系统未报告输入设备";
        String type;
        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
            case AudioDeviceInfo.TYPE_BLE_HEADSET: type = "蓝牙音频"; break;
            case AudioDeviceInfo.TYPE_BUILTIN_MIC: type = "内置麦克风"; break;
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_ACCESSORY:
            case AudioDeviceInfo.TYPE_USB_HEADSET: type = "USB 输入"; break;
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: type = "有线耳麦"; break;
            case AudioDeviceInfo.TYPE_BUS: type = "音频总线"; break;
            case AudioDeviceInfo.TYPE_TV_TUNER: type = "电视调谐器"; break;
            case AudioDeviceInfo.TYPE_REMOTE_SUBMIX: type = "系统混音"; break;
            case AudioDeviceInfo.TYPE_TELEPHONY: type = "通话音频"; break;
            case AudioDeviceInfo.TYPE_LINE_ANALOG: type = "模拟线路"; break;
            case AudioDeviceInfo.TYPE_LINE_DIGITAL: type = "数字线路"; break;
            case AudioDeviceInfo.TYPE_FM_TUNER: type = "调频调谐器"; break;
            case AudioDeviceInfo.TYPE_HDMI:
            case AudioDeviceInfo.TYPE_HDMI_ARC: type = "HDMI"; break;
            default: type = "音频类型 " + d.getType();
        }
        String name = String.valueOf(d.getProductName()).replace('\n', ' ').trim();
        if (name.length() > 23) name = name.substring(0, 22) + "…";
        return type + " #" + d.getId() + (name.isEmpty() ? "" : " · " + name);
    }

    static AudioDeviceInfo[] inputs(Context context) {
        try {
            return context.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_INPUTS);
        } catch (RuntimeException e) {
            return new AudioDeviceInfo[0];
        }
    }

    boolean recording() { return live != null; }
    static final class Clip {
        final byte[] pcm;
        final int rate;
        Clip(short[] frames, int count, int rate) {
            this.rate = rate;
            pcm = new byte[count * 2];
            java.nio.ByteBuffer.wrap(pcm).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    .asShortBuffer().put(frames, 0, count);
        }
    }

    Clip consumeClip() {
        Take t = sample;
        if (t == null || live != null) return null;
        Clip clip = t.error == null && t.highest > -80 && t.count >= t.rate / 4
                ? new Clip(t.audio, t.count, t.rate) : null;
        erase();
        return clip;
    }
    int db() { return live == null ? AudioLevel.FLOOR : live.db; }

    void start(AudioDeviceInfo preferred) {
        if (live != null) return;
        erase();
        Take t = new Take();
        live = t;
        new Thread(() -> {
            capture(t, preferred);
            main.post(() -> complete(t));
        }, "lumi-microphone").start();
        notifyUi();
    }

    private static AudioRecord create(Take t) {
        for (int rate : new int[]{16000, 48000, 44100}) {
            int size = AudioRecord.getMinBufferSize(rate, MONO, PCM);
            if (size <= 0) continue;
            try {
                AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.MIC, rate, MONO, PCM, Math.max(size * 2, rate / 4));
                if (mic.getState() == AudioRecord.STATE_INITIALIZED) {
                    t.rate = rate;
                    t.audio = new short[rate * AudioLevel.SAMPLE_MS / 1000];
                    return mic;
                }
                mic.release();
            } catch (IllegalArgumentException ignored) { }
        }
        throw new IllegalStateException("没有可用的单声道录音配置");
    }

    private static void capture(Take t, AudioDeviceInfo requested) {
        AudioRecord mic = null;
        try {
            if (t.stop) return;
            mic = create(t);
            if (requested != null) {
                try { mic.setPreferredDevice(requested); }
                catch (RuntimeException ignored) { }
            }
            if (t.stop) return;
            mic.startRecording();
            if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                throw new IllegalStateException("系统未启动录音");
            long end = SystemClock.elapsedRealtime() + AudioLevel.SAMPLE_MS;
            short[] block = new short[t.rate / 20];
            while (!t.stop && SystemClock.elapsedRealtime() < end && t.count < t.audio.length) {
                // Poll instead of blocking indefinitely when the vendor audio HAL supplies no frames.
                int n = mic.read(block, 0, Math.min(block.length, t.audio.length - t.count),
                        AudioRecord.READ_NON_BLOCKING);
                if (n < 0) throw new IllegalStateException("读取错误 " + n);
                if (n == 0) { SystemClock.sleep(15); continue; }
                System.arraycopy(block, 0, t.audio, t.count, n);
                t.count += n;
                t.db = AudioLevel.rms(block, n);
                t.highest = Math.max(t.highest, t.db);
                t.blocks++;
                SystemClock.sleep(12);
            }
            Arrays.fill(block, (short)0);
            try {
                android.media.AudioRecordingConfiguration input = mic.getActiveRecordingConfiguration();
                t.muted = input != null && input.isClientSilenced();
            } catch (RuntimeException ignored) { }
        } catch (RuntimeException e) {
            t.error = "请检查麦克风权限和输入设备";
        } finally {
            if (mic != null) {
                try { mic.stop(); } catch (RuntimeException ignored) { }
                mic.release();
            }
        }
    }

    private void complete(Take t) {
        if (t != live || t.abandon) {
            if (t.audio != null) Arrays.fill(t.audio, (short)0);
            return;
        }
        live = null;
        info = t.error != null ? t.error : AudioLevel.energy(t.highest, t.muted, t.blocks);
        if (t.count >= t.rate / 10 && t.count > 0) {
            sample = t;
            main.postDelayed(discard, 60000);
        } else if (t.audio != null) Arrays.fill(t.audio, (short)0);
        notifyUi();
    }

    void stop() {
        if (live != null) live.stop = true;
    }

    private void erase() {
        main.removeCallbacks(discard);
        if (sample != null) Arrays.fill(sample.audio, (short)0);
        sample = null;
    }

    void leave() {
        if (live != null) {
            live.abandon = true;
            live.stop = true;
            live = null;
        }
        erase();
    }

    private void notifyUi() { changed.run(); }
}
