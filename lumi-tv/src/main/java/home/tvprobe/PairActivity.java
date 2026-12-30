package home.tvprobe;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.ArrayList;
import org.json.JSONObject;
import static home.tvprobe.VoiceUi.*;
import static home.tvprobe.VoiceUi.Symbol.*;

/** First run and Settings share the same connection page. */
public final class PairActivity extends Activity {
    private Stage page;
    private VoiceSphere sphere;
    private TextView title,subtitle,note;
    private Pill primary,secondary,extra;
    private Pair pair;
    private AppUpdate load;
    private String problem="";
    private int index;
    private boolean confirmForget,active,approved;
    private DirectLink.Host selected;
    private int version;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        android.util.DisplayMetrics m=getResources().getDisplayMetrics();
        float u=Math.min(m.widthPixels/960f,m.heightPixels/540f);
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(PAPER);
        page=new Stage(this,u);
        root.addView(page,new FrameLayout.LayoutParams(px(u,960),px(u,540),Gravity.CENTER));
        setContentView(root);
        page.mark(39,30,36);
        page.text("Lumi",82,26,125,43,23,INK,true);
        page.text("连接与更新   /   1.0",753,26,180,43,16,MID,false);
        sphere=page.put(new VoiceSphere(this,u),372,42,216,202);
        title=page.center(40,225,880,66,35,INK,true);
        subtitle=page.center(28,293,904,40,18,MID,false);
        primary=page.button(SCREEN,"连接 Mac",244,365,225,50,this::action);
        secondary=page.button(LEFT,"返回",491,365,225,50,this::other);
        extra=page.button(RETRY,"安装电视端更新",363,426,234,43,this::installUpdate);
        extra.borderless();
        note=page.center(35,480,890,35,15,SUB,false);
        try {version=getPackageManager().getPackageInfo(getPackageName(),0).versionCode;}
        catch(Exception ignored) {version=Integer.MAX_VALUE;}
        appear(page,12*u,280);
    }
    @Override protected void onResume() {
        super.onResume();
        active=true;
        sphere.running(true);
        DirectLink.changed=this::render;
        DirectLink.browse();
        render();
        primary.requestFocus();
    }
    @Override protected void onPause() {
        active=false;
        sphere.running(false);
        DirectLink.changed=null;
        cancelPair();
        if (load!=null) {load.close();load=null;}
        if (DirectLink.host()==null) DirectLink.stopScan();
        super.onPause();
    }
    @Override public void onBackPressed() {
        if (pair!=null || confirmForget) {cancelPair();confirmForget=false;render();return;}
        super.onBackPressed();
    }
    private void cancelPair() {
        Pair p=pair;
        pair=null;
        approved=false;
        if (p!=null) p.close();
    }
    private boolean newer() {
        return DirectLink.online() && DirectLink.update!=null && DirectLink.update.optInt("code")>version;
    }
    private void render() {
        if (!active) return;
        extra.setVisibility(android.view.View.GONE);
        if (load!=null) {
            label(title,"正在获取更新");
            label(subtitle,"安装前会核对应用签名，并由电视系统请你确认");
            primary.show(CLOSE,"取消下载");
            secondary.show(LEFT,"返回");
        } else if (confirmForget) {
            label(title,"解除与 Mac 的连接？");
            label(subtitle,"之后需在 Mac 也移除这台电视，再重新配对");
            primary.show(LEFT,"保留连接");
            secondary.show(TRASH,"解除配对");
        } else if (pair!=null) {
            label(title,pair.display==null?"正在连接…":pair.display.substring(0,3)+"  "+pair.display.substring(3));
            label(subtitle,approved?"等待 Mac 确认":pair.display==null?"请在 Mac 菜单栏允许配对":"核对 Mac 上的六位数字，两边相同才确认");
            primary.show(CHECK,approved?"已确认":"数字一致");
            secondary.show(CLOSE,"取消");
        } else if (DirectLink.host()!=null) {
            label(title,DirectLink.online()?"已连接 Mac":"正在重新连接");
            label(subtitle,DirectLink.online()?DirectLink.host().label()+"   ·   局域网加密直连":
                    DirectLink.detail.isEmpty()?"请保持 Mac 上的 Lumi 正在运行，并连接同一局域网":DirectLink.detail);
            primary.show(CHECK,"返回 Lumi");
            secondary.show(TRASH,"解除配对");
            if (newer()) extra.setVisibility(android.view.View.VISIBLE);
        } else {
            ArrayList<DirectLink.Host> hosts=new ArrayList<>(DirectLink.hosts());
            index=hosts.isEmpty()?0:index%hosts.size();
            selected=hosts.isEmpty()?null:hosts.get(index);
            label(title,selected==null?"连接你的 Mac":selected.label());
            label(subtitle,"同一局域网内，在 Mac 菜单栏点 Lumi，选择「允许配对」");
            primary.show(selected==null?RETRY:SCREEN,selected==null?"重新搜索":"开始配对");
            secondary.show(hosts.size()>1?RIGHT:LEFT,hosts.size()>1?"下一台 Mac":"返回");
        }
        label(note,!problem.isEmpty()?problem:DirectLink.host()==null?
                "只与你确认的 Mac 共享语音，电视不会保存录音":"按住语音键说话，松开发送。全局语音键和悬浮窗可在设置中开启");
    }
    private void action() {
        problem="";
        if (load!=null) {load.close();load=null;}
        else if (confirmForget) confirmForget=false;
        else if (pair!=null) {
            if (!approved && pair.display!=null) {
                try { pair.send(new JSONObject().put("allow",true)); approved=true; }
                catch(Exception e) {cancelPair();problem="配对超时，请重试";}
            }
        } else if (DirectLink.host()!=null) {finish();return;}
        else if (selected==null) {DirectLink.stopScan();DirectLink.browse();}
        else {
            Pair p=new Pair(selected);
            pair=p;
            p.connect();
            DirectLink.UI.postDelayed(()->{ if (pair==p) p.close(); },90000);
        }
        render();
    }
    private void other() {
        problem="";
        if (pair!=null) cancelPair();
        else if (confirmForget) {confirmForget=false; DirectLink.forget();DirectLink.browse();}
        else if (DirectLink.host()!=null && load==null) {confirmForget=true;primary.requestFocus();}
        else if (DirectLink.host()==null && DirectLink.hosts().size()>1) index++;
        else {finish();return;}
        render();
    }
    private void installUpdate() {
        if (newer()) {
            if (!getPackageManager().canRequestPackageInstalls()) {
                try {startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:"+getPackageName())));}
                catch(RuntimeException e) {problem="请在电视设置中允许 Lumi 安装应用";}
            } else {
                problem="";
                load=new AppUpdate(this,DirectLink.host(),DirectLink.update);
                load.connect();
            }
        }
        render();
    }
    void downloaded(AppUpdate from,boolean ok) {
        if (!active || from!=load) return;
        load=null;
        if (!ok || !from.install(this)) problem="更新未安装，请核对版本和应用签名";
        render();
    }
    private final class Pair extends LanSocket {
        String display;
        Pair(DirectLink.Host h) {super(h,"/v1/pair");}
        @Override void state(String state,JSONObject data) {
            runOnUiThread(()->{
                if (pair!=this || !active) return;
                if (state.equals("compare")) {display=code;render();}
                else if (state.equals("paired") && approved) {
                    cancelPair();
                    DirectLink.remember(host);
                    render();
                } else close();
            });
        }
        @Override void disconnected() {
            runOnUiThread(()->{
                if (pair==this) {
                    pair=null;
                    approved=false;
                    problem="配对未完成。请先在 Mac 允许配对，再核对两端数字";
                    render();
                }
            });
        }
    }
}
