package io.github.kurofunways.lyrics;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.content.Context;
import android.widget.*;
import android.text.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import org.json.JSONObject;

/** First stage of generation: local video and manual lyric timing only. */
public final class LyricsActivity extends Activity {
    private static final int PICK_VIDEO=31,SAVE_LRC=32;
    private static final int MAX_TEXT=100000;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ArrayDeque<LyricTiming.Edit> undo=new ArrayDeque<>();
    private Uri source;
    private VideoView video;
    private FrameLayout preview;
    private EditText lyrics;
    private TextView fileLabel,timeLabel,active,selected,status;
    private SeekBar seek;
    private Button play,mark,pause,back5,forward5,minus,plus,listen,export;
    private boolean ready,dragging,applying,foreground;
    private int duration,position,generation;
    private String pendingExport;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(String value,int size,int color){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);return t;
    }
    private Button button(String text,boolean red,Runnable action){
        Button b=Cinema.button(this,text,red);b.setTextSize(13);b.setOnClickListener(v->action.run());return b;
    }
    private LinearLayout row(LinearLayout parent){
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);parent.addView(row,new LinearLayout.LayoutParams(-1,dp(46)));return row;
    }
    private void add(LinearLayout row,Button b){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-1,1);
        if(row.getChildCount()>0)p.leftMargin=dp(6);
        row.addView(b,p);
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(!foreground)return;
            updatePlayback();
            handler.postDelayed(this,150);
        }
    };
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setBackgroundColor(Cinema.BACKGROUND);
        root.setPadding(dp(14),dp(10),dp(14),dp(10));
        root.setOnApplyWindowInsetsListener((v,i)->{
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                v.setPadding(dp(14)+a.left,dp(10)+a.top,dp(14)+a.right,dp(10)+a.bottom);
            }else v.setPadding(dp(14)+i.getSystemWindowInsetLeft(),dp(10)+i.getSystemWindowInsetTop(),dp(14)+i.getSystemWindowInsetRight(),dp(10)+i.getSystemWindowInsetBottom());
            return WindowInsets.CONSUMED;
        });
        setContentView(root);root.requestApplyInsets();
        LinearLayout top=row(root);add(top,button("‹ Voltar",false,this::finish));add(top,button("Salvar LRC",false,this::saveLrc));
        export=(Button)top.getChildAt(1);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(false);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout body=new LinearLayout(this);body.setOrientation(1);scroll.addView(body,new ScrollView.LayoutParams(-1,-2));
        TextView title=label("Sincronizar letra",23,Color.WHITE);title.setTypeface(null,android.graphics.Typeface.BOLD);body.addView(title);
        fileLabel=label("Nenhum vídeo selecionado",12,0xffc7b9bf);fileLabel.setMaxLines(2);body.addView(fileLabel);
        body.addView(button("Escolher vídeo",true,this::pickVideo),new LinearLayout.LayoutParams(-1,dp(46)));
        preview=new FrameLayout(this);preview.setBackgroundColor(Color.BLACK);
        body.addView(preview,new LinearLayout.LayoutParams(-1,dp(164)));
        active=label("",16,Color.WHITE);active.setGravity(Gravity.CENTER);active.setPadding(dp(8),dp(6),dp(8),dp(6));active.setBackgroundColor(0xAA000000);
        FrameLayout.LayoutParams ap=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);preview.addView(active,ap);
        active.setVisibility(View.GONE);
        timeLabel=label("00:00.00 / 00:00.00",13,0xffc7b9bf);timeLabel.setGravity(Gravity.CENTER);body.addView(timeLabel);
        seek=new SeekBar(this);seek.setMax(1);body.addView(seek,new LinearLayout.LayoutParams(-1,dp(36)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=true;}
            public void onProgressChanged(SeekBar s,int progress,boolean user){if(user)showTime(progress);}
            public void onStopTrackingTouch(SeekBar s){dragging=false;seekTo(s.getProgress());}
        });
        LinearLayout player=row(body);
        back5=button("−5 s",false,()->seekTo(now()-5000));play=button("Reproduzir",true,this::toggle);forward5=button("+5 s",false,()->seekTo(now()+5000));
        add(player,back5);add(player,play);add(player,forward5);
        TextView heading=label("Letra · toque para selecionar o verso",15,Color.WHITE);heading.setPadding(0,dp(9),0,dp(4));body.addView(heading);
        lyrics=new EditText(this){
            @Override protected void onSelectionChanged(int a,int b){super.onSelectionChanged(a,b);if(selected!=null)updateSelected();}
        };
        lyrics.setTextColor(Color.WHITE);lyrics.setHintTextColor(0xff9f929a);lyrics.setHint("Cole a letra aqui, um verso por linha…");
        lyrics.setTextSize(15);lyrics.setGravity(Gravity.TOP|Gravity.START);
        lyrics.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        lyrics.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_TEXT)});
        lyrics.setBackground(Cinema.round(this,0xff191519,10));lyrics.setPadding(dp(10),dp(8),dp(10),dp(8));
        lyrics.setVerticalScrollBarEnabled(true);lyrics.setOnTouchListener((v,e)->{v.getParent().requestDisallowInterceptTouchEvent(e.getActionMasked()!=MotionEvent.ACTION_UP&&e.getActionMasked()!=MotionEvent.ACTION_CANCEL);return false;});
        body.addView(lyrics,new LinearLayout.LayoutParams(-1,dp(150)));
        selected=label("Selecione um verso",13,0xfff6a0a8);selected.setMaxLines(2);body.addView(selected);
        LinearLayout selection=row(body);add(selection,button("↑ Verso anterior",false,()->move(-1)));add(selection,button("↓ Próximo verso",false,()->move(1)));
        LinearLayout markers=row(body);
        mark=button("Marcar verso",true,()->edit(0));pause=button("Marcar fim / pausa",false,()->edit(1));add(markers,mark);add(markers,pause);
        LinearLayout adjust=row(body);
        minus=button("−0,25 s",false,()->edit(2));plus=button("+0,25 s",false,()->edit(3));listen=button("Ouvir verso",false,this::listen);
        add(adjust,minus);add(adjust,plus);add(adjust,listen);
        LinearLayout last=row(body);add(last,button("Desfazer marca",false,this::undo));add(last,button("Ocultar teclado",false,this::hideKeyboard));
        status=label("Marque os versos enquanto escuta o vídeo.",13,0xffc7b9bf);status.setPadding(0,dp(6),0,dp(12));body.addView(status);
        lyrics.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int count,int after){}
            public void onTextChanged(CharSequence s,int st,int before,int count){if(!applying)undo.clear();updateSelected();}
            public void afterTextChanged(Editable e){}
        });
        setReady(false);
        restoreDraft();
        if(state!=null){
            String uri=state.getString("source");if(uri!=null)source=Uri.parse(uri);
            position=state.getInt("position",position);
            pendingExport=state.getString("pendingExport");
        }
        if(source!=null)openVideo(position);else if(state==null)pickVideo();
        updateSelected();
    }
    private void setReady(boolean value){
        ready=value;
        for(View v:new View[]{play,mark,pause,back5,forward5,minus,plus,listen,seek,export})v.setEnabled(value);
    }
    private void pickVideo(){
        pausePlayback();
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("video/*");intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try{startActivityForResult(intent,PICK_VIDEO);}catch(RuntimeException ex){status.setText("Seletor de vídeo indisponível.");}
    }
    private String name(Uri uri){
        try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst()&&!c.isNull(0))return c.getString(0);
        }catch(Exception ignored){}
        return "Vídeo selecionado";
    }
    private void openVideo(int at){
        int epoch=++generation;
        setReady(false);duration=0;position=Math.max(0,at);seek.setMax(1);seek.setProgress(0);showTime(0);
        if(video!=null){video.stopPlayback();preview.removeView(video);}
        video=new VideoView(this);VideoView current=video;
        preview.addView(current,0,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        fileLabel.setText(name(source));status.setText("Preparando vídeo…");
        current.setOnPreparedListener(mp->{
            if(epoch!=generation||current!=video)return;
            duration=current.getDuration();
            if(duration<=0){status.setText("Não foi possível determinar a duração.");return;}
            seek.setMax(duration);setReady(true);seekTo(position);
            status.setText("Reproduza, selecione um verso e toque em Marcar verso.");
        });
        current.setOnErrorListener((mp,what,extra)->{if(epoch==generation){setReady(false);status.setText("Vídeo ou formato incompatível. Escolha outro arquivo.");}return true;});
        current.setOnCompletionListener(mp->{if(epoch==generation){position=duration;play.setText("Reproduzir");showTime(duration);}});
        try{current.setVideoURI(source);}catch(Exception ex){status.setText("Não foi possível abrir o vídeo.");}
    }
    private int now(){
        if(ready&&video!=null){
            try{return Math.max(0,Math.min(duration,video.getCurrentPosition()));}catch(RuntimeException ignored){}
        }
        return position;
    }
    private void seekTo(long ms){
        if(!ready||video==null)return;
        position=(int)Math.max(0,Math.min(duration,ms));video.seekTo(position);seek.setProgress(position);showTime(position);
    }
    private void toggle(){
        if(!ready||video==null)return;
        hideKeyboard();
        if(video.isPlaying())pausePlayback();
        else{if(now()>=duration)seekTo(0);video.start();play.setText("Pausar");}
    }
    private void pausePlayback(){
        if(ready&&video!=null){position=now();video.pause();play.setText("Reproduzir");}
    }
    private void updatePlayback(){
        if(!ready||video==null||dragging)return;
        position=now();seek.setProgress(position);showTime(position);
        play.setText(video.isPlaying()?"Pausar":"Reproduzir");
    }
    private void showTime(int ms){
        timeLabel.setText(LyricTiming.stamp(ms).replace("[","").replace("]","")+" / "+LyricTiming.stamp(duration).replace("[","").replace("]",""));
        if(lyrics!=null){String words=LyricTiming.active(lyrics.getText().toString(),ms);active.setText(words);active.setVisibility(words.trim().isEmpty()?View.GONE:View.VISIBLE);}
    }
    private int cursor(){return Math.max(0,lyrics.getSelectionStart());}
    private void updateSelected(){
        if(lyrics==null||selected==null)return;
        String text=lyrics.getText().toString();
        int p=LyricTiming.start(text,cursor()),e=LyricTiming.end(text,p);
        String row=text.substring(p,e);
        selected.setText(row.trim().isEmpty()?"Selecionado: linha vazia":"Selecionado: "+row);
    }
    private void select(int p){
        lyrics.requestFocus();lyrics.setSelection(Math.max(0,Math.min(lyrics.length(),p)));hideKeyboard();updateSelected();
    }
    private void move(int direction){select(LyricTiming.move(lyrics.getText().toString(),cursor(),direction));}
    private void applyEdit(LyricTiming.Edit result){
        applying=true;
        try{lyrics.setText(result.text);select(result.cursor);}finally{applying=false;}
        updatePlayback();
    }
    private void edit(int mode){
        if(!ready)return;
        String text=lyrics.getText().toString();int p=cursor();long ms=now();
        try{
            LyricTiming.Edit result=mode==0?LyricTiming.mark(text,p,ms,duration):mode==1?LyricTiming.pause(text,p,ms,duration):LyricTiming.adjust(text,p,mode==2?-250:250,duration);
            if(result.text.length()>MAX_TEXT)throw new IllegalArgumentException("Letra acima do limite.");
            undo.addLast(new LyricTiming.Edit(text,p));while(undo.size()>30)undo.removeFirst();
            applyEdit(result);
            status.setText(mode==0?"Verso marcado · próximo selecionado.":mode==1?"Fim / pausa marcado.":"Tempo ajustado.");
        }catch(IllegalArgumentException ex){status.setText(ex.getMessage());}
    }
    private void undo(){if(!undo.isEmpty()){applyEdit(undo.removeLast());status.setText("Marcação desfeita.");}}
    private void listen(){
        String text=lyrics.getText().toString();int p=LyricTiming.start(text,cursor());
        long t=LyricTiming.time(text.substring(p,LyricTiming.end(text,p)));
        if(t<0){status.setText("Selecione um verso marcado.");return;}
        seekTo(t-2000);video.start();play.setText("Pausar");hideKeyboard();
    }
    private void hideKeyboard(){
        ((InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(lyrics.getWindowToken(),0);
    }
    private File draft(){return new File(getFilesDir(),"lyrics-draft.json");}
    private void persist(){
        if(lyrics==null)return;
        android.util.AtomicFile file=new android.util.AtomicFile(draft());FileOutputStream out=null;
        try{
            JSONObject data=new JSONObject().put("source",source==null?"":source.toString()).put("text",lyrics.getText().toString()).put("cursor",cursor()).put("position",now());
            out=file.startWrite();out.write(data.toString().getBytes(StandardCharsets.UTF_8));file.finishWrite(out);
        }catch(Exception ex){if(out!=null)file.failWrite(out);}
    }
    private void restoreDraft(){
        try{
            android.util.AtomicFile file=new android.util.AtomicFile(draft());
            JSONObject data=new JSONObject(new String(file.readFully(),StandardCharsets.UTF_8));
            String uri=data.optString("source");if(!uri.isEmpty())source=Uri.parse(uri);
            lyrics.setText(data.optString("text"));lyrics.setSelection(Math.min(lyrics.length(),Math.max(0,data.optInt("cursor"))));position=data.optInt("position");
        }catch(Exception ignored){}
    }
    private void saveLrc(){
        try{
            pendingExport=LyricTiming.export(lyrics.getText().toString(),duration);
            pausePlayback();persist();
            Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);intent.setType("application/octet-stream");intent.addCategory(Intent.CATEGORY_OPENABLE);
            String filename=name(source).replaceFirst("\\.[^.]+$","");
            intent.putExtra(Intent.EXTRA_TITLE,filename+".lrc");startActivityForResult(intent,SAVE_LRC);
        }catch(Exception ex){status.setText(ex.getMessage()==null?"Não foi possível salvar.":ex.getMessage());}
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(resultCode!=RESULT_OK||data==null||data.getData()==null){if(requestCode==SAVE_LRC)pendingExport=null;return;}
        if(requestCode==PICK_VIDEO){
            Uri chosen=data.getData();
            try{getContentResolver().takePersistableUriPermission(chosen,data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
            if(source!=null&&!source.equals(chosen)){
                // Keep words, but do not carry the old recording's timing into a different video.
                StringBuilder plain=new StringBuilder();
                for(String line:lyrics.getText().toString().split("\n",-1)){
                    String words=LyricTiming.lyric(line);if(!words.trim().isEmpty())plain.append(words).append('\n');
                }
                lyrics.setText(plain.toString());undo.clear();position=0;
            }
            source=chosen;openVideo(0);persist();
        }else if(requestCode==SAVE_LRC&&pendingExport!=null){
            try(OutputStream out=getContentResolver().openOutputStream(data.getData(),"wt")){
                if(out==null)throw new IOException("Arquivo indisponível");
                out.write(pendingExport.getBytes(StandardCharsets.UTF_8));status.setText("Letra sincronizada salva em LRC.");
            }catch(Exception ex){status.setText("Não foi possível gravar o LRC.");}
            pendingExport=null;
        }
    }
    @Override protected void onResume(){super.onResume();foreground=true;handler.removeCallbacks(tick);handler.post(tick);}
    @Override protected void onPause(){foreground=false;handler.removeCallbacks(tick);pausePlayback();persist();super.onPause();}
    @Override protected void onSaveInstanceState(Bundle out){
        persist();if(source!=null)out.putString("source",source.toString());out.putInt("position",now());out.putString("pendingExport",pendingExport);super.onSaveInstanceState(out);
    }
    @Override protected void onDestroy(){generation++;handler.removeCallbacks(tick);if(video!=null)video.stopPlayback();super.onDestroy();}
}
