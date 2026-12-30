package home.tvprobe;

import android.widget.ScrollView;
import android.widget.FrameLayout;
import home.tvvoice.R;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import static home.tvprobe.VoiceUi.*;
import static home.tvprobe.VoiceUi.Symbol.*;

/** The picker holds short-lived Mac-issued choices. Approval keys are never derived from speech. */
final class ThreadUi {
    private final VoiceActivity activity;
    private final Handler main=new Handler(Looper.getMainLooper());
    private Dialog dialog;
    private String transaction="", shownRequest="";
    private JSONObject prompt;
    private String name="",project="",target="",state="idle";
    private CharSequence last="";
    private boolean syncing=true,openWhenReady;
    private final Runnable timeout=() -> {
        transaction="";
        closeDialog();
        tell("Mac 响应超时，请重新打开会话列表。");
    };

    ThreadUi(VoiceActivity a) { activity=a; }
    boolean selected() { return !target.isEmpty(); }
    boolean pending() { return prompt!=null; }
    boolean busy() { return selected() && !"idle".equals(state); }
    boolean isSyncing() { return syncing; }
    boolean blocking() { return dialog!=null && dialog.isShowing(); }
    String title() { return selected()?name:"临时问答"; }
    CharSequence last() { return last; }
    String status() {
        if (syncing) return "正在同步 Mac 会话…";
        if (pending()) return "等待你确认或选择";
        if ("confirm".equals(state)) return "请在 Mac 上确认";
        if ("external".equals(state)) return "Mac 会话尚未结束";
        if ("busy".equals(state)) return "Codex 正在处理";
        return selected()?"当前会话":"临时问答";
    }
    void tell(String s) { Toast.makeText(activity,s,Toast.LENGTH_SHORT).show(); }
    void closeDialog() {
        if (dialog!=null) { Dialog d=dialog; dialog=null; d.dismiss(); }
        shownRequest="";
    }
    void pause() {
        syncing=true;
        openWhenReady=false;
        main.removeCallbacksAndMessages(null);
        transaction="";
        closeDialog();
        prompt=null;
        last="";
    }
    void resume() {
        syncing=true;
        // A corner interaction can change the destination while the old page
        // is paused. Don't show its title or clear a restored temporary reply.
        if (!target.equals(BridgeProvider.target)) {
            name=project=target="";
            state="idle";
        }
        main.postDelayed(() -> {
            if (syncing) BridgeProvider.control("sync",0,"","");
        },1200);
    }
    void openNotice() {
        openWhenReady=true;
        if (!syncing) showDetail();
    }
    private void showDetail() {
        openWhenReady=false;
        if (pending()) request();
        else if (selected()) detail();
    }

    void receive(JSONObject msg) {
        String kind=msg.optString("kind");
        if ("tip".equals(kind)) {
            main.removeCallbacks(timeout); transaction="";
            closeDialog();
            tell(msg.optString("value")); return;
        }
        if ("catalog".equals(kind)) {
            if (!msg.optString("id").equals(transaction)) return;
            main.removeCallbacks(timeout); transaction="";
            display(msg); return;
        }
        String next=msg.optString("target","");
        boolean changed=!target.equals(next);
        target=next;
        name=msg.optString("title","");
        project=msg.optString("project","");
        state=msg.optString("state","idle");
        last=ReplyText.read(msg);
        prompt=msg.optJSONObject("prompt");
        syncing=false;
        if (!shownRequest.isEmpty() && (prompt==null || !shownRequest.equals(prompt.optString("request"))))
            closeDialog();
        boolean explicit="selected".equals(kind) && transaction.equals(msg.optString("id"));
        if ("selected".equals(kind)) {
            main.removeCallbacks(timeout); transaction="";
            closeDialog();
        }
        if (changed || explicit) activity.changedThread();
        if (openWhenReady) main.post(this::showDetail);
    }

