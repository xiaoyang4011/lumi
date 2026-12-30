package home.tvprobe;

import android.app.PendingIntent;
import android.content.*;
import android.content.pm.*;
import java.io.*;
import java.util.Arrays;
import okio.ByteString;
import org.json.JSONObject;

/** Only an explicitly requested, newer same-signer package can reach the OS installer. */
final class AppUpdate extends LanSocket {
    private final PairActivity owner;
    private final JSONObject offered;
    private final File file;
    private FileOutputStream sink;
    private int count;
    private boolean valid;
    AppUpdate(PairActivity owner,DirectLink.Host host,JSONObject offered) {
        super(host,"/v1/update");
        this.owner=owner;
        this.offered=offered;
        file=new File(owner.getCacheDir(),"lumi-"+BridgeProvider.uuid()+".apk");
    }
    @Override synchronized void state(String state,JSONObject msg) throws Exception {
        if ("update".equals(state) && sink==null) {
            if (msg.getInt("size")!=offered.getInt("size") || msg.getInt("size")>24*1024*1024 ||
                    !msg.getString("sha").equals(offered.getString("sha"))) throw new IOException();
            sink=new FileOutputStream(file);
        } else if ("end".equals(state) && sink!=null && count==offered.getInt("size")) {
            sink.close();
            sink=null;
            java.security.MessageDigest hash=java.security.MessageDigest.getInstance("SHA-256");
            try(InputStream in=new FileInputStream(file)) {
                byte[] data=new byte[65536];
                for (int n;(n=in.read(data))>0;) hash.update(data,0,n);
            }
            PackageManager pm=owner.getPackageManager();
            int flags=PackageManager.GET_SIGNING_CERTIFICATES;
            PackageInfo old=pm.getPackageInfo(owner.getPackageName(),flags);
            PackageInfo next=pm.getPackageArchiveInfo(file.getAbsolutePath(),flags);
            valid=hex(hash.digest()).equals(offered.getString("sha")) && next!=null &&
                    old.packageName.equals(next.packageName) && next.getLongVersionCode()==offered.getInt("code")
                    && old.getLongVersionCode()<next.getLongVersionCode()
                    && Arrays.equals(old.signingInfo.getApkContentsSigners(),next.signingInfo.getApkContentsSigners());
            close();
        } else throw new IOException();
    }
    @Override synchronized void packet(ByteString bytes) throws IOException {
        if (sink==null || bytes.size()>65536 || (count+=bytes.size())>offered.optInt("size")) throw new IOException();
        bytes.write(sink);
    }
    @Override synchronized void disconnected() {
        if (sink!=null) try {sink.close();} catch(IOException ignored) {}
        DirectLink.UI.post(()->{
            try {owner.downloaded(this,valid);}
            finally {file.delete();}
        });
    }
    boolean install(Context c) {
        if (!valid) return false;
        PackageInstaller installer=c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params=new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(c.getPackageName());
        params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        int id=-1;
        try {
            id=installer.createSession(params);
            try(PackageInstaller.Session s=installer.openSession(id)) {
                try(InputStream in=new FileInputStream(file); OutputStream out=s.openWrite("base.apk",0,count)) {
                    byte[] block=new byte[65536];
                    for (int n;(n=in.read(block))>0;) out.write(block,0,n);
                    s.fsync(out);
                }
                Intent i=new Intent(c,Result.class);
                s.commit(PendingIntent.getBroadcast(c,id,i,PendingIntent.FLAG_MUTABLE).getIntentSender());
            }
            return true;
        } catch(Exception error) {
            if (id>=0) installer.abandonSession(id);
            return false;
        }
    }
    public static final class Result extends BroadcastReceiver {
        @Override public void onReceive(Context c,Intent intent) {
            if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS,-1)==PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent ui=intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (ui!=null) c.startActivity(ui.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        }
    }
}
