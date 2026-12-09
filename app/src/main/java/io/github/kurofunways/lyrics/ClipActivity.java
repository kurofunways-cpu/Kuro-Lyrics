package io.github.kurofunways.lyrics;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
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
    private TextView status;
    private Button play, replay;
    private boolean ready, resumed, deleting;
    private long position;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        Uri document=getIntent().getData();
        String entry=getIntent().getStringExtra("entry");
        if(document==null || entry==null || entry.isEmpty()){finish();return;}
        position=state==null?Math.max(0,getIntent().getLongExtra("positionMs",0)):state.getLong("position",0);
        String lower=entry.toLowerCase(Locale.ROOT);
        boolean image=lower.matches(".*\\.(jpg|jpeg|png|webp)$");
        if(!image && !lower.matches(".*\\.(mp4|m4v|mkv|mov|webm|avi|3gp|ts|mpeg|mpg)$")){finish();return;}
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(Cinema.BACKGROUND);
        root.setPadding(dp(16),dp(12),dp(16),dp(12));
        root.setOnApplyWindowInsetsListener((v,i)->{
            if(Build.VERSION.SDK_INT>=30){android.graphics.Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(dp(16)+a.left,dp(12)+a.top,dp(16)+a.right,dp(12)+a.bottom);}
            else v.setPadding(dp(16)+i.getSystemWindowInsetLeft(),dp(12)+i.getSystemWindowInsetTop(),dp(16)+i.getSystemWindowInsetRight(),dp(12)+i.getSystemWindowInsetBottom());
            return WindowInsets.CONSUMED;
        });
        setContentView(root);root.requestApplyInsets();
        Button back=Cinema.button(this,"‹  Voltar à análise",false);root.addView(back,new LinearLayout.LayoutParams(-1,dp(48)));back.setOnClickListener(v->finish());
        TextView title=new TextView(this);title.setText(entry);title.setTextSize(18);title.setTextColor(Color.WHITE);title.setMaxLines(3);title.setPadding(0,dp(12),0,dp(8));root.addView(title);
        stage=new FrameLayout(this);stage.setBackgroundColor(Color.BLACK);root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        status=new TextView(this);status.setTextColor(0xffc7b9bf);status.setText("Preparando "+(image?"imagem":"clipe")+"...");status.setPadding(0,dp(10),0,dp(10));root.addView(status);
        if(!image){
            LinearLayout controls=new LinearLayout(this);root.addView(controls,new LinearLayout.LayoutParams(-1,dp(50)));
            play=Cinema.button(this,"Reproduzir",true);play.setEnabled(false);controls.addView(play,new LinearLayout.LayoutParams(0,-1,1));
            replay=Cinema.button(this,"Desde o início",false);replay.setEnabled(false);LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(0,-1,1);rp.leftMargin=dp(8);controls.addView(replay,rp);
            play.setOnClickListener(v->{if(!ready)return;if(video.isPlaying()){video.pause();play.setText("Reproduzir");}else{video.start();play.setText("Pausar");}});
            replay.setOnClickListener(v->{if(ready){video.seekTo(0);video.start();play.setText("Pausar");}});
        }
        Button remove=Cinema.button(this,"Excluir clipe do ZIP",true);
        root.addView(remove,new LinearLayout.LayoutParams(-1,dp(50)));
        remove.setEnabled(false);
        remove.setOnClickListener(v->{
            String parent=getIntent().getStringExtra("parentUri");
            if(parent==null || checkUriPermission(document,android.os.Process.myPid(),android.os.Process.myUid(),android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
                status.setText("Volte à biblioteca e escolha a pasta novamente para permitir edição.");return;
            }
            deleting=true;remove.setEnabled(false);back.setEnabled(false);
            if(video!=null){video.stopPlayback();ready=false;play.setEnabled(false);replay.setEnabled(false);}
            status.setText("Excluindo clipe e verificando ZIP...");
            worker.submit(()->{
                try{
                    Uri updated=ArchiveEdit.remove(getApplicationContext(),document,Uri.parse(parent),entry);
                    runOnUiThread(()->{
                        deleting=false;
                        android.content.Intent result=new android.content.Intent();
                        result.setData(updated);result.putExtra("deletedEntry",entry);
                        setResult(RESULT_OK,result);finish();
                    });
                }catch(Exception ex){runOnUiThread(()->{
                    deleting=false;back.setEnabled(true);remove.setEnabled(true);
                    status.setText("Falha na exclusão: "+ex.getMessage());
                });}
            });
        });
        Context context=getApplicationContext();
        task=worker.submit(()->{
            File result=null;
            try{
                result=prepare(context,document,entry);
                SceneIndex.check();
                File local=result;
                runOnUiThread(()->{
                    if(isDestroyed()||isFinishing()){local.delete();return;}
                    media=local;
                    if(image)showImage();else showVideo();
                    remove.setEnabled(true);
                });
                result=null;
            }catch(InterruptedException ignored){}
            catch(Exception ex){runOnUiThread(()->{if(!isDestroyed()&&!isFinishing())status.setText("Não foi possível abrir: "+(ex.getMessage()==null?"formato incompatível":ex.getMessage()));});}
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
        Bitmap bitmap=BitmapFactory.decodeFile(media.getPath(),opts);
        if(bitmap==null){status.setText("Imagem incompatível");return;}
        ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.FIT_CENTER);image.setImageBitmap(bitmap);stage.addView(image,new FrameLayout.LayoutParams(-1,-1));
        status.setText("Imagem original do ZIP");
    }
    private void showVideo(){
        video=new VideoView(this);stage.addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        controller=new MediaController(this);
        video.setMediaController(controller);
        video.setOnPreparedListener(mp->{
            ready=true;play.setEnabled(true);replay.setEnabled(true);
            int duration=video.getDuration();
            int seek=(int)Math.min(Math.max(0,position),duration>0?Math.max(0,duration-1):Integer.MAX_VALUE);
            if(seek>0)video.seekTo(seek);
            status.setText("Toque no vídeo para ver a barra de reprodução.");
            if(resumed){video.start();play.setText("Pausar");}else play.setText("Reproduzir");
        });
        video.setOnCompletionListener(mp->{play.setText("Reproduzir");status.setText("Clipe concluído. Reproduza novamente ou volte à análise.");});
        video.setOnErrorListener((mp,what,extra)->{ready=false;play.setEnabled(false);replay.setEnabled(false);status.setText("Este formato de vídeo não é compatível com o player Android.");return true;});
        video.setVideoPath(media.getAbsolutePath());video.requestFocus();
    }
    @Override protected void onResume(){super.onResume();resumed=true;}
    @Override protected void onPause(){resumed=false;if(video!=null&&ready){position=video.getCurrentPosition();video.pause();play.setText("Reproduzir");}super.onPause();}
    @Override protected void onSaveInstanceState(Bundle out){out.putLong("position",video!=null&&ready?video.getCurrentPosition():position);super.onSaveInstanceState(out);}
    @Override public void onBackPressed(){if(!deleting)super.onBackPressed();}
    @Override protected void onDestroy(){
        if(deleting)worker.shutdown();else{if(task!=null)task.cancel(true);worker.shutdownNow();}
        if(controller!=null)controller.hide();if(video!=null)video.stopPlayback();
        if(media!=null)media.delete();super.onDestroy();
    }
}
