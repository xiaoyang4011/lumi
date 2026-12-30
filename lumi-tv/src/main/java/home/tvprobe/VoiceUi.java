package home.tvprobe;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.view.animation.PathInterpolator;
import android.widget.*;
import home.tvvoice.R;

/** Layout units are relative to a 960 x 540 canvas, including the TV safe area. */
final class VoiceUi {
    static final int PAPER=0xfffcfcfd, WHITE=0xffffffff, INK=0xff18191c,
            MID=0xff5e636b, SUB=0xff69717e, EDGE=0xffdcdee3, FAINT=0xfff1f2f5,
            BLUE=0xff205bda, OK=0xff149765, WARM=0xffa74a17;
    static final PathInterpolator EASE=new PathInterpolator(.2f,.8f,.2f,1);
    static int px(float u, float n) { return Math.round(n*u); }
    static boolean motion() { return ValueAnimator.areAnimatorsEnabled(); }
    static GradientDrawable box(float u,int fill,int radius,int line) {
        GradientDrawable g=new GradientDrawable();
        g.setCornerRadius(u*radius);
        g.setColor(fill);
        if (line!=0) g.setStroke(Math.max(1,px(u,.9f)),line);
        return g;
    }
    static void appear(View v,float offset,int duration) {
        appear(v,offset,duration,0);
    }
    static void appear(View v,float offset,int duration,int delay) {
        v.animate().cancel();
        if (!motion()) {v.setTranslationY(0); v.setAlpha(1); return;}
        v.setAlpha(0);
        v.setTranslationY(offset);
        v.animate().alpha(1).translationY(0).setStartDelay(delay).setDuration(duration).setInterpolator(EASE).start();
    }
    static void label(TextView v,CharSequence s) {
        if (!s.equals(v.getText())) v.setText(s);
    }
    static void configure(TextView t, float u,int size,int color,boolean strong) {
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX,u*size);
        t.setTypeface(Typeface.create(Typeface.DEFAULT,strong?550:400,false));
        t.setIncludeFontPadding(false);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
    }
    static class Stage extends FrameLayout {
        final float u;
        Stage(Context c,float unit) { super(c); u=unit; setClipChildren(false); }
        <T extends View> T put(T v,int x,int y,int w,int h) {
            LayoutParams lp=new LayoutParams(px(u,w),px(u,h));
            lp.leftMargin=px(u,x); lp.topMargin=px(u,y); addView(v,lp); return v;
        }
        void place(View v,int x,int y,int w,int h) {
            LayoutParams lp=(LayoutParams)v.getLayoutParams();
            if (lp.leftMargin==px(u,x) && lp.topMargin==px(u,y) && lp.width==px(u,w) && lp.height==px(u,h)) return;
            lp.leftMargin=px(u,x); lp.topMargin=px(u,y); lp.width=px(u,w); lp.height=px(u,h);
            v.setLayoutParams(lp);
        }
        TextView text(String value,int x,int y,int w,int h,int size,int color,boolean strong) {
            TextView v=put(new TextView(getContext()),x,y,w,h);
            configure(v,u,size,color,strong); v.setText(value); return v;
        }
        TextView center(int x,int y,int w,int h,int size,int color,boolean strong) {
            TextView t=text("",x,y,w,h,size,color,strong);
            t.setGravity(Gravity.CENTER); return t;
        }
        ImageView mark(int x,int y,int size) {
            ImageView v=put(new ImageView(getContext()),x,y,size,size);
            v.setImageResource(R.drawable.mark); return v;
        }
        Pill button(Symbol icon,String s,int x,int y,int w,int h,Runnable fn) {
            Pill b=put(new Pill(getContext(),u),x,y,w,h);
            b.show(icon,s); b.setOnClickListener(view->fn.run()); return b;
        }
        Pill row(Symbol icon,String s,int x,int y,int w,int h,Runnable fn) {
            Pill b=button(icon,s,x,y,w,h,fn);
            b.asRow();return b;
        }
    }

    enum Symbol {
        NONE, MIC, CHAT, SETTINGS, CLOSE, SEND, STOP, LEFT, RIGHT, CHECK, BELL,
        BUBBLES, SCREEN, ARROW, RETRY, PLAY, DOTS, PLUS, TRASH, INFO, CLOCK;
        void draw(Canvas c,Paint p,Path line,float x,float y,float size,int tint) {
            if (this==NONE) return;
            c.save(); c.translate(x-size/2,y-size/2); c.scale(size/24,size/24);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.85f);
            p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(tint); line.rewind();
            switch(this) {
                case MIC:
                    c.drawRoundRect(8.5f,2,15.5f,14.5f,3.5f,3.5f,p);
                    c.drawArc(5,4.5f,19,18.5f,0,180,false,p);
                    c.drawLine(12,18.5f,12,22,p); break;
                case BUBBLES:
                    c.drawArc(9,9,22,21,241,216,false,p);
                    // fall through
                case CHAT:
                    if (this==BUBBLES) c.scale(.82f,.82f);
                    line.moveTo(3,21); line.lineTo(4.3f,16.5f);
                    line.cubicTo(-1,7.5f,9,-.2f,16.8f,4);
                    line.cubicTo(26,9,20,23.3f,8,19.5f); line.close(); break;
                case SETTINGS:
                    c.drawCircle(12,12,3.3f,p);
                    for (int i=0;i<8;i++) {
                        for (int j=0;j<4;j++) {
                            double a=(i*45+j*11.25+5.625)*Math.PI/180.;
                            float d=j==1 || j==2?8.3f:10.3f;
                            float xx=12+d*(float)Math.cos(a), yy=12+d*(float)Math.sin(a);
                            if (i+j==0) line.moveTo(xx,yy); else line.lineTo(xx,yy);
                        }
                    }
                    line.close(); break;
                case CLOSE:
                    c.drawLine(6,6,18,18,p); c.drawLine(6,18,18,6,p); break;
                case SEND:
                    line.moveTo(5,11); line.lineTo(12,4); line.lineTo(19,11); c.drawLine(12,5,12,20,p); break;
                case STOP:
                    p.setStyle(Paint.Style.FILL); c.drawRoundRect(5,5,19,19,3,3,p); break;
                case LEFT: case RIGHT:
                    if (this==LEFT) c.scale(-1,1,12,12);
                    line.moveTo(9,5); line.lineTo(16,12); line.lineTo(9,19); break;
                case CHECK:
                    line.moveTo(4,12); line.lineTo(10,18); line.lineTo(20,6); break;
                case BELL:
                    line.moveTo(4,17); line.quadTo(6,15,6,10); line.cubicTo(6,1,18,1,18,10);
                    line.quadTo(18,15,20,17); line.close(); c.drawArc(10,18,14,22,30,120,false,p); break;
                case SCREEN:
                    c.drawRoundRect(2,4,22,17,2,2,p); c.drawLine(8,21,16,21,p);c.drawLine(12,17,12,21,p); break;
                case ARROW:
                    line.moveTo(9,5); line.lineTo(19,5); line.lineTo(19,15); c.drawLine(18,6,5,19,p); break;
                case RETRY:
                    c.drawArc(3.5f,3.5f,20.5f,20.5f,205,298,false,p);
                    line.moveTo(4,3);line.lineTo(4,9);line.lineTo(10,9);break;
                case PLAY:
                    line.moveTo(8,5);line.lineTo(19,12);line.lineTo(8,19);line.close();break;
                case DOTS:
                    p.setStyle(Paint.Style.FILL);for(int i=0;i<3;i++) c.drawCircle(5+7*i,12,1.6f,p);break;
                case PLUS:
                    c.drawLine(5,12,19,12,p);c.drawLine(12,5,12,19,p);break;
                case TRASH:
                    c.drawLine(4,6,20,6,p);c.drawLine(10,3,14,3,p);
                    line.moveTo(6,6);line.lineTo(7,21);line.lineTo(17,21);line.lineTo(18,6);break;
                case CLOCK:
                    c.drawCircle(12,12,9,p);line.moveTo(12,7);line.lineTo(12,12);line.lineTo(16,14);break;
                case INFO:
                    c.drawCircle(12,12,9,p);c.drawPoint(12,8,p);c.drawLine(12,12,12,16,p);break;
            }
            c.drawPath(line,p);c.restore();
        }
    }

    static final class Pill extends TextView {
        final float u;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path=new Path();
        private final TextPaint side=new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final ArgbEvaluator colors=new ArgbEvaluator();
        private Symbol icon=Symbol.NONE;
        private boolean row,plain;
        private String result="",project="";
        private float emphasis;
        private ValueAnimator focus;

        Pill(Context c,float unit) {
            super(c);u=unit;
            configure(this,u,16,INK,true);setGravity(Gravity.CENTER);
            setFocusable(true);setFocusableInTouchMode(true);
            setDefaultFocusHighlightEnabled(false);setId(View.generateViewId());
            setMinWidth(0);setMinHeight(0);
            setOnHoverListener((v,e)->{
                if (e.getAction()==MotionEvent.ACTION_HOVER_ENTER && isEnabled()) requestFocus();
                return false;
            });
            setOnFocusChangeListener((v,f)->emphasize(f));
            side.setTextSize(u*14);
        }
        void asRow() {row=true;setGravity(Gravity.START|Gravity.CENTER_VERTICAL);padding();}
        void borderless() {plain=true;invalidate();}
        void suffix(String name,String time) {
            result=time;
            project=TextUtils.ellipsize(name,side,131*u,TextUtils.TruncateAt.END).toString();
            padding(); invalidate();
        }
        private void padding() {
            if(row) setPadding(px(u,icon==Symbol.NONE?17:46),0,px(u,!project.isEmpty()?269:!result.isEmpty()?110:40),0);
            else setPadding(px(u,icon==Symbol.NONE||getText().length()==0?0:28),0,0,0);
        }
        void show(Symbol sym,String s) {
            if (icon==sym && TextUtils.equals(getText(),s)) return;
            icon=sym;setText(s);padding();invalidate();
        }
        void available(boolean value) {
            if (isEnabled()!=value) {setEnabled(value);setAlpha(value?1:.35f);}
        }
        private void emphasize(boolean on) {
            if (focus!=null) focus.cancel();
            float goal=on?1:0;
            if (!motion() || !isLaidOut()) { tint(goal);return; }
            focus=ValueAnimator.ofFloat(emphasis,goal);
            focus.setDuration(on?185:145);focus.setInterpolator(EASE);
            focus.addUpdateListener(a->tint((float)a.getAnimatedValue()));
            focus.start();
        }
        private void tint(float value) {
            emphasis=value;
            float scale=1+(row?.007f:.038f)*value;
            setScaleX(scale);setScaleY(scale);
            setTextColor((int)colors.evaluate(value,INK,WHITE));invalidate();
        }
        @Override public boolean onTouchEvent(MotionEvent ev) {
            if (ev.getActionMasked()==MotionEvent.ACTION_DOWN) requestFocus();
            return super.onTouchEvent(ev);
        }
        @Override protected void onDraw(Canvas c) {
            float w=getWidth(),h=getHeight(), r=row?u*12:h/2;
            boolean flat=plain || row;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor((int)colors.evaluate(emphasis,flat?0x0018191c:WHITE,INK));
            c.drawRoundRect(0,0,w,h,r,r,paint);
            if (!flat && emphasis<1) {
                paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(.9f*u);
                paint.setColor((int)colors.evaluate(emphasis,EDGE,INK));
                c.drawRoundRect(u/2,u/2,w-u/2,h-u/2,r,r,paint);
            }
            int tint=getCurrentTextColor();
            float iconX=row?25*u:getText().length()==0?w/2:
                (w-getPaint().measureText(getText().toString()))/2-4*u;
            icon.draw(c,paint,path,iconX,h/2,row?19*u:20*u,tint);
            if (row) {
                if (!result.isEmpty()) {
                    side.setColor((int)colors.evaluate(emphasis,SUB,0xffd8dbe1));
                    float y=h/2-(side.ascent()+side.descent())/2;
                    if (!project.isEmpty()) c.drawText(project,w-u*253,y,side);
                    c.drawText(result,w-u*17-side.measureText(result),y,side);
                } else {
                    Symbol.RIGHT.draw(c,paint,path,w-23*u,h/2,16*u,hasFocus()?WHITE:SUB);
                }
            }
            super.onDraw(c);
        }
        @Override public CharSequence getAccessibilityClassName() { return "android.widget.Button"; }
    }
}
