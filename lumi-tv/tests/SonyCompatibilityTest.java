package home.tvprobe;

/** These checks also run against the unchanged 1.0 key and audio gates. */
public final class SonyCompatibilityTest {
    private static final String REMOTE = "SONY TV VRC 001";
    private static final int VID = 0x054c, PID = 0x0eae, MIC = 217;

    public static void main(String[] args) {
        assert RemoteKeyGate.matches(MIC, false, REMOTE, VID, PID);
        assert !RemoteKeyGate.matches(MIC, false, null, VID, PID);
        assert !RemoteKeyGate.matches(MIC, false, REMOTE + " 2", VID, PID);
        assert !RemoteKeyGate.matches(MIC, false, REMOTE, VID, PID + 1);
        assert !RemoteKeyGate.matches(MIC, true, REMOTE, VID, PID);
        RemoteKeyGate mic = new RemoteKeyGate(), ok = new RemoteKeyGate();
        VoiceButton button = new VoiceButton();
        assert button.open(1);
        int[] calls = {0};
        RemoteKeyGate.Request start = () -> {
            calls[0]++;
            return button.edge(1, true, 1000, 1001) == 0;
        };
        assert mic.down(7, 1000, 0, start);
        assert button.claim(1150) == 1000;
        // Acting on the card can hide the overlay while a press is still held.
        assert ok.down(7, 2200, 0, () -> true);
        assert ok.down(7, 2200, 1, () -> false);
        assert ok.up(7, 2200);
        assert !ok.up(7, 2200);
        for (int repeat = 1; repeat < 300; repeat++) {
            assert mic.down(7, 1000, repeat, start);
            assert !mic.up(8, 1000);
            assert !mic.up(7, 999);
        }
        assert calls[0] == 1;
        assert mic.up(7, 1000);
        assert button.edge(1, false, 31500, 31501) == 1000;
        assert !mic.up(7, 1000);
        assert button.edge(1, false, 31500, 31502) == 0;
        // A service disconnect during a hold cannot become a release.
        assert button.edge(1, true, 32000, 32001) == 0;
        assert button.claim(32100) == 32000;
        assert button.close(1) && button.open(2);
        assert button.edge(1, false, 32500, 32501) == 0;
        assert button.claim(32502) == 0;
        // Preserve each exact settling boundary and reject conflicting ports.
        RoutePolicy.RouteGate gate = new RoutePolicy.RouteGate(1000);
        assert !gate.ready(1400, 42, 0, 320);
        assert !gate.ready(1499, 42, 0, 1599);
        assert gate.ready(1500, 42, 0, 1);
        assert !gate.ready(1501, 0, 0, 320);
        assert RoutePolicy.remotePort(-1, 42, false) == 0;
        assert RoutePolicy.remotePort(42, -1, false) == 0;
        assert RoutePolicy.remotePort(42, 43, false) == 0;
        assert RoutePolicy.remotePort(42, 42, true) == 0;
        System.out.println("Sony 1.0 compatibility OK");
    }
}