    private void send(String op,int page,String req,String option) {
        if (!BridgeProvider.connected()) { tell("请先连接 Mac。"); return; }
        if (!transaction.isEmpty()) return;
        String id=BridgeProvider.control(op,page,req,option);
        if (id.isEmpty()) { tell("正在同步，请稍后再试。"); return; }
        if ("catalog".equals(op) || "choose".equals(op)) {
            transaction=id;
            main.removeCallbacks(timeout);
            main.postDelayed(timeout,20000);
            loading("catalog".equals(op)?"正在获取会话…":"正在连接会话…");
        }
    }
    private void remember(Dialog d) {
        closeDialog();
        dialog=d;
        d.setOnDismissListener(ignored -> {
            if (dialog==d) { dialog=null; shownRequest=""; }
        });
    }
    private float scale() {
        android.util.DisplayMetrics m=activity.getResources().getDisplayMetrics();
        return Math.min(m.widthPixels/960f,m.heightPixels/540f);
    }
    private Stage card() {
        Stage c=new Stage(activity,scale());
        c.setBackground(box(c.u,WHITE,23,0));
        c.setClipToOutline(true);
        return c;
    }
    private Dialog present(Stage c,int width,int height,View initial) {
        Dialog d=new Dialog(activity,R.style.Sheet);
        remember(d);
        d.setContentView(c);
        d.show();
        Window w=d.getWindow();
        w.setDimAmount(.23f);
        w.setLayout(px(c.u,width),px(c.u,height));
        if (initial!=null) initial.requestFocus();
        return d;
    }
    private void loading(String title) {
        String id=transaction;
        if (dialog!=null) {
            dialog.setOnCancelListener(v->{transaction="";main.removeCallbacks(timeout);});
        }
        main.postDelayed(()->{
            if (!id.equals(transaction) || activity.isFinishing()) return;
            Stage c=card();
            c.mark(25,20,34);
            c.text(title,76,13,232,48,17,INK,true);
            Dialog d=present(c,308,74,null);
            d.setOnCancelListener(v->{transaction="";main.removeCallbacks(timeout);});
        },500);
    }
    void list(int page) {
        TaskNotice.dismiss();
        send("catalog",page,"","");
    }

    private void display(JSONObject data) {
        JSONArray rows=data.optJSONArray("rows");
        int page=data.optInt("page");
        boolean more=data.optBoolean("more");
        Stage c=card();
        c.text(activity.getString(R.string.select_conversation),30,17,390,38,23,INK,true);
        TextView sort=c.text("最近更新",480,23,179,31,14,SUB,false);
        sort.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        Pill initial=null;
        int count=rows==null?0:Math.min(rows.length(),6);
        for(int i=0;i<count;i++) {
            JSONObject row=rows.optJSONObject(i);
            if (row==null) continue;
            String key=row.optString("key");
            if (key.isEmpty()) continue;
            Pill b=c.row(CHAT,row.optString("title"),15,66+i*49,660,46,()->send("choose",0,"",key));
            b.suffix(row.optString("project"),row.optString("when"));
            if (initial==null) initial=b;
        }
        if (initial==null) c.center(45,160,600,44,18,MID,false).setText("这一页还没有可继续的会话");
        c.put(new View(activity),31,370,628,1).setBackgroundColor(FAINT);
        Pill temp=c.button(PLUS,"临时问答",23,385,154,42,()->send("choose",0,"",""));
        temp.borderless();
        if (page>0 || more) {
            Pill prev=c.button(LEFT,"",493,385,41,41,()->list(page-1));
            prev.setContentDescription("上一页");prev.available(page>0);
            c.center(534,383,90,45,15,MID,true).setText("第 "+(page+1)+" 页");
            Pill next=c.button(RIGHT,"",624,385,41,41,()->list(page+1));
            next.setContentDescription("下一页");next.available(more);
        }
        Dialog d=present(c,690,444,initial==null?temp:initial);
        d.setOnKeyListener((dg,k,e)->{
            if (e.getAction()!=KeyEvent.ACTION_DOWN || e.getRepeatCount()!=0 || d.getCurrentFocus()==null) return false;
            if (d.getCurrentFocus().getTop()>=px(c.u,374)) return false;
            if (k==KeyEvent.KEYCODE_DPAD_RIGHT && more) { list(page+1); return true; }
            if (k==KeyEvent.KEYCODE_DPAD_LEFT && page>0) { list(page-1); return true; }
            return false;
        });
    }

