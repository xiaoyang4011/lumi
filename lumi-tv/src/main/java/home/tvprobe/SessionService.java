package home.tvprobe;

import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;

public final class SessionService extends VoiceInteractionSessionService {
    // Only a fresh invocation from this protected service can trigger the mic. Neither an
    // exported ACTION_ASSIST intent from another app nor an activity restore is sufficient.
    private static final String EXTRA = "home.tvvoice.once";
    private static String issued;
    private static long expires;
    static boolean consume(Intent i) {
        if (issued == null || SystemClock.elapsedRealtime() > expires ||
                !issued.equals(i.getStringExtra(EXTRA))) return false;
        i.removeExtra(EXTRA);
        issued = null;
        return true;
    }

    @Override public VoiceInteractionSession onNewSession(Bundle ignored) {
        return new VoiceInteractionSession(this) {
            @Override public void onPrepareShow(Bundle args, int flags) {
                super.onPrepareShow(args, flags);
                setUiEnabled(false);
            }
            @Override public void onShow(Bundle args, int flags) {
                // Never forward assist bundles or screenshots. Repeated presses while visible
                // should not pause the activity, invalidate the recording or reset the thread.
                if (BridgeProvider.deliverKey()) return;
                // A protected invocation can drive the non-focusable corner card.
                // Keep the assistant window disabled and the video activity resumed.
                if (BridgeProvider.canUseCard() && VoiceKeyService.enabled()) {
                    QuickVoice.invoke(SessionService.this.getApplicationContext());
                    return;
                }
                issued = BridgeProvider.uuid();
                expires = SystemClock.elapsedRealtime() + 3500;
                Intent i = new Intent(SessionService.this, VoiceActivity.class)
                        .setAction(Intent.ACTION_ASSIST).putExtra(EXTRA, issued);
                try { startAssistantActivity(i); }
                catch (RuntimeException e) { issued = null; finish(); }
            }
        };
    }
}
