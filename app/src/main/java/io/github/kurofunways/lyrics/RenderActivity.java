package io.github.kurofunways.lyrics;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;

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
    private Montage montage;
    private String backdrop="Paisagem ilustrada";
    private Uri source;
    private String filename,lyrics;
    private int duration;
    private TextView status,details;
    private ProgressBar progress;
    private Button save,back;
    private boolean running,complete,copying,resumed;
    private volatile boolean closed;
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
        WorkService.askNotifications(this);WorkService.begin(this,this,"Geração do vídeo");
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
                if(info.video)runOnUiThread(()->{if(!closed)startExport(info,timeline);});
                else findBackground(info,timeline);
            }catch(Exception|OutOfMemoryError ex){runOnUiThread(()->{if(!closed)fail(message(ex));});}
            finally{if(closed&&background!=null)background.delete();}
        });
    }
    private void findBackground(Info info,RenderTimeline timeline)throws InterruptedException{
        String saved=getIntent().getStringExtra("libraryTree");
        Uri tree=saved==null?null:Uri.parse(saved);
        ZipScanner.Result library=new ZipScanner.Result();
        if(tree!=null){
            try{
                library=ZipScanner.scan(DocumentsContract.getTreeDocumentId(tree),
                    id->MainActivity.children(getContentResolver(),tree,id));
            }catch(InterruptedException ex){throw ex;}
            catch(Exception ignored){/* Offer local artwork when folder access expired. */}
        }
        if(library.archives.isEmpty()){
            runOnUiThread(()->{if(!closed)landscape(info,timeline);});
            return;
        }
        Montage collection=new Montage(this,background.getParentFile(),
            message->runOnUiThread(()->{if(!closed){status.setText(message);WorkService.update(this,message,-1);}}));
        try{
            collection.scan(tree,library);
            runOnUiThread(()->{
                if(closed)return;
                int count=collection.size();
                if(count==0){fail("Nenhuma mídia compatível nos ZIPs. Confira a pasta e as permissões.");return;}
                if(count<=Math.max(1,info.duration/1000)){
                    prepareBackground(info,timeline,collection,false);
                    return;
                }
                long capacity=Math.max(1,info.duration/34);
                status.setText(count+" fotos e vídeos encontrados.");
                new android.app.AlertDialog.Builder(this).setTitle("Ritmo da montagem")
                    .setMessage("Com pelo menos 1 segundo por cena cabem "+Math.max(1,info.duration/1000)+
                        " mídias. Com cortes rápidos cabem até "+Math.min(capacity,count)+
                        ". Trocas muito rápidas podem causar flashes.")
                    .setPositiveButton("Cortes rápidos",(d,i)->prepareBackground(info,timeline,collection,true))
                    .setNegativeButton("Seleção suave",(d,i)->prepareBackground(info,timeline,collection,false))
                    .setOnCancelListener(d->finish()).show();
            });
        }catch(InterruptedException ex){throw ex;}
        catch(Exception|OutOfMemoryError ex){runOnUiThread(()->{if(!closed)fail(message(ex));});}
    }
    private long playable(File file)throws Exception{
        Info meta=inspect(Uri.fromFile(file));
        if(!meta.video||meta.duration<100||meta.width<=0||meta.height<=0)return 0;
        MediaMetadataRetriever probe=new MediaMetadataRetriever();
        try{
            probe.setDataSource(file.getAbsolutePath());
            for(int part:new int[]{2,1,3}){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                long time=meta.duration*250*part;
                Bitmap frame=Build.VERSION.SDK_INT>=27?
                    probe.getScaledFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST,96,54):
                    probe.getFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST);
                if(frame==null)continue;
                Bitmap small=Bitmap.createScaledBitmap(frame,48,27,true);
                int[] pixels=new int[48*27];
                small.getPixels(pixels,0,48,0,0,48,27);
                if(small!=frame)small.recycle();
                frame.recycle();
                if(FrameQuality.accept(pixels))return meta.duration;
            }
            return 0;
        }finally{probe.release();}
    }
    private void prepareBackground(Info info,RenderTimeline timeline,Montage collection,boolean fast){
        status.setText("Combinando cenas com os versos…");
        task=worker.submit(()->{
            try{
                collection.prepare(info.duration,timeline,fast,this::playable);
                runOnUiThread(()->{
                    if(closed){collection.close();return;}
                    montage=collection;
                    backdrop=collection.summary();
                    startExport(info,timeline);
                });
            }catch(Exception|OutOfMemoryError ex){
                collection.close();
                runOnUiThread(()->{if(!closed)fail(message(ex));});
            }
        });
    }
    private void landscape(Info info,RenderTimeline timeline){
        backdrop="Sem ZIP acessível · paisagem ilustrada";
        Cinema.Scene scene=new Cinema.Scene(this,lyrics.hashCode());
        scene.layout(0,0,1280,720);
        Bitmap still=Bitmap.createBitmap(1280,720,Bitmap.Config.ARGB_8888);
        scene.draw(new android.graphics.Canvas(still));
        task=worker.submit(()->{
            try(FileOutputStream out=new FileOutputStream(background)){
                if(!still.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("Falha ao criar fundo.");
            }catch(Exception ex){runOnUiThread(()->{if(!closed)fail(message(ex));});return;}
            finally{still.recycle();if(closed)background.delete();}
            runOnUiThread(()->{if(!closed)startExport(info,timeline);});
        });
    }
    private void addShot(List<EditedMediaItem> items,BackgroundClips.Shot shot,Effects crop){
        Uri uri=Uri.fromFile(montage.file(shot));
        if(shot.scene.image){
            MediaItem still=new MediaItem.Builder().setUri(uri).setMimeType(MimeTypes.IMAGE_JPEG)
                .setImageDurationMs(shot.duration).build();
            items.add(new EditedMediaItem.Builder(still).setFrameRate(30).setRemoveAudio(true).setEffects(crop).build());
            return;
        }
        long length=montage.length(shot);
        long remaining=shot.duration;
        while(remaining>0){
            long part=Math.min(length,remaining);
            // Avoid leaving a tiny final segment shorter than one decoded frame.
            if(remaining>length && remaining-length<70)part=remaining/2;
            long start=Math.max(0,Math.min(length-part,shot.focus-part/2));
            MediaItem.ClippingConfiguration cut=new MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(start).setEndPositionMs(start+part).build();
            MediaItem video=new MediaItem.Builder().setUri(uri).setClippingConfiguration(cut).build();
            items.add(new EditedMediaItem.Builder(video).setRemoveAudio(true).setEffects(crop).build());
            remaining-=part;
        }
    }
    private void startExport(Info info,RenderTimeline timeline){
        try{
            ArrayList<Effect> visual=new ArrayList<>();
            if(info.video&&info.width>0&&info.height>0&&Math.max(info.width,info.height)>1280){
                int h=Math.max(2,((int)Math.round(info.height*1280.0/Math.max(info.width,info.height)))&~1);
                visual.add(Presentation.createForHeight(h));
            }
            visual.add(new OverlayEffect(Collections.<TextureOverlay>singletonList(new LyricOverlay(timeline,!info.video&&montage==null))));
            Effects effects=new Effects(Collections.emptyList(),visual);
            MediaItem original=MediaItem.fromUri(source);
            Composition.Builder composition;
            if(info.video){
                EditedMediaItem item=new EditedMediaItem.Builder(original).setEffects(effects).build();
                composition=new Composition.Builder(new EditedMediaItemSequence.Builder(item).build());
            }else if(montage!=null){
                List<EditedMediaItem> items=new ArrayList<>();
                Effects crop=new Effects(Collections.emptyList(),Collections.<Effect>singletonList(
                    Presentation.createForWidthAndHeight(1280,720,Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)));
                for(BackgroundClips.Shot shot:montage.shots)addShot(items,shot,crop);
                EditedMediaItem audio=new EditedMediaItem.Builder(original).setRemoveVideo(true).build();
                // Apply lyrics once on the continuous song clock, across all cuts.
                composition=new Composition.Builder(
                    new EditedMediaItemSequence.Builder(items.toArray(new EditedMediaItem[0])).build(),
                    new EditedMediaItemSequence.Builder(audio).build()).setEffects(effects);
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
                        running=false;complete=true;transformer=null;handler.removeCallbacks(poll);
                        WorkService.end(RenderActivity.this,RenderActivity.this);
                        if(!resumed)WorkService.ready(RenderActivity.this,"Vídeo pronto","Toque para escolher onde salvar.");
                        progress.setIndeterminate(false);progress.setProgress(100);
                        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                        status.setText("Vídeo pronto! Escolha onde salvar.");
                        details.setText((montage==null?"":backdrop+"\n")+r.width+" × "+r.height+" · MP4 · "+android.text.format.Formatter.formatFileSize(RenderActivity.this,temp.length()));
                        save.setEnabled(true);back.setText("Voltar à letra");
                    }
                    @Override public void onError(Composition c,ExportResult r,ExportException ex){if(!closed)fail("Falha ao gerar: "+message(ex));}
                }).build();
            details.setText(info.video?"Vídeo original + letra sincronizada":backdrop);
            status.setText("Renderizando… você pode usar outros aplicativos.");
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
                WorkService.update(RenderActivity.this,"Renderizando… "+holder.progress+"%",holder.progress);
            }
            handler.postDelayed(this,350);
        }
    };
    private static String message(Throwable ex){if(ex instanceof OutOfMemoryError)return "Memória insuficiente. Feche outros aplicativos e tente de novo.";String m=ex.getMessage();return m==null?ex.getClass().getSimpleName():m;}
    private void fail(String error){
        if(running&&!resumed)WorkService.ready(this,"O vídeo não foi gerado",error);
        running=false;complete=false;handler.removeCallbacks(poll);WorkService.end(this,this);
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
        WorkService.begin(this,this,"Gravação do vídeo");
        task=worker.submit(()->{
            String error=null;
            try(InputStream in=new FileInputStream(temp);OutputStream out=getContentResolver().openOutputStream(destination,"wt")){
                if(out==null)throw new IOException("Destino indisponível.");
                long total=ClipCopy.copy(in,out,temp.length());if(total!=temp.length())throw new IOException("Cópia incompleta.");
            }catch(Exception ex){error=message(ex);}
            final String result=error;
            WorkService.end(this,this);
            runOnUiThread(()->{if(closed)return;copying=false;progress.setIndeterminate(false);progress.setProgress(100);back.setEnabled(true);save.setEnabled(true);
                if(result==null){status.setText("MP4 salvo com sucesso.");save.setText("Salvar outra cópia");}
                else status.setText("Falha ao salvar. Tente outro destino. "+result);
            });
            if(closed&&temp!=null)temp.delete();
        });
    }
    @Override protected void onResume(){super.onResume();resumed=true;WorkService.dismissReady(this);}
    @Override protected void onPause(){resumed=false;super.onPause();}
    @Override public void onBackPressed(){if(!copying)finish();}
    @Override protected void onDestroy(){
        closed=true;handler.removeCallbacks(poll);WorkService.end(this,this);
        if(transformer!=null){try{transformer.cancel();}catch(Exception ignored){}transformer=null;}
        if(task!=null)task.cancel(true);worker.shutdownNow();
        if(!copying&&temp!=null)temp.delete();if(background!=null)background.delete();
        if(montage!=null)montage.close();
        super.onDestroy();
    }
}
