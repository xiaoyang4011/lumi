package home.tvprobe;

import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.Arrays;

/** Local 16 kHz PCM. All state is per press. Only a verified and released take reaches the listener. */
final class RemoteMic {
    static final int RATE = 16000;
    private static final Object INPUT = new Object();
    private static final int FRAME = 320;
    private static final int ACQUIRE_MS = 3100;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AudioManager manager;
    private final RemoteProfile.Route route;
    private final long down;
    interface Listener {
        void finished(MicInput.Clip clip, String problem);
    }
    private final Listener listener;
    private volatile boolean abandoned;
    private volatile long release, changed;
    volatile boolean routed;
    volatile int db = AudioLevel.FLOOR, attempts, count;
    private short[] sample = new short[RATE * RoutePolicy.MAX_HOLD / 1000];
    private long latest;
    int peak = AudioLevel.FLOOR;
    String error;

    RemoteMic(Context context, VoiceButton.Press press, Listener listener) {
        manager = context.getSystemService(AudioManager.class);
        this.down = press.time;
        this.route = press.profile.route;
        this.listener = listener;
    }

    void start() {
        new Thread(() -> {
            synchronized (INPUT) {
                try { if (held()) capture(); else error="松手过早，请等到正在听"; }
                catch (RuntimeException e) { error = "无法打开语音通道，请检查麦克风权限"; }
                if (abandoned || error != null || release == 0) erase();
            }
            if (peak < -73 || voiced < RATE/16) {
                if (error == null) error = "没有听清，请按住语音键再试。";
            }
            MicInput.Clip clip = !abandoned && error == null && release > 0 && sample != null
                    ? new MicInput.Clip(sample,count,RATE) : null;
            erase();
            ui.post(()->{
                if (!abandoned) listener.finished(clip,error);
                else if (clip != null) Arrays.fill(clip.pcm,(byte)0);
            });
        }, "local-voice-input").start();
    }
    void cancel() { abandoned = true; }
    void release(long eventTime) { release = eventTime; }
    private boolean held() {
        return !abandoned && BridgeProvider.connected() && release == 0 && SystemClock.uptimeMillis()-down < RoutePolicy.MAX_HOLD;
    }

    private int voiced;
    void erase() {
        if (sample != null) Arrays.fill(sample,(short)0);
        sample = null;
    }

