package home.tvprobe;

import home.tvvoice.R;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;
import home.tvprobe.ReplyText.Pages;
import static home.tvprobe.VoiceUi.*;
import static home.tvprobe.VoiceUi.Symbol.*;

/** Three persistent zones: destination, voice and text, remote controls. */
final class VoicePage extends Stage {
    final VoiceSphere sphere;
    final Pill action,second,gear,next,desktop,previous;
    final TextView network,heading,body,hint;
    private final View dot;
    private String scene="";
    private boolean expanded;
    private int rowKey=-1;
    private boolean online;
    private Pages pages;
    private int index;

    VoicePage(Context ctx,float unit,Runnable primary,Runnable choose,Runnable settings,Runnable advance,
              Runnable viewDesktop,Runnable returnToApp) {
        super(ctx,unit);
        mark(39,30,36);
        TextView brand=text(ctx.getString(R.string.app_name),82,26,123,43,23,INK,true);
        brand.setTypeface(Typeface.create(Typeface.DEFAULT,650,false)); brand.setLetterSpacing(-.038f);
        network=text("",731,29,126,37,15,MID,false);
        network.setGravity(Gravity.CENTER_VERTICAL|Gravity.END);
        dot=put(new View(ctx),761,44,7,7);
        gear=button(SETTINGS,"",875,27,42,42,settings);
        gear.borderless();gear.setContentDescription("提醒与设置");
        previous=button(LEFT,"返回上个应用",160,27,156,42,returnToApp);
        previous.setTextSize(TypedValue.COMPLEX_UNIT_PX,u*15);
        previous.setNextFocusRightId(gear.getId());
        previous.setNextFocusLeftId(previous.getId());
        gear.setNextFocusLeftId(previous.getId());

        sphere=put(new VoiceSphere(ctx,u),350,68,260,241);
        heading=center(95,181,770,37,16,SUB,true);
        body=center(90,278,780,56,31,INK,true);
        body.setFallbackLineSpacing(true);
        body.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        body.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        hint=center(65,334,830,36,17,MID,false);
        action=button(MIC,"普通麦克风",485,399,181,49,primary);
        second=button(CHAT,ctx.getString(R.string.select_conversation),282,399,185,49,choose);
        next=button(RIGHT,"下一页",690,399,135,49,advance);
        desktop=button(SCREEN,"Mac 桌面",405,399,155,49,viewDesktop);
        gear.setNextFocusDownId(second.getId());
        previous.setNextFocusDownId(second.getId());
        appear(this,10*u,350);
    }

    void allowReturn(boolean allow) {
        int visibility=allow?VISIBLE:GONE;
        if (previous.getVisibility()!=visibility) previous.setVisibility(visibility);
        int up=allow?previous.getId():gear.getId();
        for (Pill b:new Pill[]{action,second,next,desktop}) {
            if (b.getNextFocusUpId()!=up) b.setNextFocusUpId(up);
            if (b.hasFocus()) previous.setNextFocusDownId(b.getId());
        }
    }

    void connected(boolean yes) {
        if (network.length()>0 && online==yes) return;
        online=yes;
        label(network,yes?"Mac 已连接":"Mac 未连接");
        dot.setBackground(box(u,yes?OK:0xffa1a5ad,4,0));
        int w=Math.round(network.getPaint().measureText(network.getText().toString())/u);
        place(dot,857-w-15,44,7,7);
    }

    boolean hasPages() { return pages!=null && pages.items.size()>1; }
    boolean tallReply() { return pages!=null && pages.tall; }
    void advance() { if (hasPages()) index=(index+1)%pages.items.size(); }

