package home.tvprobe;

/** Ownership lasts from the claimed DOWN to the matching physical UP, across window changes. */
final class RemoteVoiceKey {
    private final RemoteKeyGate edges = new RemoteKeyGate();
    private RemoteProfile active;
    private int activeScan, activeCode;

    boolean down(RemoteProfile profile, int id, long time, int repeat, int scan, int code,
                 RemoteKeyGate.Request request) {
        if (profile == null || !profile.voice(scan, code)) return false;
        // A community device must never interrupt an existing Sony hold.
        if (active == RemoteProfile.SONY && profile != active) return false;
        return edges.down(id, time, repeat, () -> {
            activeScan = scan;
            activeCode = code;
            active = request.show() ? profile : null;
            return active != null;
        });
    }

    boolean up(int id, long time, int scan, int code) {
        if (active == null || activeScan != scan ||
                (active != RemoteProfile.SONY && activeCode != code) || !edges.up(id, time)) return false;
        active = null;
        return true;
    }

    void clear() {
        active = null;
        edges.clear();
    }
}
