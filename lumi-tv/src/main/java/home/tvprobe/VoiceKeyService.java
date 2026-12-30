package home.tvprobe;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Optional key filter, bound only by Android. No window or microphone access. */
public final class VoiceKeyService extends AccessibilityService {
    private static VoiceKeyService current;
    private final RemoteVoiceKey gate=new RemoteVoiceKey();
    private final RemoteKeyGate center=new RemoteKeyGate(),back=new RemoteKeyGate();
    private void reset() {
        gate.clear();
        center.clear();
        back.clear();
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        reset();
        current=this;
        BridgeProvider.nativeKeys(true);
    }
    static boolean enabled() { return current!=null; }
    static boolean openCard() {
        if (current==null) return false;
        try {
            current.startActivity(new Intent(current,VoiceActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            return true;
        } catch (RuntimeException denied) { return false; }
    }
    static void disable() {
        if (current!=null) current.disableSelf();
    }
    @Override public boolean onUnbind(Intent intent) {
        if (current==this) { current=null; BridgeProvider.nativeKeys(false); }
        reset();
        QuickVoice.interrupt();
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() {
        if (current==this) { current=null; BridgeProvider.nativeKeys(false); }
        reset();
        QuickVoice.interrupt();
        super.onDestroy();
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent ignored) {}
    @Override public void onInterrupt() { if (current==this) BridgeProvider.nativeKeys(true); QuickVoice.interrupt(); }

    @Override protected boolean onKeyEvent(KeyEvent event) {
        int scan=event.getScanCode(),code=event.getKeyCode();
        if (RemoteProbe.observe(event)) return true;
        RemoteProfile trial=RemoteProfile.voiceCode(code)?BridgeProvider.trialRemote():null;
        boolean mic=RemoteProfile.possibleVoice(scan,code,trial);
        boolean ok=code==KeyEvent.KEYCODE_DPAD_CENTER || code==KeyEvent.KEYCODE_ENTER ||
                code==KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (!mic && !ok && code!=KeyEvent.KEYCODE_BACK) return false;
        RemoteKeyGate cardKey=ok?center:back;
        int id=event.getDeviceId();
        long time=event.getDownTime();
        // Even if opening the activity or dismissing the card removed the UI,
        // consume only the matching release of a key we took on DOWN.
        if (event.getAction()==KeyEvent.ACTION_UP) {
            if (!mic) return cardKey.up(id,time);
            boolean ours=gate.up(id,time,scan,code);
            if (ours) {
                if (event.isCanceled()) BridgeProvider.nativeKeys(true);
                else BridgeProvider.nativeEdge(false,event.getEventTime(),null,false);
            }
            return ours;
        }
        if (event.getAction()!=KeyEvent.ACTION_DOWN || event.isCanceled()) return false;
        if (!mic && event.getRepeatCount()==0 && !TaskNotice.interactive()) return false;
        boolean check=mic && BridgeProvider.checkingRemote();
        RemoteProfile profile=RemoteSetup.find(event.getDevice(),check?trial:null);
        if (!RemoteSetup.allowed(this,profile,check)) return false;
        if (mic) return gate.down(profile,id,time,event.getRepeatCount(),scan,code,()-> {
            BridgeProvider.nativeEdge(true,time,profile,check);
            if (VoiceService.requestFromRemote()) return true;
            BridgeProvider.nativeKeys(true);
            return false;
        });
        return cardKey.down(id,time,event.getRepeatCount(),()-> {
            if (!TaskNotice.interactive()) return false;
            return ok?QuickVoice.openConversation():QuickVoice.cancelBeforeSend();
        });
    }
}
