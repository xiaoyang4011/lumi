package home.tvprobe;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import home.tvvoice.R;
import static home.tvprobe.VoiceUi.*;

/** A small, GPU-drawn voice surface. No bitmap frames or screen-sized rendering pass. */
final class VoiceSphere extends View {
    enum Mode { REST, HEAR, THINK, SPEAK }
    private final Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mist=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint marks=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float u;
    private Fluid fluid;
    private final Shader simple;
    private final Matrix drift=new Matrix();
    private float radius,top;
    private int goal;
    private float energy,level,phase,speed=.52f;
    private long previous;
    private Mode mode=Mode.REST;
    private ValueAnimator transform;
    private boolean active;

    VoiceSphere(Context ctx,float unit) {
        super(ctx);u=unit;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        mist.setShader(new RadialGradient(0,0,1,new int[]{0x403a78e3,0x203a8aff,0x003a8aff},
                  new float[]{0,.46f,1},Shader.TileMode.CLAMP));
        simple=new RadialGradient(-.3f,-.46f,1.49f,
                new int[]{0xfffbffff,0xffbbeaff,0xff5dc8ff,0xff2166ff,0xff93acff},
                new float[]{0,.35f,.58f,.87f,1},Shader.TileMode.CLAMP);
        if (Build.VERSION.SDK_INT>=33) {
            try { fluid=new Fluid(ctx); }
            catch (Exception unavailable) { fluid=null; }
        }
        marks.setColor(WHITE);
        marks.setShadowLayer(3*u,0,u,0x52295caf);
    }
    // Keep the Android 13 API outside the class loaded by Android 12.
    @android.annotation.TargetApi(33)
    private static final class Fluid {
        final RuntimeShader shader;
        Fluid(Context ctx) throws java.io.IOException {
            try (InputStream in=ctx.getResources().openRawResource(R.raw.voice_sphere);
                 ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                byte[] buf=new byte[4096];
                for (int n;(n=in.read(buf))!=-1;) out.write(buf,0,n);
                shader=new RuntimeShader(new String(out.toByteArray(),StandardCharsets.UTF_8));
            }
        }
        void draw(Canvas c,Paint p,float r,float time,float strength) {
            shader.setFloatUniform("radius",r);
            shader.setFloatUniform("phase",time);
            shader.setFloatUniform("strength",strength);
            p.setShader(shader);
            float b=r*1.08f;
            c.drawRect(-b,-b,b,b,p);
        }
    }

    void setScene(Mode next,boolean compact,boolean tallReply,int volume) {
        mode=next;
        level=next==Mode.HEAR?Math.max(0,Math.min(1,(volume-12)/65f)):0;
        int size=tallReply?34:compact?41:next==Mode.HEAR?84:80;
        if (goal==size) return;
        goal=size;
        float toR=u*size, toY=u*(tallReply?37:compact?57:next==Mode.HEAR?107:112);
        if (transform!=null) transform.cancel();
        if (!motion() || radius==0 || !isLaidOut()) {radius=toR;top=toY;invalidate();return;}
        float startR=radius,startY=top;
        transform=ValueAnimator.ofFloat(0,1);
        transform.setDuration(410); transform.setInterpolator(EASE);
        transform.addUpdateListener(v->{
            float f=(float)v.getAnimatedValue();
            radius=startR+(toR-startR)*f; top=startY+(toY-startY)*f;
            invalidate();
        });
        transform.start();
    }
    void running(boolean flag) {
        if (active==flag) return;
        active=flag;previous=0;
        if (flag) invalidate();
    }
    @Override protected void onDetachedFromWindow() {
        if (transform!=null) transform.cancel();
        running(false);super.onDetachedFromWindow();
    }
    @Override protected void onDraw(Canvas c) {
        if (radius<1) return;
        long now=SystemClock.uptimeMillis();
        float dt=previous==0?0:Math.min(70,now-previous)/1000f;
        previous=now;
        boolean live=motion() && active;
        float tempo=mode==Mode.THINK?1.46f:mode==Mode.SPEAK?1.1f:mode==Mode.HEAR?.89f+energy:.47f;
        speed+=(tempo-speed)*Math.min(1,dt*4);
        energy+=(level-energy)*Math.min(1,dt*10);
        if(live) phase+=dt*speed;
        float r=radius*(1+(live?.014f*(float)Math.sin(phase*2.6)+energy*.075f:0));
        c.save();
        c.translate(getWidth()*.5f,top);
        c.save();
        c.translate(0,r*1.09f);c.scale(r*.91f,r*.145f);
        c.drawCircle(0,0,1,mist);c.restore();
        if (fluid!=null && c.isHardwareAccelerated()) fluid.draw(c,fill,r,phase,energy);
        else {
            drift.setRotate(26*(float)Math.sin(phase));
            drift.postScale(r,r);
            simple.setLocalMatrix(drift);fill.setShader(simple);c.drawCircle(0,0,r,fill);
        }
        if (mode==Mode.HEAR || mode==Mode.SPEAK) {
            float strength=mode==Mode.HEAR?energy:.45f;
            float w=r*.082f;
            for(int i=-2;i<=2;i++) {
                float x=i*r*.154f;
                float wave=.64f+.36f*(float)Math.sin(phase*9+i*1.7f);
                float h=w*.53f+r*(.09f+.34f*strength)*wave*(1-.21f*Math.abs(i));
                c.drawRoundRect(x-w/2,-h,x+w/2,h,w,w,marks);
            }
        }
        c.restore();
        if (live && isShown()) postInvalidateDelayed(mode==Mode.REST?24:12);
    }
}
