package home.tvprobe;

/** Filter one physical press. Never turn Android's synthetic key-up into a send. */
final class RemoteKeyGate {
    static final int SONY_MIC_SCAN=217; // Linux KEY_SEARCH, before Android key remapping.
    interface Request { boolean show(); }
    private int device=-1;
    private long start=-1;
    private boolean handled;

    static boolean matches(int scan,boolean virtual,String name,int vendor,int product) {
        return scan==SONY_MIC_SCAN && sony(virtual,name,vendor,product);
    }
    static boolean sony(boolean virtual,String name,int vendor,int product) {
        return !virtual && "SONY TV VRC 001".equals(name)
                && vendor==0x054c && product==0x0eae;
    }
    boolean down(int id,long time,int repeat,Request request) {
        if (device==id && start==time) return handled;
        if (repeat!=0) return false;
        device=id;
        start=time;
        handled=request.show();
        return handled;
    }
    boolean up(int id,long time) {
        if (device!=id || start!=time) return false;
        boolean consumed=handled;
        clear();
        return consumed;
    }
    void clear() {
        device=-1;
        start=-1;
        handled=false;
    }
}