    /** Shared reading and consent surface. Long prompts remain scrollable and are never ellipsized. */
    void panel(String eyebrow,String heading,CharSequence message,String no,Runnable onNo,
               String yes,Runnable onYes,boolean startPositive) {
        Stage c=card();
        float u=c.u;
        c.text(eyebrow,30,18,523,31,14,MID,false);
        TextView title=c.text(heading,29,55,524,36,21,INK,true);
        title.setMaxLines(3);
        int exact=View.MeasureSpec.EXACTLY;
        title.measure(View.MeasureSpec.makeMeasureSpec(px(u,524),exact),0);
        int titleHeight=Math.max(34,(int)Math.ceil(title.getMeasuredHeight()/u)+4);
        c.place(title,29,48,524,titleHeight);
        int top=titleHeight+61;
        TextView reading=new TextView(activity);
        configure(reading,u,17,MID,false);reading.setEllipsize(null);
        reading.setMaxLines(Integer.MAX_VALUE);
        reading.setText(ReplyText.fitTables(message,reading.getPaint(),px(u,518)));
        reading.setLineSpacing(4*u,1.08f);reading.setGravity(Gravity.START);
        reading.setTextIsSelectable(false); reading.setFocusable(false);
        reading.measure(View.MeasureSpec.makeMeasureSpec(px(u,518),exact),0);
        int length=(int)Math.ceil(reading.getMeasuredHeight()/u)+4;
        int height=Math.min(345-top,Math.max(35,length));
        ScrollView scroller=c.put(new ScrollView(activity),30,top,524,height);
        scroller.setPadding(0,0,px(u,6),0);
        scroller.addView(reading,new FrameLayout.LayoutParams(-1,-2));
        scroller.setFocusable(length>height);scroller.setScrollbarFadingEnabled(false);
        scroller.setVerticalScrollBarEnabled(length>height);
        scroller.setId(View.generateViewId());
        scroller.setOnFocusChangeListener((v,f)->reading.setTextColor(f?BLUE:MID));
        int y=top+height+24;
        Pill back=c.button(NONE,no,162,y,166,45,()->{closeDialog();if(onNo!=null)onNo.run();});
        Pill accept=c.button(NONE,yes,341,y,210,45,()->{
            Dialog before=dialog;
            onYes.run();
            if (dialog==before && transaction.isEmpty()) closeDialog();
        });
        back.setNextFocusRightId(accept.getId());accept.setNextFocusLeftId(back.getId());
        if (length>height) {
            accept.setNextFocusUpId(scroller.getId());back.setNextFocusUpId(scroller.getId());
            scroller.setNextFocusDownId(back.getId());
            c.text("↑  阅读全文",29,y,126,45,14,SUB,false);
        }
        present(c,580,y+69,startPositive?accept:back);
    }
    private void detail() {
        panel(status()+"   ·   "+project,title(),last.length()==0?
                (busy()?"任务仍在进行。可以返回观看节目，完成或需要确认时会提醒。":"按住语音键继续对话。"):last,
                "返回",null,"在 Mac 打开",()->send("onMac",0,"",""),false);
    }
    void inspect() {
        TaskNotice.dismiss();
        if (pending()) request(); else detail();
    }

    interface Pick {void select(int which);}
    void options(String heading,String[] names,Symbol[] icons,Pick pick) {
        Stage c=card();
        c.text(heading,29,17,458,39,22,INK,true);
        int count=names.length,h=Math.min(6,count)*51;
        ScrollView pane=c.put(new ScrollView(activity),12,67,496,h);
        // The parent Stage lets focused pills grow. Keep scrolled rows below the fixed title.
        pane.setClipBounds(new android.graphics.Rect(0,0,px(c.u,496),px(c.u,h)));
        pane.setVerticalScrollBarEnabled(count>6);
        Stage list=new Stage(activity,c.u);
        pane.addView(list,new FrameLayout.LayoutParams(-1,px(c.u,51*count)));
        Pill first=null;
        for (int i=0;i<count;i++) {
            final int n=i;
            Pill b=list.row(icons==null?NONE:icons[i],names[i],4,2+51*i,488,47,
                    ()->{closeDialog();pick.select(n);});
            if (i==0) first=b;
        }
        present(c,520,84+h,first);
    }

    private boolean current(String id) {return prompt!=null && id.equals(prompt.optString("request"));}
    private void request() {
        TaskNotice.dismiss();
        JSONObject p=prompt;
        if (p==null) return;
        String req=p.optString("request");
        JSONArray choices=p.optJSONArray("options");
        if (choices==null) return;
        String[] labels=new String[choices.length()+1];
        labels[0]="稍后处理";
        for(int n=0;n<choices.length();n++) labels[n+1]=choices.optJSONObject(n).optString("label");
        panel(title(),p.optString("label"),p.optString("question"),"稍后处理",null,"查看选项",()->{
            if (!current(req)) return;
            options("请选择操作",labels,null,at->{
                if(at==0 || !current(req))return;
                JSONObject choice=choices.optJSONObject(at-1);
                panel("确认本次选择",choice.optString("label"),p.optString("question"),"返回",null,"提交本次选择",()->{
                    if (current(req)) send("decision",0,req,choice.optString("key"));
                },false);
                shownRequest=req;
            });
            shownRequest=req;
        },false);
        shownRequest=req;
    }

