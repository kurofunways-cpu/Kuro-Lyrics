package io.github.kurofunways.lyrics;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Official YouTube iframe, visible controls, and local manual timing. No stream extraction. */
public final class OnlineLyricsActivity extends Activity {
    private static final int SAVE=51,MAX_TEXT=100000;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ArrayDeque<LyricTiming.Edit> undo=new ArrayDeque<>();
    private final ArrayList<String> rows=new ArrayList<>();
    private final ArrayList<Integer> offsets=new ArrayList<>();
    private WebView web;
    private TextView current,status,clock;
    private ListView list;
    private BaseAdapter adapter;
    private Button mark,pause,play,back,forward,save,transfer;
    private String id,name,text,pending;
    private int cursor,duration,position,skip=5000,index=-1;
    private boolean ready,playing,foreground,reading,marking,closed;
    private boolean downloading;
    private final java.util.concurrent.ExecutorService worker=java.util.concurrent.Executors.newSingleThreadExecutor();
    private java.util.concurrent.Future<?> downloadTask;
    private File readyAudio;
    private String readyLyrics;
    private int readyDuration;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(String t,int size){TextView v=new TextView(this);v.setText(t);v.setTextSize(size);v.setTextColor(Color.WHITE);return v;}
    private Button button(String t,boolean red,Runnable action){Button b=Cinema.button(this,t,red);b.setTextSize(13);b.setOnClickListener(v->action.run());return b;}
    private LinearLayout row(LinearLayout parent){
        LinearLayout l=new LinearLayout(this);l.setGravity(Gravity.CENTER_VERTICAL);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(46));p.topMargin=dp(4);parent.addView(l,p);return l;
    }
    private void add(LinearLayout r,Button b){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-1,1);if(r.getChildCount()>0)p.leftMargin=dp(5);r.addView(b,p);}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);id=getIntent().getStringExtra("videoId");name=getIntent().getStringExtra("name");text=getIntent().getStringExtra("lyrics");
        if(!YouTubeLink.valid(id)||text==null||text.length()>MAX_TEXT){finish();return;}
        if(name==null)name="Música";
        skip=Math.max(100,Math.min(60000,getSharedPreferences("LyricsActivity",MODE_PRIVATE).getInt("skipMs",5000)));
        restore();if(state!=null)pending=state.getString("pending");
        LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setBackgroundColor(Cinema.BACKGROUND);root.setPadding(dp(12),dp(8),dp(12),dp(8));
        root.setOnApplyWindowInsetsListener((v,i)->{
            if(Build.VERSION.SDK_INT>=30){android.graphics.Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(dp(12)+a.left,dp(8)+a.top,dp(12)+a.right,dp(8)+a.bottom);}
            else v.setPadding(dp(12)+i.getSystemWindowInsetLeft(),dp(8)+i.getSystemWindowInsetTop(),dp(12)+i.getSystemWindowInsetRight(),dp(8)+i.getSystemWindowInsetBottom());
            return WindowInsets.CONSUMED;
        });
        setContentView(root);root.requestApplyInsets();
        LinearLayout header=row(root);Button exit=button("‹",false,this::finish);header.addView(exit,new LinearLayout.LayoutParams(dp(42),-1));
        TextView heading=label("  "+name,17);heading.setMaxLines(2);header.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        add(header,button("Editar letra",false,this::editText));
        ScrollView scroll=new ScrollView(this);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout body=new LinearLayout(this);body.setOrientation(1);scroll.addView(body);
        TextView mode=label("YouTube · sincronização online",13);body.addView(mode);
        web=new WebView(this);body.addView(web,new LinearLayout.LayoutParams(-1,dp(220)));
        clock=label("00:00.00 / 00:00.00",13);clock.setGravity(Gravity.CENTER);body.addView(clock);
        current=label("",19);current.setGravity(Gravity.CENTER);current.setPadding(dp(9),dp(9),dp(9),dp(9));current.setBackground(Cinema.round(this,0xff651b2c,12));body.addView(current);
        list=new ListView(this);list.setDividerHeight(dp(3));body.addView(list,new LinearLayout.LayoutParams(-1,dp(190)));
        list.setOnTouchListener((v,e)->{v.getParent().requestDisallowInterceptTouchEvent(e.getActionMasked()!=MotionEvent.ACTION_UP&&e.getActionMasked()!=MotionEvent.ACTION_CANCEL);return false;});
        adapter=new BaseAdapter(){
            public int getCount(){return rows.size();}
            public Object getItem(int i){return rows.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View unused,android.view.ViewGroup parent){
                String raw=rows.get(i),words=LyricTiming.lyric(raw);long time=LyricTiming.time(raw);
                TextView v=label((i+1)+"  "+(time<0?"—":LyricTiming.stamp(time))+"  "+(words.trim().isEmpty()?"Pausa":words),14);
                v.setPadding(dp(10),dp(9),dp(10),dp(9));v.setBackground(Cinema.round(OnlineLyricsActivity.this,i==index?0xff651b2c:0xff201c22,9));return v;
            }
        };
        list.setAdapter(adapter);list.setOnItemClickListener((parent,v,i,item)->{cursor=offsets.get(i);refresh();});
        status=label("Carregando player do YouTube…",12);status.setMaxLines(3);root.addView(status);
        LinearLayout controls=row(root);
        back=button("",false,()->seekBy(-skip));play=button("Reproduzir",true,()->js(playing?"player.pauseVideo()":"player.playVideo()"));forward=button("",false,()->seekBy(skip));
        add(controls,back);add(controls,play);add(controls,forward);
        back.setOnLongClickListener(v->{chooseSkip();return true;});forward.setOnLongClickListener(v->{chooseSkip();return true;});updateSkip();
        LinearLayout markers=row(root);mark=button("Marcar verso",true,()->mark(false));pause=button("Marcar pausa",false,()->mark(true));add(markers,mark);add(markers,pause);
        LinearLayout nav=row(root);add(nav,button("‹ Anterior",false,()->move(-1)));add(nav,button("Próximo ›",false,()->move(1)));add(nav,button("Desfazer",false,this::undo));
        LinearLayout output=row(root);save=button("Salvar LRC",false,this::save);transfer=button("Baixar e gerar MP4",true,this::transfer);add(output,save);add(output,transfer);
        transfer.setOnLongClickListener(v->{if(!downloading)transferLocal();return true;});
        refresh();enable(false);loadPlayer();
    }
    private void loadPlayer(){
        WebSettings settings=web.getSettings();settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);settings.setMediaPlaybackRequiresUserGesture(true);settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){
                if(!r.isForMainFrame())return false;
                Uri u=r.getUrl();
                if("https".equals(u.getScheme()))try{startActivity(new Intent(Intent.ACTION_VIEW,u));}catch(Exception ignored){}
                return true;
            }
        });
        String origin="https://"+getPackageName();
        String html="<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'><meta name='referrer' content='strict-origin-when-cross-origin'><style>html,body,#player{margin:0;width:100%;height:100%;background:#000}</style></head><body><div id='player'></div><script>var player,ready=false,err=0;function onYouTubeIframeAPIReady(){player=new YT.Player('player',{width:'100%',height:'100%',videoId:'"+id+"',playerVars:{playsinline:1,controls:1,origin:'"+origin+"'},events:{onReady:function(){ready=true;},onError:function(e){err=e.data;}}});}function snapshot(){return JSON.stringify([ready,err,ready?player.getCurrentTime():0,ready?player.getDuration():0,ready?player.getPlayerState():-1]);}</script><script src='https://www.youtube.com/iframe_api'></script></body></html>";
        web.loadDataWithBaseURL(origin+"/",html,"text/html","UTF-8",null);
    }
    private void js(String command){if(ready&&!closed)web.evaluateJavascript("if(typeof player!=='undefined'&&ready){"+command+";}",null);}
    private interface Snapshot {void accept(boolean valid);}
    private void read(Snapshot callback){
        if(closed||web==null){if(callback!=null)callback.accept(false);return;}
        web.evaluateJavascript("typeof snapshot==='function'?snapshot():null",value->{
            if(closed)return;
            boolean ok=false;
            try{
                Object obj=new JSONTokener(value).nextValue();if(!(obj instanceof String))throw new JSONException("pending");
                JSONArray a=new JSONArray((String)obj);int error=a.getInt(1);
                if(error!=0){enable(false);status.setText("YouTube não permitiu a reprodução (erro "+error+").");}
                else if(a.getBoolean(0)){
                    double t=a.getDouble(2),d=a.getDouble(3);
                    if(Double.isFinite(t)&&Double.isFinite(d)&&d>0&&d<Integer.MAX_VALUE/1000.0){
                        duration=(int)Math.round(d*1000);position=(int)Math.max(0,Math.min(duration,Math.round(t*1000)));playing=a.getInt(4)==1;
                        if(!ready){enable(true);status.setText("Vídeo pronto. Confira se a gravação corresponde à letra.");}
                        play.setText(playing?"Pausar":"Reproduzir");clock.setText(LyricTiming.stamp(position)+" / "+LyricTiming.stamp(duration));ok=true;
                    }else if(!ready){status.setText("Toque no player para iniciar e carregar a duração.");}
                }
            }catch(Exception ignored){}
            if(callback!=null)callback.accept(ok);
        });
    }
    private final Runnable tick=new Runnable(){public void run(){if(!foreground||closed)return;if(!reading&&!downloading){reading=true;read(ok->reading=false);}handler.postDelayed(this,250);}};
    private void enable(boolean value){ready=value;for(View v:new View[]{mark,pause,play,back,forward,save})v.setEnabled(value&&!downloading);transfer.setEnabled(!downloading);}
    private void seekBy(int amount){if(!ready)return;read(ok->{if(ok)js("player.seekTo("+Math.max(0,Math.min(duration,(long)position+amount))/1000.0+",true)");});}
    private void mark(boolean isPause){
        if(!ready||marking)return;marking=true;read(ok->{
            marking=false;if(!ok)return;
            try{
                LyricTiming.Edit e=isPause?LyricTiming.pause(text,cursor,position,duration):LyricTiming.mark(text,cursor,position,duration);
                if(e.text.length()>MAX_TEXT)throw new IllegalArgumentException("Letra muito longa.");
                undo.addLast(new LyricTiming.Edit(text,cursor));while(undo.size()>30)undo.removeFirst();
                text=e.text;cursor=e.cursor;refresh();persist();status.setText(isPause?"Pausa marcada.":"Verso marcado.");
            }catch(Exception ex){status.setText(ex.getMessage());}
        });
    }
    private void move(int direction){cursor=LyricTiming.move(text,cursor,direction);refresh();}
    private void undo(){if(!undo.isEmpty()){LyricTiming.Edit e=undo.removeLast();text=e.text;cursor=e.cursor;refresh();persist();}}
    private void refresh(){
        LyricTiming.Focus focus=LyricTiming.focus(text,cursor);
        current.setText((focus.complete?"Fim da letra":"Verso "+focus.ordinal+" / "+focus.total)+"  ·  "+focus.marked+" marcados\n"+focus.current);
        rows.clear();offsets.clear();index=-1;int selected=LyricTiming.start(text,cursor);
        for(int p=0;p<text.length();){int e=LyricTiming.end(text,p);String raw=text.substring(p,e);if(!raw.trim().isEmpty()){if(index<0&&p>=selected)index=rows.size();rows.add(raw);offsets.add(p);}p=e+1;}
        adapter.notifyDataSetChanged();if(index>=0)list.setSelection(Math.max(0,index-1));
    }
    private void editText(){
        if(downloading)return;
        js("player.pauseVideo()");EditText input=new EditText(this);input.setText(text);input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);input.setMinLines(6);input.setMaxLines(12);input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_TEXT)});
        new android.app.AlertDialog.Builder(this).setTitle("Editar letra").setView(input).setPositiveButton("Salvar",(d,w)->{text=input.getText().toString();cursor=0;undo.clear();refresh();persist();}).setNegativeButton("Cancelar",null).show();
    }
    private void updateSkip(){String s=java.math.BigDecimal.valueOf(skip,3).stripTrailingZeros().toPlainString();back.setText("−"+s+" s");forward.setText("+"+s+" s");}
    private void chooseSkip(){
        EditText input=new EditText(this);input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);input.setText(java.math.BigDecimal.valueOf(skip,3).stripTrailingZeros().toPlainString());input.selectAll();
        android.app.AlertDialog d=new android.app.AlertDialog.Builder(this).setTitle("Intervalo (0,1–60 s)").setView(input).setPositiveButton("Salvar",null).setNegativeButton("Cancelar",null).create();
        d.setOnShowListener(v->d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(b->{try{double s=Double.parseDouble(input.getText().toString().replace(',','.'));if(!Double.isFinite(s)||s<.1||s>60)throw new IllegalArgumentException();skip=(int)Math.round(s*1000);getSharedPreferences("LyricsActivity",MODE_PRIVATE).edit().putInt("skipMs",skip).apply();updateSkip();d.dismiss();}catch(Exception e){input.setError("Valor inválido.");}}));d.show();
    }
    private File draft(){return new File(getFilesDir(),"online-"+id+".json");}
    private void restore(){try{JSONObject data=new JSONObject(new String(new android.util.AtomicFile(draft()).readFully(),StandardCharsets.UTF_8));String t=data.optString("text",text);if(t.length()<=MAX_TEXT)text=t;cursor=Math.max(0,Math.min(text.length(),data.optInt("cursor")));duration=Math.max(0,data.optInt("duration",0));}catch(Exception ignored){}}
    private void persist(){if(text==null||!YouTubeLink.valid(id))return;android.util.AtomicFile f=new android.util.AtomicFile(draft());FileOutputStream o=null;try{o=f.startWrite();o.write(new JSONObject().put("text",text).put("cursor",cursor).put("duration",duration).toString().getBytes(StandardCharsets.UTF_8));f.finishWrite(o);}catch(Exception e){if(o!=null)f.failWrite(o);}}
    private void save(){try{pending=LyricTiming.export(text,duration);js("player.pauseVideo()");persist();Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream").addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_TITLE,name+".lrc");startActivityForResult(i,SAVE);}catch(Exception e){status.setText(e.getMessage());}}
    private void transfer(){
        if(downloading)return;
        final String timed;
        final int originalDuration=duration;
        try{timed=LyricTiming.export(text,originalDuration>0?originalDuration:Integer.MAX_VALUE);}
        catch(Exception ex){status.setText(ex.getMessage());return;}
        js("player.pauseVideo()");persist();
        downloading=true;enable(ready);
        status.setText("Preparando download…");
        transfer.setText("Baixando…");
        WorkService.begin(this,this,"Importação da música");
        downloadTask=worker.submit(()->{
            File file=null;String error=null;int length=0;
            try{
                file=AudioDownload.youtube(getApplicationContext(),new File(getFilesDir(),"imported-music"),id,(done,total)->runOnUiThread(()->{
                    if(!closed&&downloading)status.setText(total>0?"Baixando áudio… "+Math.min(100,done*100/total)+"%":"Baixando áudio…");
                }));
                android.media.MediaMetadataRetriever retriever=new android.media.MediaMetadataRetriever();
                try{
                    retriever.setDataSource(file.getAbsolutePath());
                    if(!"yes".equals(retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)))throw new IOException("Arquivo sem faixa de áudio.");
                    long value=Long.parseLong(retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));
                    if(value<=0||value>Integer.MAX_VALUE)throw new IOException("Duração inválida.");
                    length=(int)value;
                }finally{try{retriever.release();}catch(Exception ignored){}}
                if(originalDuration>0&&Math.abs((long)length-originalDuration)>1500)throw new IOException("Duração diferente do vídeo marcado. O rascunho foi preservado.");
                LyricTiming.export(timed,length);
            }catch(Exception|LinkageError ex){error=MusicImport.message(ex);}
            WorkService.end(this,this);
            final File downloaded=file;final String failure=error;final int actual=length;
            runOnUiThread(()->{
                if(closed||isFinishing()){if(downloaded!=null)downloaded.delete();return;}
                downloading=false;enable(ready);transfer.setText("Baixar e gerar MP4");
                if(failure!=null){
                    if(downloaded!=null)downloaded.delete();
                    status.setText("Download falhou: "+failure);
                    new android.app.AlertDialog.Builder(this).setTitle("Não foi possível baixar a música")
                        .setMessage(failure+"\nSuas marcações continuam salvas.")
                        .setPositiveButton("Fechar",null).setNeutralButton("Usar arquivo local",(dialog,which)->transferLocal()).show();
                    return;
                }
                readyAudio=downloaded;readyLyrics=timed;readyDuration=actual;
                status.setText("Áudio baixado. Preparando MP4…");launchRender();
            });
        });
    }
    private void launchRender(){
        if(!foreground||readyAudio==null||closed)return;
        File file=readyAudio;String words=readyLyrics;int length=readyDuration;readyAudio=null;readyLyrics=null;
        Intent intent=new Intent(this,RenderActivity.class);
        intent.putExtra("libraryTree",getIntent().getStringExtra("libraryTree"));
        intent.setData(Uri.fromFile(file));intent.putExtra("lyrics",words);intent.putExtra("duration",length);
        intent.putExtra("filename",name.replaceAll("[/\\\\]","_")+"_lyrics.mp4");
        startActivity(intent);
    }
    private void transferLocal(){
        try{
            String timed=LyricTiming.export(text,duration);js("player.pauseVideo()");persist();
            new android.app.AlertDialog.Builder(this).setTitle("Gerar MP4 com arquivo autorizado").setMessage("O YouTube não fornece o áudio para exportação. Use a mesma gravação em arquivo local. Confira os tempos antes de gerar. Isso substituirá o rascunho local; o projeto online ficará salvo.")
                .setPositiveButton("Usar marcações",(d,w)->{Intent result=new Intent().putExtra("timedLyrics",timed);setResult(RESULT_OK,result);finish();}).setNegativeButton("Voltar",null).show();
        }catch(Exception e){status.setText(e.getMessage());}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==SAVE){if(result==RESULT_OK&&data!=null&&data.getData()!=null&&pending!=null)try(OutputStream out=getContentResolver().openOutputStream(data.getData(),"wt")){if(out==null)throw new IOException();out.write(pending.getBytes(StandardCharsets.UTF_8));status.setText("LRC salvo.");}catch(Exception e){status.setText("Falha ao salvar.");}pending=null;}}
    @Override protected void onSaveInstanceState(Bundle state){persist();state.putString("pending",pending);super.onSaveInstanceState(state);}
    @Override protected void onResume(){super.onResume();foreground=true;if(web!=null){web.onResume();handler.post(tick);}launchRender();}
    @Override protected void onPause(){foreground=false;handler.removeCallbacks(tick);js("player.pauseVideo()");if(web!=null)web.onPause();persist();super.onPause();}
    @Override protected void onDestroy(){closed=true;WorkService.end(this,this);handler.removeCallbacks(tick);if(downloadTask!=null)downloadTask.cancel(true);worker.shutdownNow();if(readyAudio!=null)readyAudio.delete();if(web!=null){web.stopLoading();web.destroy();web=null;}super.onDestroy();}
}
