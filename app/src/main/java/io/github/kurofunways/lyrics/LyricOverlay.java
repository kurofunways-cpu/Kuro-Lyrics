package io.github.kurofunways.lyrics;

import android.graphics.*;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.CanvasOverlay;

/** Burn synchronized words into every exported frame, independently of preview UI. */
@UnstableApi
final class LyricOverlay extends CanvasOverlay {
    private final RenderTimeline timeline;
    private final boolean center;
    private final TextPaint textPaint=new TextPaint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint box=new Paint(Paint.ANTI_ALIAS_FLAG);
    private String previous=null;
    private int width,height;
    private StaticLayout layout;
    LyricOverlay(RenderTimeline timeline,boolean center){
        super(true);this.timeline=timeline;this.center=center;
        textPaint.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        textPaint.setColor(Color.WHITE);box.setColor(0xB0000000);
    }
    @Override public void onDraw(Canvas canvas,long presentationTimeUs){
        String words=timeline.at(presentationTimeUs);
        canvas.drawColor(Color.TRANSPARENT,PorterDuff.Mode.CLEAR);
        int w=canvas.getWidth(),h=canvas.getHeight();
        if(words.trim().isEmpty())return;
        if(!words.equals(previous)||width!=w||height!=h){
            width=w;height=h;previous=words;
            int maxWidth=Math.max(1,(int)(w*.84f));
            float size=Math.max(1,Math.min(h*.055f,w*.068f));
            do{
                textPaint.setTextSize(size);
                textPaint.setShadowLayer(Math.max(1,size*.08f),0,Math.max(1,size*.035f),Color.BLACK);
                layout=StaticLayout.Builder.obtain(words,0,words.length(),textPaint,maxWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(true).build();
                if(layout.getHeight()<=h*.62f||size<=1)break;
                size=Math.max(1,size*.83f);
            }while(true);
        }
        float pad=Math.max(3,Math.min(w,h)*.012f),x=(w-layout.getWidth())/2f;
        float y=center?(h-layout.getHeight())/2f:h*.9f-layout.getHeight();
        y=Math.max(pad,y);
        canvas.drawRoundRect(x-pad,y-pad,x+layout.getWidth()+pad,y+layout.getHeight()+pad,pad,pad,box);
        canvas.save();canvas.translate(x,y);layout.draw(canvas);canvas.restore();
    }
}
