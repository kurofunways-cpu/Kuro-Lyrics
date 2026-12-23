package io.github.kurofunways.lyrics;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;

/** Local, decorative cinema artwork. No cover lookup or archive access. */
final class Cinema {
    static final int BACKGROUND = 0xff0a090c;
    private static final int RED = 0xffb91e32;
    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
    static GradientDrawable round(Context c, int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(c, radius));
        return shape;
    }
    static Button button(Context c, String text, boolean primary) {
        Button b = new Button(c);
        b.setText(text); b.setAllCaps(false); b.setTextSize(15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},
                new int[]{0xffa29a9e, Color.WHITE}));
        int fill = primary ? RED : 0xff292127;
        GradientDrawable enabled = round(c, fill, 13);
        android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
        bg.addState(new int[]{-android.R.attr.state_enabled}, round(c, 0xff302a2e, 13));
        bg.addState(new int[]{}, enabled);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff), bg, round(c, Color.WHITE, 13)));
        b.setStateListAnimator(null);
        b.setMinHeight(0); b.setMinimumHeight(0); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setPadding(dp(c,12),0,dp(c,12),0);
        return b;
    }

    /** Stylized original scenery, painted with simple shapes; not actual anime covers. */
    static final class Scene extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private int seed;
        private Bitmap photo;
        private boolean hero;
        void setHero(boolean value){hero=value;invalidate();}
        void setPhoto(Bitmap bitmap) { if (photo != bitmap) { photo = bitmap; invalidate(); } }
        Scene(Context c, int seed) { super(c); this.seed = seed; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        void setSeed(int seed) { if (this.seed != seed) { this.seed = seed; invalidate(); } }
        private void polygon(Canvas c, int color, float... xy) {
            paint.setColor(color); paint.setShader(null);
            path.reset(); path.moveTo(xy[0], xy[1]);
            for (int i=2;i<xy.length;i+=2) path.lineTo(xy[i],xy[i+1]);
            path.close(); c.drawPath(path,paint);
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w=getWidth(), h=getHeight();
            if(w<=0 || h<=0) return;
            if (photo != null && !photo.isRecycled()) {
                float scale = Math.max(w/photo.getWidth(), h/photo.getHeight());
                float pw = photo.getWidth()*scale, ph = photo.getHeight()*scale;
                paint.setShader(null); paint.setColor(Color.WHITE); paint.setFilterBitmap(true);
                c.drawBitmap(photo, null, new RectF((w-pw)/2, (h-ph)/2, (w+pw)/2, (h+ph)/2), paint);
                if(hero){
                    paint.setShader(new LinearGradient(0,0,w,0,new int[]{0xf50a090c,0xa00a090c,0x220a090c},new float[]{0f,.52f,1f},Shader.TileMode.CLAMP));
                    c.drawRect(0,0,w,h,paint);paint.setShader(null);
                    paint.setShader(new LinearGradient(0,0,0,h,0x000a090c,0xe00a090c,Shader.TileMode.CLAMP));
                    c.drawRect(0,0,w,h,paint);paint.setShader(null);
                }
                return;
            }
            boolean banner = w > h*1.6f;
            int[] skies={0xff8c2839,0xff46366c,0xff245569,0xff75523e};
            int sky=skies[Math.floorMod(seed,skies.length)];
            paint.setShader(new LinearGradient(0,0,w,h,new int[]{0xff100c15,sky,0xff100c15},null,Shader.TileMode.CLAMP));
            c.drawRect(0,0,w,h,paint); paint.setShader(null);
            float moonX=w*(banner?.80f:.66f), moonY=h*.29f;
            paint.setColor(0xfff4b0a7); c.drawCircle(moonX,moonY,h*.19f,paint);
            polygon(c,0xff483044,0,h*.72f,w*.16f,h*.43f,w*.29f,h*.64f,w*.47f,h*.38f,w*.63f,h*.66f,w*.79f,h*.44f,w,h*.65f,w,h,0,h);
            polygon(c,0xff251a2a,0,h*.81f,w*.22f,h*.61f,w*.33f,h*.75f,w*.54f,h*.53f,w*.72f,h*.72f,w*.91f,h*.57f,w,h*.73f,w,h,0,h);
            paint.setColor(0xff110e17);
            for (int i=0;i<12;i++){
                float x=i*w/12f;
                float height=h*(.12f+Math.floorMod(seed+i*37,17)/100f);
                c.drawRect(x,h-height,x+w*.062f,h,paint);
            }
            paint.setShader(new LinearGradient(0,0,0,h,new int[]{0x000a090c,0x100a090c,0xff0a090c},new float[]{0f,.40f,1f},Shader.TileMode.CLAMP));
            c.drawRect(0,0,w,h,paint); paint.setShader(null);
            if(banner){
                paint.setShader(new LinearGradient(0,0,w,0,0xf20a090c,0x000a090c,Shader.TileMode.CLAMP));
                c.drawRect(0,0,w,h,paint); paint.setShader(null);
            } else {
                paint.setColor(0xfff0d7d9);
                paint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
                paint.setTextSize(h*.19f); paint.setTextAlign(Paint.Align.CENTER);
                c.drawText("ZIP",w*.5f,h*.87f,paint);
                paint.setTextAlign(Paint.Align.LEFT);
            }
        }
    }

    static final class ArchiveAdapter extends ArrayAdapter<String> {
        private final Handler ui = new Handler(Looper.getMainLooper());
        private final LruCache<String, Bitmap> photos = new LruCache<String, Bitmap>(8*1024*1024) {
            @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
        };
        private final java.util.Set<String> pending = new java.util.HashSet<>();
        private final java.util.Map<String,String> failed = new java.util.HashMap<>();
        private java.util.Map<String,String> ids = java.util.Collections.emptyMap();
        private Uri tree;
        private java.util.concurrent.ExecutorService covers = java.util.concurrent.Executors.newSingleThreadExecutor();
        private int generation;
        private Scene banner;
        private boolean bannerFilled, bannerFace;
        void setBanner(Scene scene){banner=scene;}
        ArchiveAdapter(Context c) { super(c, android.R.layout.simple_list_item_1, new ArrayList<String>()); }
        void closeCovers() {
            generation++;
            bannerFilled=false;bannerFace=false;
            if(banner!=null)banner.setPhoto(null);
            covers.shutdownNow();
            pending.clear(); failed.clear(); photos.evictAll();
            tree = null; ids = java.util.Collections.emptyMap();
        }
        void resetCovers() {
            closeCovers();
            covers = java.util.concurrent.Executors.newSingleThreadExecutor();
        }
        void setDocuments(Uri tree, java.util.Map<String,String> ids) {
            this.tree = tree; this.ids = new java.util.HashMap<>(ids);
        }
        private void requestCover(String path) {
            String id = ids.get(path);
            if (tree == null || id == null || photos.get(path) != null || failed.containsKey(path) || !pending.add(path)) return;
            final Uri document = DocumentsContract.buildDocumentUriUsingTree(tree, id);
            final int epoch = generation;
            final Context context = getContext().getApplicationContext();
            covers.execute(() -> {
                ZipPreview.Result result;
                try { result=ZipPreview.load(context, document); }
                catch(RuntimeException|OutOfMemoryError ex){result=new ZipPreview.Result(null,"Erro ao gerar prévia");}
                final ZipPreview.Result outcome=result;
                ui.post(() -> {
                    if (epoch != generation) {if(outcome.photo!=null)outcome.photo.recycle();return;}
                    pending.remove(path);
                    if (outcome.photo == null) failed.put(path,outcome.message); else {
                        photos.put(path,outcome.photo);
                        if(banner!=null && (!bannerFilled || (!bannerFace && outcome.face))){
                            banner.setPhoto(outcome.photo);bannerFilled=true;bannerFace=outcome.face;
                        }
                    }
                    notifyDataSetChanged();
                });
            });
        }
        private static final class Holder {
            Scene image; TextView name, subtitle;
        }
        @Override public boolean isEnabled(int position) { return false; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            Context c=getContext();
            Holder holder;
            if(recycled==null){
                LinearLayout outer=new LinearLayout(c);
                outer.setOrientation(LinearLayout.VERTICAL);
                outer.setPadding(0,0,0,dp(c,8));
                LinearLayout card=new LinearLayout(c);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setPadding(dp(c,10),dp(c,9),dp(c,12),dp(c,9));
                GradientDrawable bg=round(c,0xff191519,14);
                bg.setStroke(dp(c,1),0xff2e242b);
                card.setBackground(bg);
                outer.addView(card,new LinearLayout.LayoutParams(-1,-2));
                holder=new Holder();
                holder.image=new Scene(c,0);
                holder.image.setBackground(round(c,0xff38222b,8));
                holder.image.setClipToOutline(true);
                card.addView(holder.image,new LinearLayout.LayoutParams(dp(c,90),dp(c,58)));
                LinearLayout text=new LinearLayout(c);
                text.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams textParams=new LinearLayout.LayoutParams(0,-2,1);
                textParams.leftMargin=dp(c,12);
                card.addView(text,textParams);
                holder.name=new TextView(c); holder.name.setTextColor(0xfff7f2f4); holder.name.setTextSize(15);
                holder.name.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
                holder.name.setMaxLines(3); holder.name.setEllipsize(TextUtils.TruncateAt.END);
                text.addView(holder.name);
                holder.subtitle=new TextView(c); holder.subtitle.setTextColor(0xffad9da6); holder.subtitle.setTextSize(12);
                holder.subtitle.setMaxLines(2); holder.subtitle.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams sub=new LinearLayout.LayoutParams(-1,-2); sub.topMargin=dp(c,5);
                text.addView(holder.subtitle,sub);
                outer.setTag(holder); recycled=outer;
            }else holder=(Holder)recycled.getTag();
            String full=getItem(position);
            if(full==null) full="";
            int slash=full.lastIndexOf('/');
            holder.name.setText(full.substring(slash+1));
            holder.subtitle.setText(failed.containsKey(full) ? failed.get(full) : photos.get(full) != null ? (slash>=0 ? "ZIP · "+full.substring(0,slash) : "Pacote de animações") : "Buscando prévia...");
            holder.image.setSeed(full.hashCode());
            holder.image.setPhoto(photos.get(full));
            requestCover(full);
            recycled.setContentDescription(full);
            return recycled;
        }
    }
}
