package home.tvprobe;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import static home.tvprobe.VoiceUi.*;

/** A view-only page. Its nonce exists only while this window is in front. */
public final class DesktopActivity extends Activity implements DesktopReader.Sink {
    private final Handler ui=new Handler(Looper.getMainLooper());
    private volatile String key="";
    private int index, displays=1, error;
    private long last;
    private boolean resumed;
    private Picture picture;
    private TextView message, badge;
    private float u;
    private FrameLayout root;
    private SurfaceView video;
    private DesktopReader.Target target;
    private volatile DesktopReader reader;
    private boolean jpegOnly;
    private volatile DesktopChannel channel;
    boolean isCurrent(DesktopReader r) { return r==reader && !r.finished; }
    private int frameWidth,frameHeight;
    boolean supportsVideo() { return target!=null; }
    volatile int frames;
    private final Runnable hide=()->badge.animate().alpha(0).setDuration(230).start();
    private final Runnable watchdog=new Runnable() {
        @Override public void run() {
            if (key.isEmpty()) return;
            long gap=SystemClock.elapsedRealtime()-last;
            if(gap>15000) {
                detach(); status("连接已暂停","按确定重试，或按返回退出");
                return;
            }
            if(gap>3900) status("正在重新连接…","请确认 Mac 已唤醒，且菜单栏中的 Lumi 正在运行");
            ui.postDelayed(this,600);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_SECURE);
        root=new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        picture=new Picture(this);
        root.addView(picture,new FrameLayout.LayoutParams(-1,-1));
        android.util.DisplayMetrics m=getResources().getDisplayMetrics();
        u=Math.min(m.widthPixels/960f,m.heightPixels/540f);
        message=new TextView(this);
        configure(message,u,20,WHITE,false);message.setMaxLines(5);message.setGravity(Gravity.CENTER);
        message.setLineSpacing(7*u,1);
        root.addView(message,new FrameLayout.LayoutParams(px(u,820),-2,Gravity.CENTER));
        badge=new TextView(this);
        configure(badge,u,15,WHITE,true);
        badge.setBackground(box(u,0xe627292d,22,0));
        badge.setPadding(px(u,21),px(u,11),px(u,21),px(u,11));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin=px(u,30);root.addView(badge,lp);
        setContentView(root);
        status("Mac 桌面","连接中…");
    }
    @Override protected void onResume() {super.onResume();resumed=true;if(hasWindowFocus()) begin();}
    @Override protected void onPause() {resumed=false;detach();super.onPause();}
    @Override protected void onStop() {super.onStop();if(!isFinishing())finish();}
    @Override protected void onDestroy() {detach();super.onDestroy();}
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if(focus) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN |
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            if(resumed && key.isEmpty()) begin();
        } else if(picture!=null) detach();
    }
    private void begin() {
        if(!resumed || !hasWindowFocus() || isFinishing() ||
                getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        detach();
        if(!jpegOnly) {
            video=new SurfaceView(this);
            video.setSecure(true);
            target=new DesktopReader.Target();
            video.getHolder().addCallback(target);
            root.addView(video,0,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        }
        key=BridgeProvider.uuid();frames=0;error=0;
        picture.zoom=1;picture.dx=picture.dy=0;
        last=SystemClock.elapsedRealtime();
        status("正在连接 Mac 桌面…","仅查看   ·   按返回退出");
        BridgeProvider.screen(this,key,index);
        channel=new DesktopChannel(this,key,!jpegOnly);
        new Thread(channel,"lumi-display-link").start();
        ui.postDelayed(watchdog,600);
    }
    private void detach() {
        if(!key.isEmpty()) {
            key="";
            BridgeProvider.screen(null,"",0);
        }
        if(channel!=null) { channel.close();channel=null; }
        stopReader();
        if(video!=null) {
            root.removeView(video);
            video=null;target=null;
        }
        ui.removeCallbacks(watchdog);ui.removeCallbacks(hide);
        badge.animate().cancel();badge.setAlpha(0);
        clearImage();
    }
    private void status(String title,String detail) {
        clearImage();badge.animate().cancel();badge.setAlpha(0);
        message.setVisibility(View.VISIBLE);label(message,title+"\n"+detail);
    }
    private void showTip() {
        String help=picture.zoom>1?"方向键移动":"确定键放大"+(displays>1?"   ·   左右切换屏幕":"");
        String name=displays>1?"屏幕 "+(index%displays+1)+" / "+displays:"Mac 桌面";
        if (frameWidth>0) name+="   "+frameWidth+" × "+frameHeight;
        else if (jpegOnly) name+="   JPEG";
        label(badge,name+"    "+Math.round(picture.zoom*100)+"%    ·    "+help+"    ·    返回退出");
        badge.animate().cancel();badge.setAlpha(1);
        ui.removeCallbacks(hide);ui.postDelayed(hide,picture.zoom==1?4200:1650);
    }
    @Override public boolean onKeyDown(int k,KeyEvent e) {
        if(k==KeyEvent.KEYCODE_BACK) {detach();finish();return true;}
        if(k==KeyEvent.KEYCODE_DPAD_CENTER || k==KeyEvent.KEYCODE_ENTER || k==KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if(e.getRepeatCount()!=0) return true;
            if(!hasImage()) {begin();return true;}
            picture.zoom=picture.zoom==1?1.6f:picture.zoom<2?2.5f:1;
            adjustImage();showTip();return true;
        }
        int x=k==KeyEvent.KEYCODE_DPAD_LEFT?-1:k==KeyEvent.KEYCODE_DPAD_RIGHT?1:0;
        int y=k==KeyEvent.KEYCODE_DPAD_UP?-1:k==KeyEvent.KEYCODE_DPAD_DOWN?1:0;
        if(x!=0 || y!=0) {
            if(!hasImage())return true;
            if(picture.zoom==1 && displays>1 && x!=0 && e.getRepeatCount()==0) {
                index=(index+x+displays)%displays;
                begin();
            } else {
                picture.dx-=x*picture.getWidth()*.125f;
                picture.dy-=y*picture.getHeight()*.125f;
                adjustImage();
                showTip();
            }
            return true;
        }
        return super.onKeyDown(k,e);
    }

    private boolean hasImage() { return frameWidth>0 || picture.frame!=null; }
    private void clearImage() {
        frameWidth=frameHeight=0;
        picture.clear();
        picture.setBackgroundColor(Color.BLACK);
    }
    private void adjustImage() {
        if (video==null || frameWidth==0) {picture.invalidate();return;}
        int width=picture.getWidth(),height=picture.getHeight();
        if(width<=0 || height<=0)return;
        float k=Math.min(width/(float)frameWidth,height/(float)frameHeight);
        int w=Math.round(frameWidth*k),h=Math.round(frameHeight*k);
        FrameLayout.LayoutParams params=(FrameLayout.LayoutParams)video.getLayoutParams();
        if (params.width!=w || params.height!=h) {
            params.width=w;params.height=h;
            video.setLayoutParams(params);
        }
        float zoom=picture.zoom;
        picture.dx=picture.limit(picture.dx,w*zoom-width);
        picture.dy=picture.limit(picture.dy,h*zoom-height);
        video.setScaleX(zoom); video.setScaleY(zoom);
        video.setTranslationX(picture.dx); video.setTranslationY(picture.dy);
    }
    private synchronized void stopReader() {
        DesktopReader old=reader;
        reader=null;
        if(old!=null)old.cancel();
    }

    synchronized DesktopReader startReader(String nonce,java.io.InputStream fd) throws FileNotFoundException {
        if(nonce.isEmpty() || !nonce.equals(key)) {
            try {fd.close();}catch(IOException ignored){}
            throw new FileNotFoundException();
        }
        stopReader();
        reader=new DesktopReader(fd,target,this);
        new Thread(reader,"lumi-screen").start();
        return reader;
    }
    private boolean live(DesktopReader sender) {
        return reader==sender && !key.isEmpty() && resumed && hasWindowFocus() && !isFinishing();
    }
    @Override public void fallback(DesktopReader sender) {
        ui.post(()->{
            if (live(sender) && !jpegOnly) {
                jpegOnly=true;
                begin(); // Never feed a delta frame to a new decoder or reuse an old nonce.
            }
        });
    }
    @Override public void frame(DesktopReader sender,int code,int count,Bitmap still,int w,int h) {
        ui.post(()->{
            if (live(sender)) receive(code,count,still,w,h);
        });
    }
    private void receive(int code,int count,Bitmap image,int w,int h) {
        last=SystemClock.elapsedRealtime();
        if(code==0) return;
        if(code<0) {
            if(error==code)return;
            error=code;
            switch(code) {
                case -1:status("正在连接 Mac 桌面…","仅查看   ·   按返回退出");break;
                case -2:status("需要 Mac 授权","在 Mac 菜单栏点击 Lumi，选择「授权屏幕录制」");break;
                case -3:status("Mac 已锁定或休眠","请先解锁 Mac，再按确定重试");break;
                case -4:status("桌面共享已暂停","请检查 Mac 菜单栏里的 Lumi，再按确定重试");break;
                default:status("暂时无法显示桌面","请检查 Mac 的屏幕录制权限，按确定重试");
            }
            return;
        }
        boolean first=!hasImage() || w!=frameWidth || h!=frameHeight;
        error=0;displays=count;
        frames++;
        if(first) {
            message.setVisibility(View.GONE);
            picture.setBackgroundColor(Color.TRANSPARENT);
            frameWidth=w;frameHeight=h;
            picture.frame=null;
        }
        if(image!=null) {picture.frame=image;picture.invalidate();}
        if(first) {adjustImage();showTip();}
    }

    private static final class Picture extends View {
        Bitmap frame;
        float zoom=1,dx,dy;
        final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.ANTI_ALIAS_FLAG);
        final RectF bounds=new RectF();
        Picture(Context c){super(c);}
        void clear() {frame=null;invalidate();}
        private float limit(float value,float extra) {
            float range=Math.max(0,extra*.5f);
            return Math.max(-range,Math.min(range,value));
        }
        @Override protected void onDraw(Canvas c) {
            Bitmap image=frame;if(image==null)return;
            float k=zoom*Math.min(getWidth()/(float)image.getWidth(),getHeight()/(float)image.getHeight());
            float w=image.getWidth()*k,h=image.getHeight()*k;
            dx=limit(dx,w-getWidth());dy=limit(dy,h-getHeight());
            bounds.set(0,0,w,h);
            bounds.offset((getWidth()-w)*.5f+dx,(getHeight()-h)*.5f+dy);
            c.drawBitmap(image,null,bounds,paint);
        }
    }
}
