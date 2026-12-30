package home.tvprobe;

import android.Manifest;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.Toast;
import org.json.JSONObject;

/**
 * One card owns one bridge visit. Only SessionService can arm it. The paired
 * physical button must still be down, and only its release may submit audio.
 * All callbacks except RemoteMic's capture worker run on the main looper.
 */
final class QuickVoice implements RemoteMic.Listener {
    private enum Phase { SYNC, START, LISTEN, TRANSCRIBE, SEND, WORK }
    private static QuickVoice active;
    private static long openingUntil;
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private final Context app;
    private final String id=BridgeProvider.uuid();
    private final Runnable tick=this::update;
    private Phase phase=Phase.SYNC;
    private long press,deadline;
    private VoiceButton.Press claimed;
    private String target,thread="";
    private boolean routed,visible;
    private RemoteMic mic;
    private VoiceActivity page;
    private String status="正在连接",caption="请按住遥控器语音键";

    private QuickVoice(Context c) {app=c;}
    static void invoke(Context c) {
        if (active!=null || openingUntil>now() || !BridgeProvider.canUseCard() || !awake(c)) return;
        if (!Settings.canDrawOverlays(c)) {
            Toast.makeText(c,"请在 Lumi 中允许悬浮窗权限",Toast.LENGTH_SHORT).show();
            return;
        }
        TaskNotice.dismiss();
        if (BridgeProvider.needsReview) {
            TaskNotice.result(c,"confirm","有一项操作需要确认",null);
            return;
        }
        QuickVoice q=new QuickVoice(c);
        if (!TaskNotice.live(c,q.status,q.caption,false)) return;
        active=q;
        BridgeProvider.attachCard(q);
        q.deadline=now()+3000;
        MAIN.postDelayed(q.tick,55);
    }
    private static long now() { return SystemClock.elapsedRealtime(); }
    private static boolean awake(Context c) {
        return c.getSystemService(PowerManager.class).isInteractive()
                && !c.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }
    private boolean available() {
        if (active!=this || !VoiceKeyService.enabled()) return false;
        // The activity is resumed before the first focus event. Do not drop
        // a real release during the window transition. Pause tears this down.
        if (page!=null) return !page.isFinishing() && awake(app);
        return TaskNotice.interactive() && Settings.canDrawOverlays(app);
    }
    boolean beforeSend() { return phase!=Phase.SEND && phase!=Phase.WORK; }
    boolean listening() { return phase==Phase.LISTEN && press!=0 && routed; }
    int volume() { return mic==null?0:AudioLevel.percent(mic.db); }
    String status() { return status; }
    String caption() { return caption; }
    String thread() { return thread; }
    private void live(String title,String subtitle) {
        status=title;
        caption=subtitle;
        if (page==null) TaskNotice.live(app,title,subtitle,listening());
        else page.updateQuick();
    }
    static void interrupt() {
        if (active!=null) {
            VoiceActivity expanded=active.page;
            active.detach();
            TaskNotice.dismiss();
            if (expanded!=null) expanded.endQuick(null,null);
        }
    }
    static boolean cancelBeforeSend() {
        if (active==null || !active.beforeSend()) return false;
        interrupt();
        return true;
    }
    static boolean openConversation() {
        if (!TaskNotice.interactive()) return false;
        if (openingUntil>now()) return true;
        if (!VoiceKeyService.openCard()) return false;
        openingUntil=now()+3500;
        return true;
    }
    static boolean opening() {
        boolean requested=openingUntil>now();
        openingUntil=0;
        return requested;
    }
    // Keep the original session, pending audio and release listener until Mac
    // accepts the turn. Opening a page cannot submit or restart a request.
    static QuickVoice expand(VoiceActivity activity) {
        if (active==null) return null;
        active.page=activity;
        TaskNotice.dismiss();
        return active;
    }
    void leavePage() {
        page=null;
        if (beforeSend()) interrupt();
        else if (phase==Phase.SEND) live(status,caption);
    }
    private void update() {
        if (active!=this) return;
        if (phase==Phase.WORK) {
            // A hidden request owns no window or keys. The temporary answer can
            // take a while and blocks Mac polling, so only enforce its deadline.
            long remaining=deadline-now();
            if (remaining>0) MAIN.postDelayed(tick,remaining);
            else fail("尚未收到回复，请在 Mac 查看");
            return;
        }
        if (!available()) {
            // A slow TV may need more than one frame to attach the first window.
            if (!visible && phase==Phase.SYNC && now()<deadline && awake(app)) {
                MAIN.postDelayed(tick,40);
                return;
            }
            interrupt();return;
        }
        visible=true;
        if (deadline>0 && now()>deadline) {
            fail(phase==Phase.SYNC?"请检查 Mac 连接并重新按住语音键":
                    phase==Phase.SEND?"还没收到回执，请在会话中核对":"本次未发送，请重试");
            return;
        }
        if (phase==Phase.SYNC && target!=null && BridgeProvider.connected()) {
            claimed=BridgeProvider.claimButton(false);
            if (claimed!=null) {
                press=claimed.time;
                if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) {
                    fail("请在 Lumi 中允许使用麦克风");return;
                }
                phase=Phase.START;
                deadline=now()+2200;
                try {
                    app.startForegroundService(new Intent(app,QuickMicService.class).putExtra("request",id));
                } catch (RuntimeException denied) {micUnavailable();return;}
            }
        } else if (phase==Phase.LISTEN && mic!=null) {
            if (press!=0 && !routed && mic.routed) {
                routed=true;
                live("正在听","松开发送  ·  返回取消");
            }
            if (page!=null) page.updateQuick();
            else if (listening()) TaskNotice.volume(volume());
        }
        if (active==this) MAIN.postDelayed(tick,phase==Phase.SYNC?40:100);
    }
    static QuickVoice awaitingMic(String id) {
        QuickVoice q=active;
        return q!=null && q.phase==Phase.START && q.press!=0 && q.id.equals(id) && q.available()?q:null;
    }
    void startMic() {
        if (awaitingMic(id)!=this || !BridgeProvider.connected()) {micUnavailable();return;}
        phase=Phase.LISTEN;
        deadline=now()+121000;
        live("正在接通遥控器",thread);
        mic=new RemoteMic(app,claimed,this);
        mic.start();
    }
    void micUnavailable() {
        if (active==this && (phase==Phase.START || phase==Phase.LISTEN))
            fail("无法接通遥控器，请重试");
    }
    void buttonLost() {
        if (phase==Phase.START || phase==Phase.LISTEN) fail("按键连接中断，本次未发送");
    }
    void buttonEdge(long hit,long stamp) {
        if (press==0) return;
        if (hit==-press) {buttonLost();return;}
        if (hit!=press) return;
        press=0;
        if (phase==Phase.START) {fail("请按住语音键，看到正在听后再说");return;}
        if (phase!=Phase.LISTEN || mic==null) return;
        mic.release(stamp);
        live("正在转写",thread);
    }
    @Override public void finished(MicInput.Clip clip,String problem) {
        if (active!=this) return;
        mic=null;
        boolean released=press==0;
        phase=Phase.TRANSCRIBE;
        app.stopService(new Intent(app,QuickMicService.class));
        if (clip==null || !released || !maySend()) {
            if (clip!=null) java.util.Arrays.fill(clip.pcm,(byte)0);
            fail(problem==null?"本次未发送，请重试":problem);return;
        }
        deadline=now()+45000;
        BridgeProvider.submit("audio",id,clip);
    }
    private boolean maySend() {
        return available() && BridgeProvider.connected() && !BridgeProvider.needsReview
                && target!=null && target.equals(BridgeProvider.target);
    }
    void receive(String request,String kind,JSONObject data) {
        if (active!=this) return;
        if ("context".equals(kind)) {
            if (target!=null && !target.equals(BridgeProvider.target)) {
                fail("会话已变化，请打开核对");return;
            }
            target=BridgeProvider.target;
            thread=target.isEmpty()?"临时问答":data.optString("title","当前会话");
            if (BridgeProvider.needsReview) {result("confirm","有一项操作需要确认",null);return;}
            if (beforeSend() && !"idle".equals(data.optString("state","idle"))) {
                fail("当前会话还在处理，请稍后再说");return;
            }
            return;
        }
        if ("tip".equals(kind)) {fail(data.optString("value","请打开 Lumi 选择会话"));return;}
        if (!id.equals(request) || data.has("target") && !data.optString("target").equals(target)) return;
        String value=data.optString("value","").trim();
        if ("error".equals(kind)) {
            fail(value);
        } else if ("transcript".equals(kind) && phase==Phase.TRANSCRIBE) {
            if (!maySend() || value.isEmpty()) {fail("会话或连接已变化，本次未发送");return;}
            phase=Phase.SEND;
            deadline=now()+90000;
            // Quiet path: never request synthesized speech over the video.
            BridgeProvider.submit("approve",id,null);
            live("正在发送",preview(value));
        } else if ("received".equals(kind) && phase==Phase.SEND) {
            phase=Phase.WORK;
            if (page==null) TaskNotice.dismiss();
            else live("正在处理",caption);
        } else if ("accepted".equals(kind) && !beforeSend() && !target.isEmpty()) {
            // A selected task now belongs to the Mac. Its final result, error or
            // confirmation arrives independently as a notice for this target.
            detach();
            if (page!=null) page.endQuick(null,null);
            else TaskNotice.dismiss();
        } else if ("answer".equals(kind) && !beforeSend()) {
            result("done",preview(value),target.isEmpty()?ReplyText.read(data):null);
        }
    }
    void notice(JSONObject data) {
        if (target!=null && !target.equals(data.optString("target"))) return;
        result(data.optString("level"),data.optString("value","打开会话查看"),null);
    }
    private static String preview(String text) {
        String clean=text.replaceAll("\\s+"," ").trim();
        // Allow two UTF-16 units per visible character plus a look-ahead
        // for a sensitive label that straddles the truncation point.
        if (clean.substring(0,Math.min(120,clean.length())).matches("(?is).*(密码|验证码|口令|密钥|bearer |sk-|api[_ -]?key|password).*"))
            return "请进入会话查看";
        return TaskNotice.preview(clean);
    }
    private void fail(String text) { result("error",text,null); }
    private void result(String kind,String text,CharSequence detail) {
        if (active!=this) return;
        detach();
        if (page!=null) {page.endQuick("error".equals(kind)?text:null,detail);return;}
        if (!awake(app)) {TaskNotice.dismiss();return;}
        TaskNotice.result(app,kind,text,detail);
    }
    private void detach() {
        active=null;
        MAIN.removeCallbacks(tick);
        if (mic!=null) {mic.cancel();mic=null;}
        if (phase==Phase.START || phase==Phase.LISTEN)
            app.stopService(new Intent(app,QuickMicService.class));
        BridgeProvider.attachCard(null);
    }
}
