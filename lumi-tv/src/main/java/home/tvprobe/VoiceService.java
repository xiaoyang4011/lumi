package home.tvprobe;

import android.app.KeyguardManager;
import android.content.ComponentName;
import android.os.Bundle;
import android.os.PowerManager;
import android.service.voice.VoiceInteractionService;

// Accessed on the main thread by the system-bound services in this process.
public final class VoiceService extends VoiceInteractionService {
    private static VoiceService ready;

    @Override public void onReady() {
        super.onReady();
        ready=this;
    }
    @Override public void onShutdown() {
        if (ready==this) QuickVoice.interrupt();
        if (ready==this) ready=null;
        super.onShutdown();
    }
    @Override public void onDestroy() {
        if (ready==this) ready=null;
        super.onDestroy();
    }

    static boolean requestFromRemote() {
        VoiceService service=ready;
        if (service==null) return false;
        try {
            if (!service.getSystemService(PowerManager.class).isInteractive()
                    || service.getSystemService(KeyguardManager.class).isKeyguardLocked()
                    || !isActiveService(service,new ComponentName(service,VoiceService.class))) return false;
            // System SessionService issues the one-use activity token. Do not request
            // assist data or screenshots. This call alone cannot start a recording.
            service.showSession(new Bundle(),0);
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}
