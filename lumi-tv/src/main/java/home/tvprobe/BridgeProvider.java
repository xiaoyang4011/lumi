package home.tvprobe;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

/** One in-memory request, owned by a single authenticated connection. No RPC can start the mic. */
final class BridgeProvider {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();
    private static VoiceActivity foreground;
    private static QuickVoice quick;
    private static final VoiceButton voiceButton=new VoiceButton();
    private static long buttonStream;
    static boolean checkingRemote() { return foreground!=null && foreground.checkingRemote(); }
    static RemoteProfile trialRemote() { return foreground==null?null:foreground.trialRemote(); }
    static VoiceButton.Press claimButton(boolean check) { return voiceButton.claim(SystemClock.uptimeMillis(),check); }
    private static String session = "";
    private static Packet pending;
    private static boolean sessionChanged;
    private static DesktopActivity viewer;
    private static String desktop="";
    private static int display;
    static String target = "";
    // A timed-out card must never turn the next review press into a recording.
    static boolean needsReview;
    private static Context app;

    static void start(Context application) {
        app=application;
        DirectLink.start(app);
    }

    static final class Packet {
        final String header;
        final byte[] pcm;
        Packet(String op, String id, MicInput.Clip clip) { this(op,id,clip,0,"",""); }
        Packet(String op, String id, MicInput.Clip clip,int page,String request,String choice) {
            this.pcm=clip==null?new byte[0]:clip.pcm;
            try {
                header=new JSONObject().put("v",1).put("session",session).put("op",op)
                    .put("id",id).put("rate",clip==null?0:clip.rate)
                    .put("target",target).put("page",page).put("request",request).put("choice",choice)
                    .put("desktop",desktop).put("display",display)
                    .put("avc",viewer!=null && viewer.supportsVideo())
                    .put("corner",quick!=null && "approve".equals(op))
                    .toString()+"\n";
            } catch (org.json.JSONException e) { throw new IllegalArgumentException(e); }
        }
        void erase() { Arrays.fill(pcm, (byte) 0); }
    }
    static String uuid() { return UUID.randomUUID().toString().replace("-", ""); }
    static void screen(DesktopActivity a,String token,int which) {
        synchronized(LOCK) {
            viewer=a; desktop=token; display=which; sessionChanged=true;
            LOCK.notifyAll();
        }
    }
    // Only the system-bound accessibility service injects physical key edges.
    static void nativeKeys(boolean open) {
        voiceButton.close(buttonStream);
        if (open) voiceButton.open(++buttonStream);
        if (foreground!=null) foreground.buttonLost();
        if (quick!=null) quick.buttonLost();
    }
    static void nativeEdge(boolean down,long stamp,RemoteProfile profile,boolean check) {
        long hit=voiceButton.edge(buttonStream,down,stamp,SystemClock.uptimeMillis(),profile,check);
        if (foreground!=null && hit!=0) foreground.buttonEdge(hit,stamp);
        if (quick!=null && hit!=0) quick.buttonEdge(hit,stamp);
    }
    static void connectionChanged(boolean live) {
        synchronized(LOCK) {
            if (pending!=null) pending.erase();
            pending=null;
            sessionChanged=true;
            LOCK.notifyAll();
        }
        if (!live) MAIN.post(()->{
            QuickVoice.interrupt();
            if (foreground!=null) foreground.connectionLost();
            if (viewer!=null) viewer.finish();
        });
    }
    static boolean connected() { return DirectLink.online(); }
    static boolean deliverKey() {
        if (foreground == null) return false;
        if (foreground.hasWindowFocus()) foreground.voiceKey();
        return true;
    }
    static boolean canUseCard() { return foreground==null && viewer==null; }
    static void attachCard(QuickVoice owner) {
        synchronized (LOCK) {
            if (pending!=null) pending.erase();
            pending=null;
            quick=owner;
            session=owner==null?"":uuid();
            sessionChanged=true;
            LOCK.notifyAll();
        }
    }
    static void attach(VoiceActivity activity) {
        if (activity==null && quick!=null) return;
        if (activity!=null && foreground!=activity) {
            QuickVoice.interrupt();
            TaskNotice.dismiss();
        }
        synchronized (LOCK) {
            if (pending != null) pending.erase();
            pending = null;
            foreground = activity;
            session = activity == null ? "" : uuid();
            sessionChanged = true;
            LOCK.notifyAll();
        }
    }
    static void submit(String op, String id, MicInput.Clip clip) {
        synchronized (LOCK) {
            if (pending != null) pending.erase();
            pending = new Packet(op, id, clip);
            LOCK.notifyAll();
        }
    }
    static String control(String op,int page,String request,String choice) {
        synchronized (LOCK) {
            if (foreground==null || pending!=null) return "";
            String id=uuid();
            pending=new Packet(op,id,null,page,request,choice);
            LOCK.notifyAll();
            return id;
        }
    }
    static Packet next() throws InterruptedException {
        synchronized (LOCK) {
            // An assistant can launch between two Mac reads. Report a new session
            // immediately even if no reader was waiting when attach() ran.
            if (pending == null && !sessionChanged) LOCK.wait(viewer==null && session.isEmpty() ? 5500 : 2000);
            sessionChanged = false;
            Packet packet = pending;
            pending = null;
            return packet == null ? new Packet("idle", "", null) : packet;
        }
    }
    static void reply(byte[] bytes) throws Exception {
        int head = 0;
        while (head < bytes.length && bytes[head] != '\n') head++;
        if (head > 32768) return;
        JSONObject data = new JSONObject(new String(bytes, 0, head, StandardCharsets.UTF_8));
        byte[] voice = head < bytes.length ? Arrays.copyOfRange(bytes,head+1,bytes.length) : null;
        if (data.getInt("v") != 1) return;
        String scope = data.getString("session"), id = data.getString("id");
        String kind = data.getString("kind");
        MAIN.post(() -> {
            if ("notice".equals(kind)) {
                if (!target.isEmpty() && !target.equals(data.optString("target"))) return;
                String level=data.optString("level");
                if ("resolved".equals(level)) {
                    needsReview=false;
                    if (quick==null) TaskNotice.dismiss();
                    return;
                }
                if (!"confirm".equals(level) && !"done".equals(level) && !"error".equals(level)) return;
                needsReview="confirm".equals(level);
                if (quick!=null) { quick.notice(data);return; }
                if (app!=null) TaskNotice.show(app,foreground,data);
                return;
            }
            if (scope.isEmpty() || !scope.equals(session)) return;
            if (quick!=null) {
                if ("context".equals(kind)) {
                    target=data.optString("target");
                    needsReview="confirm".equals(data.optString("state"));
                }
                quick.receive(id,kind,data);
                return;
            }
            if (foreground==null) return;
            if ("selected".equals(kind) || "context".equals(kind)) {
                String next=data.optString("target");
                if (!target.equals(next)) TaskNotice.dismiss();
                target=next;
                needsReview="confirm".equals(data.optString("state"));
            }
            if ("context".equals(kind) || "catalog".equals(kind) || "tip".equals(kind) || "selected".equals(kind))
                foreground.workspace(data);
            else if (!data.has("target") || target.equals(data.optString("target")))
                foreground.receive(id,kind,data,voice);
        });
    }
}
