package home.tvprobe;

/**
 * One physical voice-key press. All times are Android uptime milliseconds.
 * Key edges alone cannot start a recording. A protected assistant invocation
 * must claim a fresh press, and a matching release is required for delivery.
 */
final class VoiceButton {
    static final class Press {
        final long time;
        final RemoteProfile profile;
        final boolean selfCheck;
        Press(long time, RemoteProfile profile, boolean selfCheck) {
            this.time=time;
            this.profile=profile;
            this.selfCheck=selfCheck;
        }
    }
    private Press pending;
    private long channel, pressed, claimed;
    private volatile boolean live;

    boolean open(long stream) {
        if (stream<=channel) return false;
        channel=stream;
        live=true;
        pending=null;
        pressed=claimed=0;
        return true;
    }
    boolean close(long stream) {
        if (stream!=channel || !live) return false;
        live=false;
        pending=null;
        pressed=claimed=0;
        return true;
    }
    boolean ready() { return live; }
    long claim(long now) {
        Press p=claim(now,false);
        return p==null?0:p.time;
    }
    Press claim(long now, boolean selfCheck) {
        if (!live || pending==null || pending.selfCheck!=selfCheck || pressed==0 ||
                claimed!=0 || now-pressed>3500 || now+20<pressed) return null;
        claimed=pressed;
        return pending;
    }
    // Return the identity of the press that should end, never one that should start.
    long edge(long stream, boolean down, long stamp, long now) {
        return edge(stream,down,stamp,now,RemoteProfile.SONY,false);
    }
    long edge(long stream, boolean down, long stamp, long now, RemoteProfile profile, boolean selfCheck) {
        if (!live || channel!=stream || stamp<=0 || stamp>now+20 || now-stamp>1500) return 0;
        if (down) {
            if (stamp<=pressed || profile==null || (profile.trialOnly() && !selfCheck)) return 0;
            long interrupted=claimed;
            pending=new Press(stamp,profile,selfCheck);
            pressed=stamp;
            claimed=0;
            return -interrupted;
        }
        if (pressed==0 || stamp<pressed) return 0;
        long released=claimed;
        pending=null;
        claimed=pressed=0;
        return released;
    }
}
