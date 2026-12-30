package home.tvprobe;

import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.SpannedString;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.QuoteSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TabStopSpan;
import android.text.style.TypefaceSpan;
import android.widget.TextView;
import java.util.ArrayList;
import org.json.JSONArray;
import org.json.JSONObject;
import static home.tvprobe.VoiceUi.*;

/** Native, non-interactive formatting. Neither URLs nor HTML are interpreted. */
final class ReplyText {
    private static final int RANGE = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
    private static final class Table {}
    private static final class Block {}

    static CharSequence read(JSONObject packet) {
        String value=packet.optString("value","");
        JSONArray ranges=packet.optJSONArray("styles");
        if (ranges==null || ranges.length()==0) return value;
        SpannableStringBuilder text=new SpannableStringBuilder(value);
        for (int i=0;i<Math.min(320,ranges.length());i++) {
            JSONArray span=ranges.optJSONArray(i);
            if (span==null) continue;
            int a=span.optInt(0,-1),b=span.optInt(1,-1);
            if (a<0 || b<=a || b>value.length() || Character.isLowSurrogate(value.charAt(a))
                    || Character.isHighSurrogate(value.charAt(b-1))) continue;
            switch (span.optString(2)) {
                case "heading":
                    text.setSpan(new Block(),a,b,RANGE);
                    text.setSpan(new RelativeSizeSpan(1.12f),a,b,RANGE);
                    text.setSpan(new ForegroundColorSpan(INK),a,b,RANGE);
                    text.setSpan(new StyleSpan(Typeface.BOLD),a,b,RANGE);
                    break;
                case "strong":
                    text.setSpan(new StyleSpan(Typeface.BOLD),a,b,RANGE);
                    text.setSpan(new ForegroundColorSpan(INK),a,b,RANGE);
                    break;
                case "em": text.setSpan(new StyleSpan(Typeface.ITALIC),a,b,RANGE);break;
                case "s": text.setSpan(new StrikethroughSpan(),a,b,RANGE);break;
                case "link": case "marker":
                    text.setSpan(new ForegroundColorSpan(BLUE),a,b,RANGE);
                    break;
                case "code": case "pre":
                    text.setSpan(new TypefaceSpan("monospace"),a,b,RANGE);
                    text.setSpan(new RelativeSizeSpan(.92f),a,b,RANGE);
                    text.setSpan(new ForegroundColorSpan(0xff234575),a,b,RANGE);
                    text.setSpan(new BackgroundColorSpan(0xffeaf1fd),a,b,RANGE);
                    break;
                case "quote":
                    text.setSpan(new QuoteSpan(0xffa4bdeb,4,14),a,b,RANGE);
                    text.setSpan(new ForegroundColorSpan(SUB),a,b,RANGE);
                    break;
                case "table":
                    text.setSpan(new Block(),a,b,RANGE);
                    text.setSpan(new Table(),a,b,RANGE);
                    break;
            }
        }
        return new SpannedString(text);
    }

    /** Tab stops depend on the current font and viewport. Reflow wide rows instead
     * of allowing a column to be clipped outside the TV or the detail dialog. */
    static CharSequence fitTables(CharSequence value,TextPaint paint,int width) {
        if (!(value instanceof Spanned)) return value;
        Spanned rich=(Spanned)value;
        Table[] tables=rich.getSpans(0,rich.length(),Table.class);
        if (tables.length==0) return value;
        SpannableStringBuilder out=new SpannableStringBuilder(rich);
        for (Table table:tables) {
            int a=out.getSpanStart(table), b=out.getSpanEnd(table);
            out.removeSpan(table);
            int[] widths=new int[8];
            int columns=0,col=0,begin=a;
            for(int j=a;j<=b;j++) {
                char ch=j==b?'\n':out.charAt(j);
                if (ch!='\t' && ch!='\n') continue;
                if (col<widths.length)
                    widths[col]=Math.max(widths[col],(int)Math.ceil(Layout.getDesiredWidth(out,begin,j,paint)));
                columns=Math.max(columns,col+1);
                col=ch=='\t'?col+1:0;
                begin=j+1;
            }
            int gap=(int)Math.ceil(paint.getTextSize()*1.3);
            int total=(columns-1)*gap;
            for(int w:widths) total+=w;
            if (columns>widths.length || total>width-4) {
                for (int j=b-1;j>=a;j--) if (out.charAt(j)=='\t') out.replace(j,j+1,"  ·  ");
            } else {
                int x=0;
                for(int j=0;j<columns-1;j++) {
                    x+=widths[j]+gap;
                    out.setSpan(new TabStopSpan.Standard(x),a,b,RANGE);
                }
            }
        }
        return new SpannedString(out);
    }

    /** Page on actual line boundaries. Retain formatting across pages, never
     * split surrogate pairs or consume a line hidden behind an ellipsis. */
    static final class Pages {
        static final int FONT=20, LINES=5, WIDTH=784, HEIGHT=164, SHORT_HEIGHT=118;
        final CharSequence source;
        final ArrayList<CharSequence> items=new ArrayList<>();
        final ArrayList<Integer> insets=new ArrayList<>();
        final boolean left,tall;
        Pages(CharSequence raw, TextView body, float u) {
            source=raw;
            // Use the displayed font and spacing, leaving a little room for pixel rounding.
            TextPaint paint=new TextPaint(body.getPaint());
            int width=px(u,WIDTH-4);
            CharSequence value=fitTables(raw,paint,width);
            StaticLayout layout=StaticLayout.Builder.obtain(value,0,value.length(),paint,width)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false)
                    .setBreakStrategy(body.getBreakStrategy())
                    .setHyphenationFrequency(body.getHyphenationFrequency())
                    .setUseLineSpacingFromFallbacks(true)
                    .setLineSpacing(body.getLineSpacingExtra(),body.getLineSpacingMultiplier()).build();
            int count=layout.getLineCount();
            tall=count>3 || layout.getHeight()>px(u,SHORT_HEIGHT-1);
            int height=px(u,(tall?HEIGHT:SHORT_HEIGHT)-1);
            int[] keepThrough=new int[count];
            if (value instanceof Spanned) {
                Spanned rich=(Spanned)value;
                for (Block block:rich.getSpans(0,rich.length(),Block.class)) {
                    int start=layout.getLineForOffset(rich.getSpanStart(block));
                    int last=layout.getLineForOffset(rich.getSpanEnd(block)-1);
                    // Keep a heading with its first line of text, and a small table together.
                    boolean fits=last-start<LINES && layout.getLineBottom(last)-layout.getLineTop(start)<=height;
                    keepThrough[start]=Math.min(count-1, fits?Math.max(start+1,last):start+1);
                }
            }
            for (int first=0;first<count;) {
                int end=first;
                while(end+1<count && end-first+1<LINES &&
                        layout.getLineBottom(end+1)-layout.getLineTop(first)<=height) end++;
                for (int i=end;i>first;i--) if (keepThrough[i]>end) end=i-1;
                float longest=0;
                for(int i=first;i<=end;i++) longest=Math.max(longest,layout.getLineWidth(i));
                int a=layout.getLineStart(first),b=layout.getLineEnd(end);
                while (b>a && value.charAt(b-1)=='\n') b--;
                if (b>a) {
                    items.add(value.subSequence(a,b));
                    insets.add(Math.max(0,(int)((width-longest)/2)));
                }
                first=end+1;
            }
            if (items.isEmpty()) { items.add("");insets.add(0); }
            left=value.toString().indexOf('\n')>=0 || count>2;
        }
    }
}