    void content(String id,boolean compact,String title,CharSequence message,String help,boolean alert,boolean reading) {
        // Configure the actual TextView before measuring the first page of a reply.
        if (scene.isEmpty() || expanded!=compact || reading!=(pages!=null)) {
            body.setTextSize(TypedValue.COMPLEX_UNIT_PX,u*(reading?Pages.FONT:compact?23:31));
            body.setLineSpacing((reading?1.5f:2)*u,reading?1.02f:1.04f);
            body.setMaxLines(reading?Pages.LINES:compact?3:1);
            body.setTypeface(Typeface.create(Typeface.DEFAULT,compact?450:560,false));
            body.setLetterSpacing(compact?0:-.018f);
        }
        if (!reading) pages=null;
        else {
            if (pages==null || pages.source!=message) {
                pages=new Pages(message,body,u);
                index=0;
            }
            id+=pages.tall?".long":".short";
            message=pages.items.get(index);
            if (hasPages()) {
                title=(index+1)+" / "+pages.items.size()+"    ·    "+title;
                boolean last=index==pages.items.size()-1;
                next.show(last?RETRY:RIGHT,last?"第一页":"下一页");
                id+="."+index;
            }
        }
        boolean left=reading && pages.left;
        body.setGravity(left?Gravity.START|Gravity.CENTER_VERTICAL:Gravity.CENTER);
        int inset=left?pages.insets.get(index):0;
        if (body.getPaddingLeft()!=inset) body.setPadding(inset,0,0,0);
        boolean changed=!id.equals(scene);
        boolean shrinking=compact && !expanded;
        if (changed || expanded!=compact) {
            expanded=compact;
            boolean tall=tallReply();
            place(heading,95,tall?144:181,770,37);
            place(body,(960-Pages.WIDTH)/2,tall?184:compact?214:278,Pages.WIDTH,
                    tall?Pages.HEIGHT:compact?Pages.SHORT_HEIGHT:56);
            place(hint,65,tall?351:334,830,36);
            heading.setVisibility(compact?VISIBLE:GONE);
            heading.setTextColor(alert?WARM:SUB);
            hint.setTextColor(alert?WARM:MID);
        }
        label(heading,title);label(body,message);label(hint,help);
        if (changed && !scene.isEmpty()) {
            if (compact) appear(heading,7*u,220,shrinking?145:0);
            appear(body,10*u,270,shrinking?75:0);
            appear(hint,7*u,310);
        }
        scene=id;
    }

    void controls(boolean switchFirst,boolean page,boolean canSettings) {
        gear.available(canSettings);
        boolean single=action.getText().length()==0;
        int wa=single?0:Math.max(155,Math.round(action.getPaint().measureText(action.getText().toString())/u)+76);
        int wb=Math.max(135,Math.round(second.getPaint().measureText(second.getText().toString())/u)+76);
        int key=(((wa*512+wb)*2+(page?1:0))*2+(switchFirst?1:0))*2+(canSettings?1:0);
        if (rowKey==key) return;
        rowKey=key;
        boolean leavingPages=!page && next.hasFocus();
        int x=(960-wa-wb-(single?0:15)-(page?150:0)-(canSettings?170:0))/2;
        action.setVisibility(single?GONE:VISIBLE);
        next.setVisibility(page?VISIBLE:GONE);
        desktop.setVisibility(canSettings?VISIBLE:GONE);
        Pill[] order=switchFirst?new Pill[]{second,desktop,action,next}:new Pill[]{action,second,desktop,next};
        Pill first=null,prev=null;
        for(Pill b:order) {
            if (b.getVisibility()!=VISIBLE) continue;
            if(first==null) first=b;
            int width=b==action?wa:b==second?wb:b==next?135:155;
            place(b,x,399,width,49);
            x+=width+15;
            if(prev!=null) prev.setNextFocusRightId(b.getId());
            b.setNextFocusLeftId(prev==null?b.getId():prev.getId());
            b.setNextFocusRightId(b.getId());
            prev=b;
        }
        gear.setNextFocusDownId(first.getId());
        previous.setNextFocusDownId(first.getId());
        if ((leavingPages || !hasFocus()) && isLaidOut()) first.requestFocus();
    }
}
