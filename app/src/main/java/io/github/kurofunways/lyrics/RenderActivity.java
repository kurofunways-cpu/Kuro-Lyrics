package io.github.kurofunways.lyrics;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Effect;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.OverlayEffect;
import androidx.media3.effect.Presentation;
import androidx.media3.effect.TextureOverlay;
import androidx.media3.transformer.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Local export to private staging, then user selects the MP4 destination. */
@UnstableApi
public final class RenderActivity extends Activity {
    private static final int SAVE_MP4=42;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Transformer transformer;
    private File temp,background;
    private Uri source;
    private String filename,lyrics;
    private int duration;
    private TextView status,details;
    private ProgressBar progress;
    private Button save,back;
    private boolean running,complete,copying,closed;
    private Future<?> task;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private static final class Info {
        final boolean video,audio;final int width,height;final long duration;
        Info(boolean v,boolean a,int w,int h,long d){video=v;audio=a;width=w;height=h;duration=d;}
    }
    private static int number(String value){try{return Integer.parseInt(value);}catch(Exception ex){return 0;}}
    private Info inspect(Uri uri)throws Exception{
        MediaMetadataRetriever r=new MediaMetadataRetriever();
        try{
            r.setDataSource(this,uri);
            boolean v="yes".equals(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO));
            boolean a="yes".equals(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO));
            int w=number(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int h=number(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            int rotation=number(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if(rotation==90||rotation==270){int swap=w;w=h;h=swap;}
            long d=Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            if(d<=0||(!v&&!a))throw new IOException("Arquivo sem áudio ou vídeo válido.");
            return new Info(v,a,w,h,d);
        }finally{try{r.release();}catch(Exception ignored){}}
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        source=getIntent().getData();lyrics=getIntent().getStringExtra("lyrics");duration=getIntent().getIntExtra("duration",0);
        filename=getIntent().getStringExtra("filename");if(filename==null)filename="Kuro-Lyrics.mp4";
        LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setBackgroundColor(Cinema.BACKGROUND);root.setPadding(dp(16),dp(12),dp(16),dp(12));
        root.setOnApplyWindowInsetsListener((v,i)->{
            if(Build.VERSION.SDK_INT>=30){android.graphics.Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(dp(16)+a.left,dp(12)+a.top,dp(16)+a.right,dp(12)+a.bottom);}
            else v.setPadding(dp(16)+i.getSystemWindowInsetLeft(),dp(12)+i.getSystemWindowInsetTop(),dp(16)+i.getSystemWindowInsetRight(),dp(12)+i.getSystemWindowInsetBottom());
            return WindowInsets.CONSUMED;
        });
        setContentView(root);root.requestApplyInsets();
        TextView title=new TextView(this);title.setText("Gerar vídeo MP4");title.setTextColor(Color.WHITE);title.setTextSize(25);title.setTypeface(null,android.graphics.Typeface.BOLD);root.addView(title);
        details=new TextView(this);details.setTextColor(0xffc7b9bf);details.setText("Letra sincronizada · processamento local");details.setPadding(0,dp(10),0,dp(16));root.addView(details);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);progress.setIndeterminate(true);root.addView(progress,new LinearLayout.LayoutParams(-1,dp(12)));
        status=new TextView(this);status.setTextColor(Color.WHITE);status.setTextSize(16);status.setText("Preparando mídia…");status.setPadding(0,dp(12),0,dp(12));root.addView(status);
        save=Cinema.button(this,"Salvar MP4",true);root.addView(save,new LinearLayout.LayoutParams(-1,dp(52)));save.setEnabled(false);save.setOnClickListener(v->chooseDestination());
        back=Cinema.button(this,"Cancelar e voltar",false);LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(-1,dp(48));bp.topMargin=dp(8);root.addView(back,bp);back.setOnClickListener(v->onBackPressed());
        if(source==null||lyrics==null||duration<=0){fail("Projeto incompleto.");return;}
        running=true;getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try{
            // A previous process may have been killed without cleanup. Only old private staging files.
            File dir=new File(getCacheDir(),"lyric-render");if(!dir.mkdirs()&&!dir.isDirectory())throw new IOException("Cache indisponível.");
            File[] old=dir.listFiles();if(old!=null)for(File file:old)if(System.currentTimeMillis()-file.lastModified()>86400000L)file.delete();
            if(dir.getUsableSpace()<128L*1024*1024)throw new IOException("Espaço livre insuficiente para gerar o vídeo.");
            temp=File.createTempFile("render-",".mp4",dir);if(!temp.delete())throw new IOException("Cache indisponível.");
            background=File.createTempFile("background-",".png",dir);
        }catch(Exception ex){fail(message(ex));return;}
        task=worker.submit(()->{
            try{
                Info info=inspect(source);
                if(Math.abs(info.duration-duration)>1500)throw new IOException("A duração do arquivo mudou. Volte e confira as marcações.");
                RenderTimeline timeline=new RenderTimeline(lyrics,Math.min(info.duration,(long)duration));
                if(!info.video){
                    Bitmap black=Bitmap.createBitmap(1280,720,Bitmap.Config.ARGB_8888);
                    try(FileOutputStream out=new FileOutputStream(background)){
                        black.eraseColor(Color.BLACK);if(!black.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("Falha ao criar fundo.");
                    }finally{black.recycle();}
                }
                runOnUiThread(()->{if(!closed)startExport(info,timeline);});
            }catch(Exception ex){runOnUiThread(()->{if(!closed)fail(message(ex));});}
            finally{if(closed&&background!=null)background.delete();}
        });
    }
    private void startExport(Info info,RenderTimeline timeline){
        try{
            ArrayList<Effect> visual=new ArrayList<>();
            if(info.video&&info.width>0&&info.height>0&&Math.max(info.width,info.height)>1280){
                int h=Math.max(2,((int)Math.round(info.height*1280.0/Math.max(info.width,info.height)))&~1);
                visual.add(Presentation.createForHeight(h));
            }
            visual.add(new OverlayEffect(Collections.<TextureOverlay>singletonList(new LyricOverlay(timeline,!info.video))));
            Effects effects=new Effects(Collections.emptyList(),visual);
            MediaItem original=MediaItem.fromUri(source);
            Composition.Builder composition;
            if(info.video){
                EditedMediaItem item=new EditedMediaItem.Builder(original).setEffects(effects).build();
                composition=new Composition.Builder(new EditedMediaItemSequence.Builder(item).build());
            }else{
                MediaItem still=new MediaItem.Builder().setUri(Uri.fromFile(background)).setMimeType(MimeTypes.IMAGE_PNG).setImageDurationMs(info.duration).build();
                EditedMediaItem image=new EditedMediaItem.Builder(still).setFrameRate(30).setEffects(effects).build();
                EditedMediaItem audio=new EditedMediaItem.Builder(original).setRemoveVideo(true).build();
                composition=new Composition.Builder(new EditedMediaItemSequence.Builder(image).build(),new EditedMediaItemSequence.Builder(audio).build());
            }
            transformer=new Transformer.Builder(this).setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC).setPortraitEncodingEnabled(true)
                .addListener(new Transformer.Listener(){
                    @Override public void onCompleted(Composition c,ExportResult r){
                        if(closed)return;
                        if(r.videoFrameCount<=0||r.videoMimeType==null||(info.audio&&r.audioMimeType==null)||!temp.isFile()||temp.length()==0){
                            fail("O arquivo gerado não contém todas as faixas esperadas.");return;
                        }
                        running=false;complete=true;transformer=null;handler.removeCallbacks(poll);progress.setIndeterminate(false);progress.setProgress(100);
                        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                        status.setText("Vídeo pronto! Escolha onde salvar.");
                        details.setText(r.width+" × "+r.height+" · MP4 · "+android.text.format.Formatter.formatFileSize(RenderActivity.this,temp.length()));
                        save.setEnabled(true);back.setText("Voltar à letra");
                    }
                    @Override public void onError(Composition c,ExportResult r,ExportException ex){if(!closed)fail("Falha ao gerar: "+message(ex));}
                }).build();
            details.setText(info.video?"Vídeo original + letra sincronizada":"Áudio original + fundo preto");
            status.setText("Renderizando… mantenha o aplicativo aberto.");
            transformer.start(composition.build(),temp.getAbsolutePath());handler.post(poll);
        }catch(Exception|LinkageError ex){fail(message(ex));}
    }
    private final Runnable poll=new Runnable(){
        public void run(){
            if(closed||!running||transformer==null)return;
            ProgressHolder holder=new ProgressHolder();
            if(transformer.getProgress(holder)==Transformer.PROGRESS_STATE_AVAILABLE){
                progress.setIndeterminate(false);progress.setProgress(holder.progress);
                status.setText("Renderizando… "+holder.progress+"%");
            }
            handler.postDelayed(this,350);
        }
    };
    private static String message(Throwable ex){String m=ex.getMessage();return m==null?ex.getClass().getSimpleName():m;}
    private void fail(String error){
        running=false;complete=false;handler.removeCallbacks(poll);
        if(transformer!=null){try{transformer.cancel();}catch(Exception ignored){}transformer=null;}
        if(temp!=null)temp.delete();getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        progress.setIndeterminate(false);progress.setProgress(0);status.setText(error);save.setEnabled(false);back.setText("Voltar à letra");
    }
    private void chooseDestination(){
        if(!complete||copying)return;
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("video/mp4").addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_TITLE,filename);
        try{startActivityForResult(intent,SAVE_MP4);}catch(Exception ex){status.setText("Seletor de destino indisponível.");}
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode!=SAVE_MP4||resultCode!=RESULT_OK||data==null||data.getData()==null||!complete||copying)return;
        Uri destination=data.getData();
        if(destination.equals(source)){status.setText("Escolha outro destino para preservar o original.");return;}
        copying=true;save.setEnabled(false);back.setEnabled(false);status.setText("Salvando MP4…");progress.setIndeterminate(true);
        task=worker.submit(()->{
            String error=null;
            try(InputStream in=new FileInputStream(temp);OutputStream out=getContentResolver().openOutputStream(destination,"wt")){
                if(out==null)throw new IOException("Destino indisponível.");
                long total=ClipCopy.copy(in,out,temp.length());if(total!=temp.length())throw new IOException("Cópia incompleta.");
            }catch(Exception ex){error=message(ex);}
            final String result=error;
            runOnUiThread(()->{if(closed)return;copying=false;progress.setIndeterminate(false);progress.setProgress(100);back.setEnabled(true);save.setEnabled(true);
                if(result==null){status.setText("MP4 salvo com sucesso.");save.setText("Salvar outra cópia");}
                else status.setText("Falha ao salvar. Tente outro destino. "+result);
            });
            if(closed&&temp!=null)temp.delete();
        });
    }
    @Override public void onBackPressed(){if(!copying)finish();}
    @Override protected void onDestroy(){
        closed=true;handler.removeCallbacks(poll);
        if(transformer!=null){try{transformer.cancel();}catch(Exception ignored){}transformer=null;}
        if(task!=null)task.cancel(true);worker.shutdownNow();
        if(!copying&&temp!=null)temp.delete();if(background!=null)background.delete();
        super.onDestroy();
    }
}
