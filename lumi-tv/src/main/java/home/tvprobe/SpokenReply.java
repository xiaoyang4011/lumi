package home.tvprobe;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.Arrays;

/** PCM from the paired Mac. The foreground owns playback and can interrupt it. */
final class SpokenReply {
    static boolean enabled(Context c) {
        return c.getSharedPreferences("tv",Context.MODE_PRIVATE).getBoolean("readAloud",false);
    }
    static void setEnabled(Context c, boolean enabled) {
        c.getSharedPreferences("tv",Context.MODE_PRIVATE).edit().putBoolean("readAloud",enabled).apply();
    }

    private volatile boolean stopped;
    private final Handler main = new Handler(Looper.getMainLooper());
    void stop() { stopped = true; }

    void start(byte[] audio, Runnable done) {
        new Thread(() -> {
            AudioTrack track = null;
            try {
                track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(audio.length).build();
                int bytes = track.write(audio,0,audio.length);
                if (!stopped && bytes > 0) {
                    track.play();
                    long end = SystemClock.elapsedRealtime()+bytes/32+900;
                    while (!stopped && SystemClock.elapsedRealtime() < end &&
                            track.getPlaybackHeadPosition() < bytes/2) SystemClock.sleep(25);
                }
            } catch (RuntimeException ignored) { /* The text remains readable. */ }
            finally {
                if (track != null) {
                    try { track.stop(); } catch (RuntimeException ignored) { }
                    track.release();
                }
                Arrays.fill(audio, (byte)0);
                main.post(done);
            }
        },"tv-spoken-answer").start();
    }
}
