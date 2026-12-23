package io.github.kurofunways.lyrics;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.zip.ZipFile;

public final class ClipActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Future<?> task;
    private File media;
    private VideoView video;
    private MediaController controller;
    private FrameLayout stage;
    private TextView status,title,counter;
    private Button play,replay,remove,previous,next;
    private LinearLayout controls;
    private boolean ready,resumed;
    private long position;
    private int generation;
    private String entry;
    private Uri document;
    private PlaybackSession session;
    private float downX,downY;
    private boolean tracking,swiping;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        document=getIntent().getData();
        session=PlaybackSession.get(getIntent().getStringExtra("playbackId"));
        entry=session==null?(state==null?getIntent().getStringExtra("entry"):state.getString("entry")):session.sequence.current();
        if(document==null||entry==null||entry.isEmpty()){finish();return;}
        position=state==null?Math.max(0,getIntent().getLongExtra("positionMs",0)):state.getLong("position",0);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(Cinema.BACKGROUND);
        root.setPadding(dp(16),dp(12),dp(16),dp(12));
        root.setOnApplyWindowInsetsListener((v,i)->{
            if(Build.VERSION.SDK_INT>=30){android.graphics.Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(dp(16)+a.left,dp(12)+a.top,dp(16)+a.right,dp(12)+a.bottom);}
            else v.setPadding(dp(16)+i.getSystemWindowInsetLeft(),dp(12)+i.getSystemWindowInsetTop(),dp(16)+i.getSystemWindowInsetRight(),dp(12)+i.getSystemWindowInsetBottom());
            return WindowInsets.CONSUMED;
        });
        setContentView(root);root.requestApplyInsets();
        Button back=Cinema.button(this,"‹  Voltar à análise",false);root.addView(back,new LinearLayout.LayoutParams(-1,dp(44)));back.setOnClickListener(v->finish());
        title=new TextView(this);title.setTextSize(17);title.setTextColor(Color.WHITE);title.setMaxLines(2);title.setPadding(0,dp(8),0,dp(4));root.addView(title);
        counter=new TextView(this);counter.setTextColor(0xffc7b9bf);counter.setTextSize(12);counter.setPadding(0,0,0,dp(6));root.addView(counter);
        stage=new FrameLayout(this);stage.setBackgroundColor(Color.BLACK);stage.setClickable(true);root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        status=new TextView(this);status.setTextColor(0xffc7b9bf);status.setTextSize(13);status.setPadding(0,dp(6),0,dp(6));root.addView(status);
        LinearLayout nav=new LinearLayout(this);root.addView(nav,new LinearLayout.LayoutParams(-1,dp(44)));
        previous=Cinema.button(this,"↓ Anterior",false);next=Cinema.button(this,"↑ Próximo",false);
        nav.addView(previous,new LinearLayout.LayoutParams(0,-1,1));
        LinearLayout.LayoutParams np=new LinearLayout.LayoutParams(0,-1,1);np.leftMargin=dp(8);nav.addView(next,np);
        previous.setOnClickListener(v->move(-1));next.setOnClickListener(v->move(1));
        controls=new LinearLayout(this);root.addView(controls,new LinearLayout.LayoutParams(-1,dp(44)));
        play=Cinema.button(this,"Reproduzir",true);controls.addView(play,new LinearLayout.LayoutParams(0,-1,1));
        replay=Cinema.button(this,"Desde o início",false);LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(0,-1,1);rp.leftMargin=dp(8);controls.addView(replay,rp);
        play.setOnClickListener(v->{if(!ready||video==null)return;if(video.isPlaying()){video.pause();play.setText("Reproduzir");}else{video.start();play.setText("Pausar");}});
        replay.setOnClickListener(v->{if(ready&&video!=null){video.seekTo(0);video.start();play.setText("Pausar");}});
        remove=Cinema.button(this,"Excluir clipe do ZIP",true);root.addView(remove,new LinearLayout.LayoutParams(-1,dp(48)));
        remove.setOnClickListener(v->deleteCurrent());
        load(entry,position);
    }
    private Uri currentDocument(){return ArchiveEdit.latest(session==null?document:session.owner.document());}
    private void move(int direction){
        if(session==null||!session.sequence.move(direction)){
            Toast.makeText(this,direction>0?"Último clipe":"Primeiro clipe",Toast.LENGTH_SHORT).show();return;
        }
        load(session.sequence.current(),0);
    }
    private void deleteCurrent(){
        if(entry==null)return;
        Uri uri=currentDocument();
        String parent=getIntent().getStringExtra("parentUri");
        if(parent==null||checkUriPermission(uri,android.os.Process.myPid(),android.os.Process.myUid(),android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            status.setText("Volte à biblioteca e escolha a pasta novamente para permitir edição.");return;
        }
        String removed=entry;
        if(session==null){
            android.content.Intent result=new android.content.Intent();result.putExtra("deleteEntry",removed);
            setResult(RESULT_OK,result);finish();return;
        }
        session.owner.delete(removed);
        String following=session.sequence.removeCurrent();
        if(following==null){finish();return;}
        load(following,0);
        Toast.makeText(this,"Exclusão na fila",Toast.LENGTH_SHORT).show();
    }
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent ev){
        if(stage==null||session==null)return super.dispatchTouchEvent(ev);
        int action=ev.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            Rect rect=new Rect();stage.getGlobalVisibleRect(rect);
            tracking=rect.contains((int)ev.getRawX(),(int)ev.getRawY());swiping=false;
            downX=ev.getRawX();downY=ev.getRawY();
        }else if(tracking&&action==MotionEvent.ACTION_MOVE){
            float dx=ev.getRawX()-downX,dy=ev.getRawY()-downY;
            if(!swiping&&Math.abs(dy)>dp(28)&&Math.abs(dy)>Math.abs(dx)*1.5f){
                MotionEvent cancel=MotionEvent.obtain(ev);cancel.setAction(MotionEvent.ACTION_CANCEL);super.dispatchTouchEvent(cancel);cancel.recycle();swiping=true;
            }
            if(swiping)return true;
        }else if(tracking&&action==MotionEvent.ACTION_UP){
            float dx=ev.getRawX()-downX,dy=ev.getRawY()-downY;
            boolean gesture=Math.abs(dy)>dp(72)&&Math.abs(dy)>Math.abs(dx)*1.3f;
            tracking=false;
            if(gesture||swiping){
                if(!swiping){MotionEvent cancel=MotionEvent.obtain(ev);cancel.setAction(MotionEvent.ACTION_CANCEL);super.dispatchTouchEvent(cancel);cancel.recycle();}
                swiping=false;
                if(gesture)move(dy<0?1:-1);
                return true;
            }
        }else if(action==MotionEvent.ACTION_CANCEL){tracking=false;swiping=false;}
        return super.dispatchTouchEvent(ev);
    }
    private void releaseClip(){
        generation++;
        if(task!=null){task.cancel(true);task=null;}
        ready=false;
        if(controller!=null){controller.hide();controller=null;}
        if(video!=null){video.stopPlayback();video=null;}
        if(stage!=null)stage.removeAllViews();
        if(media!=null){media.delete();media=null;}
    }
    private void load(String name,long start){
        releaseClip();entry=name;position=start;
        int epoch=generation;
        String lower=name.toLowerCase(Locale.ROOT);
        boolean image=lower.matches(".*\\.(jpg|jpeg|png|webp)$");
        title.setText(name);
        counter.setText(session==null?"Clipe individual":session.sequence.position()+" / "+session.sequence.size()+"  ·  ↑ Próximo  ↓ Anterior");
        previous.setEnabled(session!=null&&session.sequence.canMove(-1));next.setEnabled(session!=null&&session.sequence.canMove(1));
        controls.setVisibility(image?View.GONE:View.VISIBLE);
        play.setEnabled(false);replay.setEnabled(false);play.setText("Reproduzir");
        remove.setEnabled(true);
        status.setText("Preparando "+(image?"imagem":"clipe")+"...");
        if(!image&&!lower.matches(".*\\.(mp4|m4v|mkv|mov|webm|avi|3gp|ts|mpeg|mpg)$")){status.setText("Formato incompatível");return;}
        Uri source=currentDocument();Context context=getApplicationContext();
        task=worker.submit(()->{
            File result=null;
            try{
                synchronized(ArchiveEdit.SWAP_LOCK){result=prepare(context,ArchiveEdit.latest(source),name);}
                SceneIndex.check();File local=result;
                runOnUiThread(()->{
                    if(isDestroyed()||isFinishing()||epoch!=generation){local.delete();return;}
                    media=local;
                    if(image)showImage();else showVideo(epoch);
                });result=null;
            }catch(InterruptedException ignored){}
            catch(Exception ex){runOnUiThread(()->{if(!isDestroyed()&&!isFinishing()&&epoch==generation)status.setText("Não foi possível abrir: "+(ex.getMessage()==null?"formato incompatível":ex.getMessage()));});}
            finally{if(result!=null)result.delete();}
        });
    }
    private static File prepare(Context c,Uri document,String entry)throws Exception{
        ParcelFileDescriptor fd=null;ZipFile zip=null;File staged=null,output=null;
        try{
            try{fd=c.getContentResolver().openFileDescriptor(document,"r");if(fd!=null)zip=new ZipFile("/proc/self/fd/"+fd.getFd());}catch(Exception ignored){}
            if(zip==null){
                staged=File.createTempFile("clip-archive-",".zip",c.getCacheDir());
                try(InputStream in=c.getContentResolver().openInputStream(document);OutputStream out=new FileOutputStream(staged)){
                    if(in==null)throw new IOException("ZIP inacessível");
                    long free=c.getCacheDir().getUsableSpace()-SceneIndex.MAX_ENTRY-64L*1024*1024;
                    if(free<=0)throw new IOException("Espaço insuficiente");
                    ClipCopy.copy(in,out,Math.min(free,SceneIndex.MAX_STAGE));
                }
                zip=new ZipFile(staged);
            }
            if(c.getCacheDir().getUsableSpace()<SceneIndex.MAX_ENTRY+16L*1024*1024)throw new IOException("Espaço insuficiente para reprodução");
            String extension=entry.substring(entry.lastIndexOf('.')).toLowerCase(Locale.ROOT);
            output=File.createTempFile("clip-play-",extension,c.getCacheDir());
            ClipCopy.entry(zip,entry,output,SceneIndex.MAX_ENTRY);
            SceneIndex.check();
            File result=output;output=null;return result;
        }finally{
            if(zip!=null)try{zip.close();}catch(Exception ignored){}
            if(fd!=null)try{fd.close();}catch(Exception ignored){}
            if(staged!=null)staged.delete();if(output!=null)output.delete();
        }
    }
    private void showImage(){
        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;BitmapFactory.decodeFile(media.getPath(),opts);
        opts.inSampleSize=1;while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>2048)opts.inSampleSize*=2;
        opts.inJustDecodeBounds=false;
        Bitmap bitmap=null;
        try{bitmap=BitmapFactory.decodeFile(media.getPath(),opts);}
        catch(OutOfMemoryError ex){status.setText("Memória insuficiente para abrir a imagem.");return;}
        if(bitmap==null){status.setText("Imagem incompatível");return;}
        ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.FIT_CENTER);image.setImageBitmap(bitmap);stage.addView(image,new FrameLayout.LayoutParams(-1,-1));
        status.setText("Deslize para trocar de clipe.");
    }
    private void showVideo(int epoch){
        VideoView current=new VideoView(this);video=current;
        stage.addView(current,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        controller=new MediaController(this);current.setMediaController(controller);
        current.setOnPreparedListener(mp->{
            if(epoch!=generation||video!=current)return;
            ready=true;play.setEnabled(true);replay.setEnabled(true);
            int duration=current.getDuration();int seek=(int)Math.min(Math.max(0,position),duration>0?Math.max(0,duration-1):Integer.MAX_VALUE);
            if(seek>0)current.seekTo(seek);
            status.setText("Deslize para trocar de clipe · Toque para ver os controles.");
            if(resumed){current.start();play.setText("Pausar");}
        });
        current.setOnCompletionListener(mp->{if(epoch==generation&&video==current){play.setText("Reproduzir");status.setText("Clipe concluído · Deslize para o próximo.");}});
        current.setOnErrorListener((mp,what,extra)->{if(epoch==generation&&video==current){ready=false;play.setEnabled(false);replay.setEnabled(false);status.setText("Formato de vídeo incompatível com o Android.");}return true;});
        current.setVideoPath(media.getAbsolutePath());current.requestFocus();
    }
    @Override protected void onResume(){super.onResume();resumed=true;}
    @Override protected void onPause(){resumed=false;if(video!=null&&ready){position=video.getCurrentPosition();video.pause();play.setText("Reproduzir");}super.onPause();}
    @Override protected void onSaveInstanceState(Bundle out){out.putString("entry",entry);out.putLong("position",video!=null&&ready?video.getCurrentPosition():position);super.onSaveInstanceState(out);}
    @Override protected void onDestroy(){releaseClip();worker.shutdownNow();super.onDestroy();}
}
