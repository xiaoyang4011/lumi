package home.tvprobe;

import home.tvvoice.R;

import android.content.Context;
import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import org.json.JSONObject;
import static home.tvprobe.VoiceUi.*;

/** The corner window exists only for voice input and timed results. */
final class TaskNotice {
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final TaskNotice INSTANCE=new TaskNotice();
    private static final long LIFE=10000;
    private static final int WIDTH=376, INSET=21, BODY=WIDTH-2*INSET, PREVIEW_CHARS=48;
    private Stage root,card;
    private TextView title,line,hint;
    private Countdown timer;
    private VoiceSphere sphere;
    private boolean outside;
    private CharSequence temporary;
    private WindowManager windows;
    private PowerManager power;
    private String target="",level="";
    private long end;
    private final Runnable timerTick=this::tick;

    static boolean enabled(Context c) {
        return c.getSharedPreferences("tv",Context.MODE_PRIVATE).getBoolean("alerts",true);
    }
    static void set(Context c,boolean value) {
        c.getSharedPreferences("tv",Context.MODE_PRIVATE).edit().putBoolean("alerts",value).apply();
        if (!value) dismiss();
    }
    static void show(Context context, VoiceActivity foreground, JSONObject j) {
        if (enabled(context)) INSTANCE.present(context,foreground,j.optString("target"),
                j.optString("level"),j.optString("value","打开会话查看"),null);
    }
    static boolean interactive() {
        TaskNotice n=INSTANCE;
        return n.outside && n.root!=null && n.root.isShown() && n.root.isAttachedToWindow()
                && n.root.getWindowVisibility()==View.VISIBLE && n.power.isInteractive()
                && !n.root.getContext().getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()
                && (n.end==0 || SystemClock.elapsedRealtime()<n.end) && BridgeProvider.canUseCard();
    }
    static CharSequence temporaryAnswer() { return INSTANCE.temporary; }
    static void result(Context c,String kind,String text,CharSequence detail) {
        INSTANCE.present(c,null,BridgeProvider.target,kind,text,detail);
    }
    static String preview(String value) {
        if (value.codePointCount(0,value.length())<=PREVIEW_CHARS) return value;
        return value.substring(0,value.offsetByCodePoints(0,PREVIEW_CHARS)).trim()+"…";
    }
    static boolean live(Context c,String status,String caption,boolean listening) {
        return INSTANCE.progress(c,status,caption,listening);
    }
    static void volume(int percent) {
        if (INSTANCE.sphere!=null) INSTANCE.sphere.setScene(VoiceSphere.Mode.HEAR,true,false,percent);
    }
    static void dismiss() { INSTANCE.close(); }
    static boolean take() {
        boolean visible=INSTANCE.card!=null && SystemClock.elapsedRealtime()<INSTANCE.end;
        dismiss();
        return visible;
    }

    private static final class Countdown extends View {
        final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        final float u;
        int color;
        long remaining=LIFE;
        Countdown(Context c,float unit) {super(c);u=unit;}
        @Override protected void onDraw(Canvas c) {
            float x=getWidth()/2f,y=getHeight()/2f,d=x-2*u;
            pen.setStyle(Paint.Style.STROKE);pen.setStrokeWidth(2*u);
            pen.setStrokeCap(Paint.Cap.ROUND);pen.setColor(FAINT);
            c.drawCircle(x,y,d,pen);
            pen.setColor(color);
            c.drawArc(x-d,y-d,x+d,y+d,-90,360f*remaining/LIFE,false,pen);
            pen.setStyle(Paint.Style.FILL);pen.setColor(INK);pen.setTextAlign(Paint.Align.CENTER);pen.setTextSize(14*u);
            c.drawText(String.valueOf((remaining+999)/1000),x,y-(pen.ascent()+pen.descent())/2,pen);
        }
    }

