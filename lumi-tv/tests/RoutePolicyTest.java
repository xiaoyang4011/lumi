package home.tvprobe;

public final class RoutePolicyTest {
    private static int cases;
    static void check(boolean result,String name) {
        if (!result) throw new AssertionError(name);
        cases++;
    }

    public static void main(String[] args) {
        check(RoutePolicy.remotePort(24,24,false)==24,"matching input");
        check(RoutePolicy.remotePort(0,24,false)==24,"only configuration knows mix");
        check(RoutePolicy.remotePort(24,0,false)==24,"only direct device knows mix");
        check(RoutePolicy.remotePort(-1,24,false)==0,"built-in vs mix");
        check(RoutePolicy.remotePort(24,-1,false)==0,"conflicting configuration");
        check(RoutePolicy.remotePort(-1,-1,false)==0,"never keep built-in");
        check(RoutePolicy.remotePort(0,0,false)==0,"unknown route rejected");
        check(RoutePolicy.remotePort(24,25,false)==0,"different ports");
        check(RoutePolicy.remotePort(24,24,true)==0,"silenced");
        check(RoutePolicy.trimmedSize(3200,6010,6000)==3040,"late block trimmed");
        check(RoutePolicy.trimmedSize(3200,5999,6000)==3200,"no late block");
        check(RoutePolicy.trimmedSize(3200,6300,6000)==0,"late clip");
        check(RoutePolicy.trimmedSize(3200,6000,0)==0,"no release, no replay");
        RoutePolicy.RouteGate g=new RoutePolicy.RouteGate(1000);
        check(!g.ready(1020,11,0,320),"old mix cannot start capture");
        check(!g.ready(1420,11,0,6400),"stale mix before settle");
        check(!g.ready(1440,0,1440,320),"old port disappeared");
        check(!g.ready(1460,42,1440,320),"new port must settle");
        check(!g.ready(1540,42,1440,1600),"a gate includes elapsed time");
        check(g.ready(1580,42,1440,320),"new stable port");
        check(!g.ready(1590,42,1590,320),"device change resets gate");
        check(!g.ready(1700,42,1590,0),"no frames cannot activate");
        check(!g.ready(1710,42,1590,320),"drain before retaining data");
        check(g.ready(1810,42,1590,1600),"recovered after draining");
        check(!g.ready(1820,0,1590,320),"missing port after activation");
        check(!g.ready(2100,-1,1590,320),"reject built-in after timeout");
        System.out.println("RoutePolicy: "+cases+" checks passed");
    }
}
