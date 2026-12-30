package home.tvprobe;

/**
 * One Sony voice-key press. All times are Android uptime milliseconds.
 * Key edges alone cannot start a recording. A protected assistant invocation
 * must claim a fresh press, and a matching release is required for delivery.
 */
final class VoiceButton {
    private long channel, pressed, claimed;
    private volatile boolean live;

    boolean open(long stream) {
        if (stream<=channel) return false;
        channel=stream;
        live=true;
        pressed=claimed=0;
        return true;
    }
    boolean close(long stream) {
        if (stream!=channel || !live) return false;
        live=false;
        pressed=claimed=0;
        return true;
    }
    boolean ready() { return live; }
    long claim(long now) {
        if (!live || pressed==0 || claimed!=0 || now-pressed>3500 || now+20<pressed) return 0;
        claimed=pressed;
        return claimed;
    }
    // Return the identity of the press that should end, never one that should start.
    long edge(long stream, boolean down, long stamp, long now) {
        if (!live || channel!=stream || stamp<=0 || stamp>now+20 || now-stamp>1500) return 0;
        if (down) {
            if (stamp<=pressed) return 0;
            long interrupted=claimed;
            pressed=stamp;
            claimed=0;
            return -interrupted;
        }
        if (pressed==0 || stamp<pressed) return 0;
        long released=claimed;
        claimed=pressed=0;
        return released;
    }
}