    private boolean ensure(Context c,VoiceActivity activity) {
        power=c.getSystemService(PowerManager.class);
        if (!power.isInteractive() || c.getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) return false;
        if (card==null) {
            boolean system=Settings.canDrawOverlays(c);
            if (!system && (activity==null || !activity.hasWindowFocus())) return false;
            outside=system;
            Context ctx=system?c:activity;
            windows=ctx.getSystemService(WindowManager.class);
            android.util.DisplayMetrics m=ctx.getResources().getDisplayMetrics();
            float u=Math.min(m.widthPixels/960f,m.heightPixels/540f);
            root=new Stage(ctx,u);
            card=root.put(new Stage(ctx,u),12,12,WIDTH,94);
            card.setBackground(box(u,WHITE,21,EDGE));
            card.setElevation(5*u);
            // Keep D-pad focus in the program underneath. A pointer click on the
            // notification itself dismisses it, never an approval or a click-through.
            card.setOnClickListener(v->{ QuickVoice.interrupt(); dismiss(); });
            sphere=card.put(new VoiceSphere(ctx,.62f*u),10,11,72,72);
            title=card.text("",90,15,WIDTH-110,31,18,INK,true);
            line=card.text("",INSET,59,BODY,74,17,INK,false);
            line.setMaxLines(3);
            line.setLineSpacing(2*u,1);
            hint=card.text("",90,49,WIDTH-110,25,15,SUB,false);
            timer=card.put(new Countdown(ctx,u),WIDTH-54,13,34,34);
            WindowManager.LayoutParams p=new WindowManager.LayoutParams(px(u,WIDTH+24),px(u,118),
                    system?WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY:WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL|
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,PixelFormat.TRANSLUCENT);
            p.gravity=Gravity.TOP|Gravity.END;
            p.x=px(u,23);p.y=px(u,15);
            p.setTitle(c.getString(R.string.app_name)+" TV 10s");
            if (!system) p.token=activity.getWindow().getDecorView().getWindowToken();
            try {windows.addView(root,p);} catch (RuntimeException ex) {close();return false;}
            sphere.running(true);
            appear(card,-10*u,290);
        }
        return true;
    }
    private boolean resize(int height) {
        root.place(card,12,12,WIDTH,height);
        WindowManager.LayoutParams p=(WindowManager.LayoutParams)root.getLayoutParams();
        int size=px(card.u,height+24);
        if (p.height!=size) {
            p.height=size;
            try { windows.updateViewLayout(root,p); }
            catch (RuntimeException denied) {close();return false;}
        }
        return true;
    }
    private boolean progress(Context c,String status,String caption,boolean listening) {
        if (!ensure(c,null)) return false;
        MAIN.removeCallbacks(timerTick);
        end=0;level="live";temporary=null;
        target=BridgeProvider.target;
        if (!resize(94)) return false;
        card.place(sphere,10,11,72,72);
        sphere.setScene(listening?VoiceSphere.Mode.HEAR:VoiceSphere.Mode.THINK,true,false,0);
        card.place(title,90,15,WIDTH-110,31);
        card.place(hint,90,49,WIDTH-110,25);
        line.setVisibility(View.GONE);
        timer.setVisibility(View.GONE);
        label(title,"Lumi  ·  "+status);
        label(hint,caption);
        return true;
    }
    private void present(Context c,VoiceActivity activity,String nextTarget,String nextLevel,
                         String value,CharSequence detail) {
        if (!"done".equals(nextLevel) && !"error".equals(nextLevel) && !"confirm".equals(nextLevel)) return;
        if (card!=null && end>0 && (!nextTarget.equals(target) || !nextLevel.equals(level)
                || SystemClock.elapsedRealtime()>=end)) close();
        if (!ensure(c,activity)) return;
        if (end==0) end=SystemClock.elapsedRealtime()+LIFE;
        card.place(sphere,12,7,58,56);
        sphere.setScene(VoiceSphere.Mode.REST,true,true,0);
        card.place(title,74,14,WIDTH-140,31);
        line.setVisibility(View.VISIBLE);
        timer.setVisibility(View.VISIBLE);
        temporary=detail;
        target=nextTarget;level=nextLevel;
        boolean confirm="confirm".equals(level);
        timer.color=confirm || "error".equals(level)?WARM:BLUE;
        boolean done="done".equals(level);
        label(title,c.getString(R.string.app_name)+(confirm?"  ·  待确认":done?"  ·  已完成":"  ·  未完成"));
        label(hint,outside && activity==null && VoiceKeyService.enabled()?"按确定进入会话":
                !confirm && activity!=null && activity.hasWindowFocus()?"按住语音键继续":"按语音键查看");
        value=value.trim();
        if (done) value=preview(value);
        if (line.length()>0 && !value.contentEquals(line.getText())) appear(line,3*card.u,190);
        label(line,value);
        // Measure the actual font and wrapping. A short answer needs less space
        // over the video, and the three-line cap always leaves room for the hint.
        line.measure(View.MeasureSpec.makeMeasureSpec(px(card.u,BODY),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        int bodyHeight=Math.max(30,(int)Math.ceil(line.getMeasuredHeight()/card.u)+2);
        card.place(line,INSET,59,BODY,bodyHeight);
        card.place(hint,INSET,69+bodyHeight,BODY,24);
        if (!resize(107+bodyHeight)) return;
        MAIN.removeCallbacks(timerTick);
        tick();
    }
    private void tick() {
        if (card==null) return;
        long left=end-SystemClock.elapsedRealtime();
        if (left<=0 || !power.isInteractive() ||
            root.getContext().getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) { close(); return; }
        timer.remaining=left;timer.invalidate();
        boolean leaving=left<=240 && motion();
        if (leaving) {
            float f=left/240f;
            card.setAlpha(f);card.setTranslationY(-9*card.u*(1-f)*(1-f));
        }
        MAIN.postDelayed(timerTick,Math.min(leaving?16:left>500?200:50,left));
    }
    private void close() {
        MAIN.removeCallbacks(timerTick);
        if (root!=null) {
            card.animate().cancel();
            try { windows.removeViewImmediate(root); } catch (RuntimeException ignored) { }
            sphere.running(false);
            root=card=null; title=line=hint=null;timer=null;sphere=null;windows=null;
        }
        target=level="";end=0;outside=false;temporary=null;
    }
}