    private int id(AudioDeviceInfo d) {
        if (d == null) return 0;
        if (route.accepts(d.isSource(), d.getType() == AudioDeviceInfo.TYPE_REMOTE_SUBMIX,
                d.getAddress())) return d.getId();
        return -1;
    }
    private int port(AudioRecord input) {
        AudioRecordingConfiguration c = input.getActiveRecordingConfiguration();
        AudioDeviceInfo direct=input.getRoutedDevice(), configured=c==null?null:c.getAudioDevice();
        int a=id(direct), b=id(configured);
        boolean muted=c!=null && c.isClientSilenced();
        return RoutePolicy.remotePort(a,b,muted);
    }
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        private void update(AudioDeviceInfo[] ds) {
            if (!held()) return;
            for (AudioDeviceInfo d:ds) if (id(d)>0) {
                changed=SystemClock.uptimeMillis();
            }
        }
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] ds) { update(ds); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] ds) { update(ds); }
    };

    private void capture() {
        final int mono = AudioFormat.CHANNEL_IN_MONO, pcm = AudioFormat.ENCODING_PCM_16BIT;
        final int min = AudioRecord.getMinBufferSize(RATE,mono,pcm);
        if (min <= 0) throw new IllegalStateException();
        manager.registerAudioDeviceCallback(devices,ui);
        try {
            // Start immediately so Sony can move this live VOICE_RECOGNITION client
            // to its temporary port. Wait for the switch before retaining any PCM.
            while (held() && SystemClock.uptimeMillis()-down < ACQUIRE_MS && attempts<3) {
                AudioRecord input = null;
                attempts++;
                try {
                    input = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, mono,
                            pcm, Math.max(min*2, RATE/2));
                    if (!held()) break;
                    if (input.getState() == AudioRecord.STATE_INITIALIZED) {
                        input.startRecording();
                        if (input.getRecordingState()==AudioRecord.RECORDSTATE_RECORDING && held()) {
                            int port = stablePort(input);
                            if (port>0 && held()) {
                                record(input,port);
                                break;
                            }
                        }
                    }
                } finally {
                    if (input != null) {
                        try { input.stop(); } catch (RuntimeException ignored) {}
                        input.release();
                    }
                }
                if (held()) SystemClock.sleep(75);
            }
        } finally {
            manager.unregisterAudioDeviceCallback(devices);
        }
        if (abandoned) return;
        if (error == null && release == 0) error = routed ? "未确认松手，本次已取消" : "未识别到遥控器，未使用机身麦克风";
        if (error == null) {
            int keep = RoutePolicy.trimmedSize(count,latest,release);
            Arrays.fill(sample,keep,count,(short)0);
            count = keep;
            if (count < RATE/5) error = "按住到显示「正在听」后再说话";
        }
    }

    private int stablePort(AudioRecord input) {
        RoutePolicy.RouteGate gate=new RoutePolicy.RouteGate(down);
        long start=SystemClock.uptimeMillis();
        short[] scratch=new short[FRAME];
        try {
            while (held() && SystemClock.uptimeMillis()-down < ACQUIRE_MS &&
                    SystemClock.uptimeMillis()-start < 1500) {
                // Discard all settling blocks in place. No RMS, replay or retention.
                // Android can refresh an invalidated AudioRecord during a read.
                int n=input.read(scratch,0,FRAME,AudioRecord.READ_NON_BLOCKING);
                Arrays.fill(scratch,(short)0);
                if (n<0) return 0;
                int actual=port(input);
                long now=SystemClock.uptimeMillis();
                if (gate.ready(now,actual,changed,n)) return actual;
                if (n==0) SystemClock.sleep(8);
            }
            return 0;
        } finally { Arrays.fill(scratch,(short)0); }
    }

    private void record(AudioRecord input,int accepted) {
        short[] frame = new short[FRAME];
        long lastData = SystemClock.uptimeMillis();
        int discard = RATE/20;
        try {
            while (held() && count < sample.length) {
                if (port(input) != accepted) { routeLost(); break; }
                int n = input.read(frame,0,Math.min(FRAME,sample.length-count),AudioRecord.READ_NON_BLOCKING);
                if (n<0) { error="音频读取中断，请重新按键"; break; }
                if (n==0) {
                    if (SystemClock.uptimeMillis()-lastData > 1200) { error="遥控器没有音频数据"; break; }
                    SystemClock.sleep(6);
                    continue;
                }
                if (!held()) break;
                if (port(input) != accepted) { routeLost(); break; }
                lastData=SystemClock.uptimeMillis();
                if (discard>0) { discard-=n; Arrays.fill(frame,(short)0); continue; }
                routed=true;
                System.arraycopy(frame,0,sample,count,n);
                count+=n;
                latest=lastData;
                db=AudioLevel.rms(frame,n);
                peak=Math.max(peak,db);
                if (db > -61) voiced += n;
                Arrays.fill(frame,(short)0);
            }
        } finally { Arrays.fill(frame,(short)0); }
    }

    private void routeLost() {
        // Never read from a changed input. A near-simultaneous real UP can finish
        // already verified audio. A device change by itself cannot finish a take.
        int keep=Math.max(0,count-RATE/12);
        Arrays.fill(sample,keep,count,(short)0);
        count=keep;
        long limit=SystemClock.uptimeMillis()+300;
        while (held() && SystemClock.uptimeMillis()<limit) SystemClock.sleep(6);
        if (release==0) error="收音通道变化，本次已取消，请重试";
    }
}