    void settings() {
        boolean enabled=TaskNotice.enabled(activity),allowed=Settings.canDrawOverlays(activity);
        boolean spoken=SpokenReply.enabled(activity);
        String[] names={"连接 Mac 与更新","遥控器语音自检",enabled?"关闭会话提醒":"开启会话提醒",allowed?"悬浮窗权限  ·  已开启":"悬浮窗权限  ·  去授权",
            "试显示 10 秒提醒",spoken?"朗读回答  ·  已开启":"朗读回答  ·  已关闭",
            "选择普通麦克风","默认助手设置",VoiceKeyService.enabled()?"语音键优先  ·  已开启":"语音键优先  ·  去开启",
            selected()?"在 Mac 打开此会话":"清空临时对话","遥控器兼容性"};
        options("提醒与设置",names,new Symbol[]{SCREEN,MIC,BELL,SCREEN,CLOCK,PLAY,MIC,SETTINGS,MIC,selected()?ARROW:TRASH,INFO},
            i->{
                if (i==0) {activity.startActivity(new Intent(activity,PairActivity.class));return;}
                if (i==1) {activity.microphoneCheck();return;}
                switch(i-2) {
                    case 0: TaskNotice.set(activity,!enabled);tell(enabled?"提醒已关闭":"提醒已开启");break;
                    case 1:
                        try { activity.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                      Uri.parse("package:"+activity.getPackageName()))); }
                        catch (RuntimeException e) {tell("请从系统设置进入悬浮窗权限。");}
                        break;
                    case 2:
                        if(!enabled) { tell("请先开启提醒。"); break; }
                        try {TaskNotice.show(activity.getApplicationContext(),activity,new JSONObject()
                          .put("target",target).put("level","done").put("value","示例 · 测试已完成，详细结果可以在原会话里查看。")); }
                        catch(Exception ignored) { }
                        break;
                    case 3: SpokenReply.setEnabled(activity,!spoken);tell(spoken?"已关闭朗读":"已开启朗读");break;
                    case 4: activity.inputChoice();break;
                    case 5: activity.chooseRole();break;
                    case 6: voicePriority();break;
                    case 7: if (selected()) send("onMac",0,"",""); else activity.resetTemporary();break;
                    case 8: remoteInfo();break;
                }
            });
    }
    private void remoteInfo() {
        Stage c=card();
        c.text("遥控器兼容性",30,16,560,40,22,INK,true);
        c.text(RemoteProbe.tv(),30,56,560,30,15,MID,false);
        c.text((activity.roleHeld()?"✓":"○")+" 默认助手      "+(VoiceKeyService.enabled()?"✓":"○")+
                " 语音键优先      "+(activity.permission()?"✓":"○")+" 麦克风      "+
                (Settings.canDrawOverlays(activity)?"✓":"○")+" 悬浮窗",30,92,560,32,15,MID,false);
        c.put(new View(activity),30,137,560,1).setBackgroundColor(FAINT);
        TextView status=c.text(VoiceKeyService.enabled()?"按住语音键两秒再松开，请勿说话":"请先在设置中开启「语音键优先」",
                30,151,560,34,18,INK,true);
        TextView hardware=c.text("这里只检测按键。Lumi 不录音，不保存或上传按键信息。",30,190,560,60,15,MID,false);
        hardware.setMaxLines(2);
        TextView result=c.text("如果没有反应，系统可能未向 Lumi 提供语音键事件",30,251,560,32,15,BLUE,false);
        RemoteProbe probe=new RemoteProbe(status,hardware,result);
        Pill back=c.button(NONE,"返回",28,306,108,43,this::closeDialog);
        c.button(NONE,"清除社区授权",153,306,185,43,()->panel("遥控器兼容性","清除所有社区遥控器授权？",
                "重新使用社区配置时需要再次自检。索尼内置配置、系统权限与 Mac 配对均保留。",
                "取消",null,"清除授权",()->{ RemoteSetup.reset(activity);tell("社区授权已清除"); },false));
        c.button(MIC,"语音自检",370,306,220,43,()->{closeDialog();activity.microphoneCheck(probe.trial());});
        present(c,620,375,back);
    }
    private void voicePriority() {
        boolean active=VoiceKeyService.enabled();
        panel("语音键优先",active?"恢复应用内语音搜索？":"在其他应用中唤起 Lumi 小窗",
            active?"关闭后，部分应用会自行处理语音键。Lumi 仍保留默认助手设置。":
            activity.getString(R.string.voice_key_description)+"\n在系统无障碍设置中开启「Lumi · 语音键优先」。",
            "返回",null,active?"关闭优先":"打开无障碍设置",()->{
                try {
                    if (active) VoiceKeyService.disable();
                    else activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (RuntimeException e) {
                    tell("请在电视系统无障碍设置中管理「Lumi · 语音键优先」。");
                }
            },false);
    }
}
