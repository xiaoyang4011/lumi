package home.tvprobe;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;
import okio.ByteString;
import okio.Buffer;

/** All connection ownership changes run on the main looper. No requests are replayed. */
final class DirectLink {
    static final Handler UI=new Handler(Looper.getMainLooper());
    private static SharedPreferences prefs;
    private static NsdManager nsd;
    private static Discovery scan;
    private static final Map<String,Host> found=new LinkedHashMap<>();
    private static volatile Host saved;
    private static volatile Control control;
    private static volatile boolean live;
    private static int retry=1;
    static String detail="";
    static JSONObject update;
    static Runnable changed;

    static final class Host {
        final String ip,pin;
        final int port;
        Host(String ip,int port,String pin) throws Exception {
            if (!ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") || !InetAddress.getByName(ip).isSiteLocalAddress()
                    || port<1024 || port>65535 || !pin.matches("[0-9a-f]{64}")) throw new IOException();
            this.ip=ip; this.port=port; this.pin=pin;
        }
        String label() { return "Lumi · "+pin.substring(0,4).toUpperCase(Locale.ROOT); }
    }
    static void start(Context app) {
        prefs=app.getSharedPreferences("secure-link",Context.MODE_PRIVATE);
        nsd=app.getSystemService(NsdManager.class);
        try { saved=new Host(prefs.getString("ip",""),prefs.getInt("port",0),prefs.getString("pin","")); }
        catch(Exception notPaired) { saved=null; }
        UI.post(DirectLink::connect);
    }
    static boolean online() { return live; }
    static Host host() { return saved; }
    static void remember(Host h) {
        if (saved!=null && !saved.pin.equals(h.pin)) return;
        prefs.edit().putString("ip",h.ip).putInt("port",h.port).putString("pin",h.pin).apply();
        saved=h;
        detail="";
        connect();
        refresh();
    }
    static void forget() {
        saved=null;
        prefs.edit().clear().apply();
        if (control!=null) control.close();
        BridgeProvider.target="";
        BridgeProvider.needsReview=false;
        TaskNotice.dismiss();
        try { LanSocket.forget(); } catch(Exception ignored) {}
        detail="";
        refresh();
    }
    private static void refresh() { if (changed!=null) changed.run(); }
    static Collection<Host> hosts() {return new ArrayList<>(found.values());}
    static void browse() {
        if (scan!=null || nsd==null || live) return;
        found.clear();
        try {
            scan=new Discovery();
            nsd.discoverServices("_lumi._tcp.",NsdManager.PROTOCOL_DNS_SD,scan);
            UI.postDelayed(restartScan,25000);
        } catch(RuntimeException ignored) {scan=null;}
    }
    private static final Runnable restartScan=()->{
        stopScan();
        if (!live && (saved!=null || changed!=null)) browse();
    };
    static void stopScan() {
        UI.removeCallbacks(restartScan);
        Discovery old=scan;
        scan=null;
        if (old!=null) try {nsd.stopServiceDiscovery(old);} catch(RuntimeException ignored) {}
    }
    private static final class Discovery implements NsdManager.DiscoveryListener {
        final Queue<NsdServiceInfo> queue=new ArrayDeque<>();
        boolean resolving;
        @Override public void onDiscoveryStarted(String type) {}
        @Override public void onDiscoveryStopped(String type) {}
        @Override public void onStartDiscoveryFailed(String type,int err) {
            UI.post(()->{ if (scan==this) {scan=null; detail="未能搜索局域网，请检查网络";refresh();} });
        }
        @Override public void onStopDiscoveryFailed(String type,int err) {}
        @Override public void onServiceLost(NsdServiceInfo info) {
            UI.post(()->{
                if (scan!=this) return;
                found.remove(info.getServiceName());
                refresh();
            });
        }
        @Override public void onServiceFound(NsdServiceInfo info) {
            UI.post(()->{
                if (scan!=this || queue.size()>12) return;
                queue.add(info);
                resolve();
            });
        }
        private void resolve() {
            if (scan!=this || resolving || queue.isEmpty()) return;
            resolving=true;
            try {
                nsd.resolveService(queue.remove(),new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo info,int err) {finish(null);}
                    @Override public void onServiceResolved(NsdServiceInfo info) {finish(info);}
                    void finish(NsdServiceInfo info) {
                        UI.post(()->{
                            resolving=false;
                            if (scan!=Discovery.this) return;
                            if (info!=null) accept(info);
                            resolve();
                        });
                    }
                });
            } catch(RuntimeException ignored) { resolving=false; }
        }
        void accept(NsdServiceInfo info) {
            try {
                if (!(info.getHost() instanceof Inet4Address) || found.size()>=12) return;
                Host h=new Host(info.getHost().getHostAddress(),info.getPort(),
                        new String(info.getAttributes().get("pin"),StandardCharsets.US_ASCII));
                found.put(info.getServiceName(),h);
                if (saved!=null && saved.pin.equals(h.pin) && !live &&
                        (!saved.ip.equals(h.ip) || saved.port!=h.port)) {
                    // A DNS-SD hint may change an address, never the pinned identity.
                    if (control!=null) control.close();
                    saved=h;
                    UI.post(DirectLink::connect);
                }
                refresh();
            } catch(Exception ignored) {}
        }
    }
    private static final Runnable retryTask=DirectLink::connect;
    private static void connect() {
        UI.removeCallbacks(retryTask);
        if (control!=null || saved==null) return;
        browse();
        Control next=new Control(saved);
        control=next;
        next.connect();
        UI.postDelayed(()->{if (control==next && !live) next.close();},9000);
    }
    private static final class Control extends LanSocket {
        private Thread writer;
        Control(Host h) { super(h,"/v1/link"); }
        @Override void rejected(String reason) {
            UI.post(()->{if (control==this) detail="Mac 已取消配对，请重新连接";});
        }
        @Override void state(String state,JSONObject msg) throws Exception {
            if (!state.equals("ready")) throw new IOException();
            UI.post(()->{
                if (ended() || this!=control || saved==null || live) return;
                live=true;
                retry=1;
                update=msg.optJSONObject("update");
                stopScan();
                remember(host);
                BridgeProvider.connectionChanged(true);
                writer=new Thread(this::write,"lumi-out");
                writer.start();
            });
        }
        private void write() {
            try {
                while (control==this && !ended()) {
                    BridgeProvider.Packet p=BridgeProvider.next();
                    try {
                        if (control!=this || ended()) return;
                        Buffer bytes=new Buffer().writeUtf8(p.header).write(p.pcm);
                        if (!send(bytes.readByteString())) return;
                    } finally { p.erase(); }
                }
            } catch(InterruptedException ignored) {
            } finally { close(); }
        }
        @Override void packet(ByteString b) throws Exception {
            if (control!=this || !live || b.size()>1100000) throw new IOException();
            BridgeProvider.reply(b.toByteArray());
        }
        @Override void disconnected() {
            UI.post(()->{
                if (this!=control) return;
                if (writer!=null) writer.interrupt();
                control=null;
                update=null;
                if (live) {
                    live=false;
                    BridgeProvider.connectionChanged(false);
                }
                if (saved!=null) {
                    browse();
                    UI.postDelayed(retryTask,retry*1000L);
                    retry=Math.min(12,retry*2);
                }
                refresh();
            });
        }
    }
}
