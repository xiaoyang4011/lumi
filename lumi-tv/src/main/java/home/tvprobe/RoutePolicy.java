package home.tvprobe;

/** Pure rules shared by the verified Sony press path and its tests. */
final class RoutePolicy {
    static final int MAX_HOLD = 120000;
    // Positive values are validated Sony mix ports. Zero = hidden. Negative = a different input.
    static int remotePort(int direct, int config, boolean silenced) {
        if (silenced || direct < 0 || config < 0) return 0;
        if (direct > 0 && config > 0 && direct != config) return 0;
        return Math.max(direct,config);
    }

    /** Keep sampling the same input, gate on actual routing and drain transient audio. */
    static final class RouteGate {
        private final long down;
        private int port, frames;
        private long since, lastChange;
        RouteGate(long down) { this.down=down; }
        boolean ready(long now,int id,long change,int n) {
            if (id<=0 || id!=port || change!=lastChange) {
                port=id;
                lastChange=change;
                since=now;
                frames=0;
                return false;
            }
            frames+=Math.max(0,n);
            // Allow the transient port to settle and discard any buffered input.
            return n>0 && now-down>=500 && now-since>=100 && frames>=1600;
        }
    }

    static int trimmedSize(int count, long latest, long release) {
        if (count <= 0 || release <= 0) return 0;
        long late = Math.max(0, latest-release);
        return (int)Math.max(0, count - late*16);
    }
}
