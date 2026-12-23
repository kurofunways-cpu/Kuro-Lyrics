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
    private Uri source, candidate;
    private Button importButton;
    private boolean importing;
    private String importedText, importedName;
    private AutoTiming importedTiming;
    private String importedVideoId;
    private File importedFile;
    private final java.util.concurrent.ExecutorService importWorker=java.util.concurrent.Executors.newSingleThreadExecutor();
    private int oldPosition, oldDuration;
    private TextView audioCard;
    private boolean selecting;
    private VideoView video;
    private FrameLayout preview;
    private EditText lyrics;
    private TextView fileLabel,timeLabel,active,selected,status,previousVerse,nextVerse,verseMeta,progressLabel,saveSummary,stepTitle,stepHint;
    private LinearLayout videoPanel,letterPanel,markPanel,savePanel,footer,markControls;
    private ScrollView scroll;
    private Button[] steps=new Button[4];
    private Button continueButton,tools,chooseVideo;
    private int step=1;
    private int skipMs=5000;
    private ListView verseList;
    private final java.util.ArrayList<Integer> verseOffsets=new java.util.ArrayList<>();
    private final java.util.ArrayList<String> verseLines=new java.util.ArrayList<>();
    private String listedText=null;
    private int selectedRow=-1;
    private BaseAdapter verseAdapter;
    private Button skipSetting;
    private SeekBar seek;
    private Button play,mark,pause,back5,forward5,export,render;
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
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(46));p.topMargin=dp(5);parent.addView(row,p);return row;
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
        root.setFocusableInTouchMode(true);
        LinearLayout header=row(root);
        Button back=button("‹",false,this::backStep);back.setContentDescription("Voltar");
        header.addView(back,new LinearLayout.LayoutParams(dp(46),-1));
        TextView brand=label("KURO LYRICS",21,Color.WHITE);brand.setTypeface(null,android.graphics.Typeface.BOLD);brand.setPadding(dp(12),0,0,0);brand.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(brand,new LinearLayout.LayoutParams(0,-1,1));
        tools=button("⋯",false,this::showTools);tools.setContentDescription("Ajustes de marcação");header.addView(tools,new LinearLayout.LayoutParams(dp(46),-1));
        LinearLayout tabs=row(root);
        String[] names={"Vídeo","Letra","Marcação","Salvar"};
        for(int i=0;i<4;i++){final int target=i+1;steps[i]=button(target+" · "+names[i],false,()->showStep(target));steps[i].setTextSize(11);steps[i].setPadding(dp(3),0,dp(3),0);add(tabs,steps[i]);}
        stepTitle=label("",22,Color.WHITE);stepTitle.setTypeface(null,android.graphics.Typeface.BOLD);stepTitle.setPadding(0,dp(10),0,0);root.addView(stepTitle);
        stepHint=label("",13,0xffc7b9bf);stepHint.setPadding(0,0,0,dp(8));root.addView(stepHint);
        scroll=new ScrollView(this);scroll.setFillViewport(false);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout body=new LinearLayout(this);body.setOrientation(1);scroll.addView(body,new ScrollView.LayoutParams(-1,-2));
        videoPanel=new LinearLayout(this);videoPanel.setOrientation(1);body.addView(videoPanel,new LinearLayout.LayoutParams(-1,-2));
        fileLabel=label("Nenhum arquivo selecionado",12,0xffc7b9bf);fileLabel.setMaxLines(2);videoPanel.addView(fileLabel);
        chooseVideo=button("Escolher arquivo de áudio ou vídeo",false,this::pickVideo);
        videoPanel.addView(chooseVideo,new LinearLayout.LayoutParams(-1,dp(42)));
        importButton=button("Importar música por link",true,this::importLink);videoPanel.addView(importButton,new LinearLayout.LayoutParams(-1,dp(46)));
        preview=new FrameLayout(this);preview.setBackground(Cinema.round(this,Color.BLACK,14));preview.setClipToOutline(true);
        int height=getResources().getConfiguration().screenHeightDp;
        videoPanel.addView(preview,new LinearLayout.LayoutParams(-1,dp(height<650?110:156)));
        preview.setOnClickListener(v->toggle());
        audioCard=label("♫\nÁudio",24,0xfff6a0a8);audioCard.setGravity(Gravity.CENTER);audioCard.setBackground(Cinema.round(this,0xff191519,14));
        preview.addView(audioCard,new FrameLayout.LayoutParams(-1,-1));audioCard.setVisibility(View.GONE);audioCard.setOnClickListener(v->toggle());
        active=label("",16,Color.WHITE);active.setGravity(Gravity.CENTER);active.setPadding(dp(8),dp(6),dp(8),dp(6));active.setBackgroundColor(0xAA000000);
        FrameLayout.LayoutParams ap=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);preview.addView(active,ap);active.setVisibility(View.GONE);
        timeLabel=label("00:00.00 / 00:00.00",12,0xffc7b9bf);timeLabel.setGravity(Gravity.CENTER);videoPanel.addView(timeLabel);
        seek=new SeekBar(this);seek.setMax(1);videoPanel.addView(seek,new LinearLayout.LayoutParams(-1,dp(32)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=true;}
            public void onProgressChanged(SeekBar s,int progress,boolean user){if(user)showTime(progress);}
            public void onStopTrackingTouch(SeekBar s){dragging=false;seekTo(s.getProgress());}
        });
        letterPanel=new LinearLayout(this);letterPanel.setOrientation(1);body.addView(letterPanel,new LinearLayout.LayoutParams(-1,-2));
        TextView heading=label("Cole ou edite a letra completa",16,Color.WHITE);letterPanel.addView(heading);
        lyrics=new EditText(this){
            @Override protected void onSelectionChanged(int a,int b){super.onSelectionChanged(a,b);if(selected!=null)updateSelected();}
        };
        lyrics.setTextColor(Color.WHITE);lyrics.setHintTextColor(0xff9f929a);lyrics.setHint("Um verso por linha…");
        lyrics.setTextSize(16);lyrics.setGravity(Gravity.TOP|Gravity.START);
        lyrics.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        lyrics.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_TEXT)});
        lyrics.setBackground(Cinema.round(this,0xff191519,12));lyrics.setPadding(dp(12),dp(10),dp(12),dp(10));
        lyrics.setVerticalScrollBarEnabled(true);lyrics.setOnTouchListener((v,e)->{v.getParent().requestDisallowInterceptTouchEvent(e.getActionMasked()!=MotionEvent.ACTION_UP&&e.getActionMasked()!=MotionEvent.ACTION_CANCEL);return false;});
        letterPanel.addView(lyrics,new LinearLayout.LayoutParams(-1,dp(Math.max(180,Math.min(360,height/2)))));
        letterPanel.addView(label("Os tempos existentes são preservados. Toque numa linha para escolher por onde começar.",12,0xffc7b9bf));
        markPanel=new LinearLayout(this);markPanel.setOrientation(1);body.addView(markPanel,new LinearLayout.LayoutParams(-1,-2));
        previousVerse=label("",13,0xffc7b9bf);
        verseMeta=label("",12,0xfff6a0a8);verseMeta.setGravity(Gravity.CENTER);verseMeta.setPadding(0,dp(4),0,0);markPanel.addView(verseMeta);
        selected=verseCard(markPanel,20,true);selected.setOnClickListener(v->chooseVerse());selected.setContentDescription("Escolher verso");
        nextVerse=label("",13,0xffc7b9bf);
        verseList=new ListView(this);verseList.setDivider(null);verseList.setDividerHeight(dp(4));
        verseList.setOnTouchListener((v,e)->{v.getParent().requestDisallowInterceptTouchEvent(e.getActionMasked()!=MotionEvent.ACTION_UP&&e.getActionMasked()!=MotionEvent.ACTION_CANCEL);return false;});
        verseAdapter=new BaseAdapter(){
            public int getCount(){return verseLines.size();}
            public Object getItem(int i){return verseLines.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View recycled,android.view.ViewGroup parent){
                String raw=verseLines.get(i);long time=LyricTiming.time(raw);String words=LyricTiming.lyric(raw);
                LinearLayout item=new LinearLayout(LyricsActivity.this);item.setGravity(Gravity.CENTER_VERTICAL);item.setPadding(dp(8),dp(8),dp(8),dp(8));item.setMinimumHeight(dp(44));
                boolean current=i==selectedRow;
                android.graphics.drawable.GradientDrawable bg=Cinema.round(LyricsActivity.this,current?0xff651b2c:0xff201c22,9);if(current)bg.setStroke(dp(1),0xffec4668);item.setBackground(bg);
                TextView number=label(Integer.toString(i+1),12,current?Color.WHITE:0xffc7b9bf);item.addView(number,new LinearLayout.LayoutParams(dp(28),-2));
                TextView line=label(words.trim().isEmpty()?"Pausa":words,14,Color.WHITE);line.setMaxLines(3);item.addView(line,new LinearLayout.LayoutParams(0,-2,1));
                TextView stamp=label(time<0?"—":LyricTiming.stamp(time),11,0xffe6c6cc);stamp.setPadding(dp(5),0,0,0);item.addView(stamp,new LinearLayout.LayoutParams(-2,-2));return item;
            }
        };
        verseList.setAdapter(verseAdapter);verseList.setOnItemClickListener((parent,v,i,id)->select(verseOffsets.get(i)));
        markPanel.addView(verseList,new LinearLayout.LayoutParams(-1,dp(Math.max(144,Math.min(240,height/4)))));
        progressLabel=label("",12,0xffc7b9bf);progressLabel.setGravity(Gravity.CENTER);markPanel.addView(progressLabel);
        savePanel=new LinearLayout(this);savePanel.setOrientation(1);body.addView(savePanel,new LinearLayout.LayoutParams(-1,-2));
        saveSummary=label("",17,Color.WHITE);saveSummary.setPadding(dp(12),dp(16),dp(12),dp(16));saveSummary.setBackground(Cinema.round(this,0xff191519,12));savePanel.addView(saveSummary);
        savePanel.addView(label("O MP4 terá a letra incorporada e o áudio original. Se a origem for somente áudio, a montagem usa fotos e clipes de todos os ZIPs da pasta. Use Analisar ZIPs para combinar cenas com versos. O LRC continua disponível separadamente.",13,0xffc7b9bf));
        footer=new LinearLayout(this);footer.setOrientation(1);root.addView(footer,new LinearLayout.LayoutParams(-1,-2));
        status=label("Escolha um arquivo para começar.",12,0xffc7b9bf);status.setMaxLines(2);status.setPadding(0,dp(3),0,0);footer.addView(status);
        markControls=new LinearLayout(this);markControls.setOrientation(1);footer.addView(markControls);
        LinearLayout player=row(markControls);
        skipMs=Math.max(100,Math.min(60000,getPreferences(MODE_PRIVATE).getInt("skipMs",5000)));
        back5=button("−5 s",false,()->seekTo((long)now()-skipMs));play=button("▶ Reproduzir",true,this::toggle);forward5=button("+5 s",false,()->seekTo((long)now()+skipMs));
        back5.setOnLongClickListener(v->{chooseSkip();return true;});forward5.setOnLongClickListener(v->{chooseSkip();return true;});
        add(player,back5);add(player,play);add(player,forward5);
        skipSetting=button("Intervalo",false,this::chooseSkip);LinearLayout.LayoutParams sk=new LinearLayout.LayoutParams(-1,dp(36));sk.topMargin=dp(3);markControls.addView(skipSetting,sk);updateSkip();
        LinearLayout markers=row(markControls);
        mark=button("Marcar verso",true,()->edit(0));pause=button("Marcar pausa",false,()->edit(1));add(markers,mark);add(markers,pause);
        LinearLayout navigation=row(markControls);add(navigation,button("‹ Anterior",false,()->move(-1)));add(navigation,button("Próximo ›",false,()->move(1)));
        continueButton=button("Continuar ›",true,()->{if(step==2&&source==null)showStep(1);else showStep(step+1);});LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,dp(48));cp.topMargin=dp(7);footer.addView(continueButton,cp);
        render=button("Gerar vídeo MP4",true,this::renderVideo);LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,dp(52));rp.topMargin=dp(7);footer.addView(render,rp);
        export=button("Salvar apenas LRC",false,this::saveLrc);LinearLayout.LayoutParams ep=new LinearLayout.LayoutParams(-1,dp(48));ep.topMargin=dp(7);footer.addView(export,ep);
        lyrics.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int count,int after){}
            public void onTextChanged(CharSequence s,int st,int before,int count){if(!applying)undo.clear();updateSelected();}
            public void afterTextChanged(Editable e){}
        });
        setReady(false);
        restoreDraft();
        if(state!=null){
            String uri=state.getString("source");if(uri!=null)source=Uri.parse(uri);
            position=state.getInt("position",position);step=state.getInt("step",step);
            pendingExport=state.getString("pendingExport");
        }
        if(source==null)step=lyrics.length()>0&&step==2?2:1;else if(step>=3&&LyricTiming.focus(lyrics.getText().toString(),cursor()).total==0)step=2;
        showStep(step);
        updateSelected();
        root.requestFocus();
    }
    private TextView verseCard(LinearLayout panel,int size,boolean highlight){
        TextView v=label("",size,highlight?Color.WHITE:0xffc7b9bf);v.setGravity(Gravity.CENTER);
        v.setPadding(dp(12),dp(highlight?12:7),dp(12),dp(highlight?12:7));
        v.setMinHeight(dp(highlight?70:40));v.setMaxLines(highlight?5:3);
        android.graphics.drawable.GradientDrawable bg=Cinema.round(this,highlight?0xff351922:0xff201c22,13);
        if(highlight){bg.setStroke(dp(2),0xffec4668);v.setTypeface(null,android.graphics.Typeface.BOLD);}
        v.setBackground(bg);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(5);panel.addView(v,params);return v;
    }
    private void backStep(){if(step>1)showStep(step-1);else finish();}
    @Override public void onBackPressed(){backStep();}
    private void showStep(int target){
        if(target<1||target>4)return;
        if(selecting||importing){status.setText("Importação ou verificação em andamento…");return;}
        if(target>=3&&source==null){status.setText("Escolha o áudio correspondente na etapa Vídeo.");return;}
        if(target>=3&&LyricTiming.focus(lyrics.getText().toString(),cursor()).total==0){status.setText("Cole a letra antes de marcar.");return;}
        if(target==2||target==4){pausePlayback();if(video!=null){generation++;video.stopPlayback();preview.removeView(video);video=null;}setReady(false);}
        if(step==2&&target!=2){hideKeyboard();lyrics.clearFocus();}
        step=target;
        videoPanel.setVisibility(step==1||step==3?View.VISIBLE:View.GONE);
        chooseVideo.setVisibility(step==1?View.VISIBLE:View.GONE);importButton.setVisibility(step==1?View.VISIBLE:View.GONE);
        fileLabel.setVisibility(step==1?View.VISIBLE:View.GONE);
        int screen=getResources().getConfiguration().screenHeightDp;
        preview.getLayoutParams().height=dp(step==1?Math.max(156,Math.min(260,screen/3)):Math.max(80,Math.min(156,screen-550)));
        preview.requestLayout();
        letterPanel.setVisibility(step==2?View.VISIBLE:View.GONE);
        markPanel.setVisibility(step==3?View.VISIBLE:View.GONE);
        savePanel.setVisibility(step==4?View.VISIBLE:View.GONE);
        markControls.setVisibility(step==1||step==3?View.VISIBLE:View.GONE);
        // Keep playback controls on the video step, but only show marking tools on step 3.
        markControls.getChildAt(2).setVisibility(step==3?View.VISIBLE:View.GONE);
        markControls.getChildAt(3).setVisibility(step==3?View.VISIBLE:View.GONE);
        tools.setVisibility(step==3?View.VISIBLE:View.INVISIBLE);
        continueButton.setVisibility(step==4?View.GONE:View.VISIBLE);
        continueButton.setText(step==1?"Continuar para letra ›":step==2?(source==null?"Escolher áudio ›":"Começar marcação ›"):"Revisar e salvar ›");
        export.setVisibility(step==4?View.VISIBLE:View.GONE);
        render.setVisibility(step==4?View.VISIBLE:View.GONE);
        String[] titles={"Escolher arquivo","Adicionar letra","Marcar versos","Gerar vídeo"};
        String[] hints={"Selecione um áudio ou vídeo. Todas as extensões ficam visíveis.","Cole a letra, um verso por linha.","Reproduza a música e marque o início de cada verso.","Confira os versos e gere seu MP4."};
        stepTitle.setText(titles[step-1]);stepHint.setText(hints[step-1]);
        String[] names={"Vídeo","Letra","Marcação","Salvar"};
        for(int i=0;i<4;i++){
            boolean current=i+1==step,done=i+1<step;
            steps[i].setText((done?"✓":Integer.toString(i+1))+" "+names[i]);
            steps[i].setBackground(Cinema.round(this,current?0xffb91e3b:0xff282229,12));
            steps[i].setTextColor(current||done?Color.WHITE:0xffb7a9b0);
        }
        if((step==1||step==3)&&source!=null&&video==null)openVideo(position);
        if(step==4&&duration<=0){status.setText("Volte à marcação e aguarde o vídeo carregar.");}
        else status.setText(hints[step-1]);
        updateSelected();export.setEnabled(step==4&&duration>0);render.setEnabled(step==4&&duration>0);
        if(step==3&&selectedRow>=0)verseList.setSelection(Math.max(0,selectedRow-1));
        scroll.post(()->scroll.scrollTo(0,0));
    }
    private void chooseVerse(){
        String text=lyrics.getText().toString();
        java.util.ArrayList<String> names=new java.util.ArrayList<>();
        java.util.ArrayList<Integer> positions=new java.util.ArrayList<>();
        for(int p=0;p<text.length();){int e=LyricTiming.end(text,p);String raw=text.substring(p,e);if(!raw.trim().isEmpty()){positions.add(p);names.add(LyricTiming.lyric(raw).trim().isEmpty()?raw+" · Pausa":raw);}p=e+1;}
        if(names.isEmpty())return;
        new android.app.AlertDialog.Builder(this).setTitle("Escolher verso").setItems(names.toArray(new String[0]),(dialog,which)->select(positions.get(which))).setNegativeButton("Voltar",null).show();
    }
    private void updateSkip(){
        String seconds=java.math.BigDecimal.valueOf(skipMs,3).stripTrailingZeros().toPlainString().replace('.',',');
        back5.setText("−"+seconds+" s");forward5.setText("+"+seconds+" s");skipSetting.setText("Intervalo: "+seconds+" s · alterar");
    }
    private void chooseSkip(){
        EditText input=new EditText(this);input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setText(java.math.BigDecimal.valueOf(skipMs,3).stripTrailingZeros().toPlainString());input.selectAll();
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this).setTitle("Avançar / voltar (segundos)").setMessage("Escolha de 0,1 a 60 segundos.").setView(input).setPositiveButton("Salvar",null).setNegativeButton("Cancelar",null).create();
        dialog.setOnShowListener(v->dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(b->{
            try{double value=Double.parseDouble(input.getText().toString().trim().replace(',','.'));if(!Double.isFinite(value)||value<.1||value>60)throw new IllegalArgumentException();skipMs=(int)Math.round(value*1000);getPreferences(MODE_PRIVATE).edit().putInt("skipMs",skipMs).apply();updateSkip();dialog.dismiss();}catch(Exception ex){input.setError("Digite um valor entre 0,1 e 60.");}
        }));dialog.show();
    }
    private void showTools(){
        String[] choices={"Selecionar verso","Ajustar −0,25 s","Ajustar +0,25 s","Ouvir verso","Desfazer marca","Editar letra","Intervalo de avanço / retrocesso"};
        new android.app.AlertDialog.Builder(this).setTitle("Ajustes").setItems(choices,(dialog,which)->{
            switch(which){case 0:chooseVerse();break;case 1:edit(2);break;case 2:edit(3);break;case 3:if(ready)listen();break;case 4:undo();break;case 5:showStep(2);break;case 6:chooseSkip();break;}
        }).setNegativeButton("Fechar",null).show();
    }
    private void setReady(boolean value){
        ready=value;
        for(View v:new View[]{play,mark,pause,back5,forward5,seek})v.setEnabled(value);
        export.setEnabled(step==4&&duration>0);render.setEnabled(step==4&&duration>0);
    }
    private void importLink(){
        if(importing||selecting)return;
        pausePlayback();
        LinearLayout form=new LinearLayout(this);form.setOrientation(1);form.setPadding(dp(20),dp(8),dp(20),dp(8));
        EditText link=new EditText(this);link.setHint("Link do Letras.mus.br");link.setSingleLine(true);link.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);form.addView(link);
        LinearLayout advanced=new LinearLayout(this);advanced.setOrientation(1);advanced.setVisibility(View.GONE);
        Button more=button("Opções avançadas ▾",false,()->advanced.setVisibility(advanced.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));form.addView(more);form.addView(advanced);
        EditText title=new EditText(this);title.setHint("Título (se link numérico desconhecido)");title.setSingleLine(true);advanced.addView(title);
        EditText artist=new EditText(this);artist.setHint("Artista (opcional)");artist.setSingleLine(true);advanced.addView(artist);
        EditText audio=new EditText(this);audio.setHint("Link direto de áudio autorizado (opcional)");audio.setSingleLine(true);audio.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);advanced.addView(audio);
        EditText key=new EditText(this);key.setHint("Client ID Jamendo (opcional)");key.setSingleLine(true);key.setText(getPreferences(MODE_PRIVATE).getString("jamendoClient",""));advanced.addView(key);
        EditText youtube=new EditText(this);youtube.setHint("Link do YouTube (opcional)");youtube.setSingleLine(true);youtube.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);advanced.addView(youtube);
        TextView help=label("Cole o link. O aplicativo tenta importar a letra e o áudio automaticamente. Importe apenas mídia que você tenha permissão para baixar e reutilizar. Se não for possível, a sincronização online permanece disponível.",12,0xffc7b9bf);form.addView(help);
        ScrollView sv=new ScrollView(this);sv.addView(form);
        new android.app.AlertDialog.Builder(this).setTitle("Importar por link").setView(sv)
            .setPositiveButton("Buscar",(dialog,which)->{
                String id=key.getText().toString().trim();getPreferences(MODE_PRIVATE).edit().putString("jamendoClient",id).apply();
                startImport(link.getText().toString(),title.getText().toString(),artist.getText().toString(),audio.getText().toString(),id,youtube.getText().toString());
            }).setNegativeButton("Cancelar",null).show();
    }
    private void startImport(String link,String title,String artist,String audio,String key,String youtube){
        final String onlineId;
        try{onlineId=youtube.trim().isEmpty()?YouTubeLink.known(link):YouTubeLink.parse(youtube);}catch(Exception ex){status.setText("Link do YouTube inválido.");return;}
        persist();importing=true;importButton.setEnabled(false);chooseVideo.setEnabled(false);
        status.setText("Buscando música e letra…");
        WorkService.begin(this,this,"Importação da música");
        File dir=new File(getFilesDir(),"imported-music");
        importWorker.submit(()->{
            MusicImport.Result result=null;String error=null;
            try{result=MusicImport.fetch(dir,link,title,artist,audio,key,onlineId,(folder,id)->AudioDownload.youtube(getApplicationContext(),folder,id,(done,total)->runOnUiThread(()->{if(!isDestroyed()&&importing)status.setText(total>0?"Baixando áudio… "+Math.min(100,done*100/total)+"%":"Baixando áudio…");})));}catch(Exception ex){error=ex.getMessage()==null?"Falha na importação.":ex.getMessage();}
            WorkService.end(this,this);
            final MusicImport.Result found=result;final String failure=error;
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing()){if(found!=null&&found.file!=null)found.file.delete();return;}
                importing=false;importButton.setEnabled(true);chooseVideo.setEnabled(true);
                if(found==null){status.setText(failure);return;}
                if(found.file==null){
                    if(onlineId!=null&&found.words!=null){Toast.makeText(this,found.message,Toast.LENGTH_LONG).show();openOnline(found,onlineId);return;}
                    status.setText(found.message);
                    new android.app.AlertDialog.Builder(this).setTitle(found.name).setMessage(found.message)
                        .setPositiveButton("Fechar",null)
                        .setNeutralButton(found.words!=null?"Usar YouTube":"Abrir página",(dialog,which)->{
                            if(found.words!=null)chooseOnline(found);else try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(found.page)));}catch(Exception ignored){}
                        })
                        .setNegativeButton(found.words==null?"Cancelar":"Importar letra",(dialog,which)->{
                            if(found.words!=null){
                                new android.app.AlertDialog.Builder(this).setTitle("Importar letra de "+found.name)
                                    .setMessage("A letra encontrada será usada em um novo projeto. O arquivo anterior não será alterado, mas o rascunho atual será substituído. Depois escolha o áudio correspondente.")
                                    .setPositiveButton("Importar",(d2,w)->useImportedLyrics(found)).setNegativeButton("Cancelar",null).show();
                            }
                        }).show();
                    return;
                }
                oldPosition=now();oldDuration=duration;importedFile=found.file;importedText=found.words;importedName=found.name;importedTiming=found.timing;importedVideoId=found.videoId;
                candidate=Uri.fromFile(found.file);selecting=true;chooseVideo.setEnabled(false);importButton.setEnabled(false);
                openVideo(0);
                Toast.makeText(this,found.message,Toast.LENGTH_LONG).show();
            });
        });
    }
    private String restoreOnlineMarks(String videoId,int actualDuration){
        if(!YouTubeLink.valid(videoId))return null;
        try{
            JSONObject saved=new JSONObject(new String(new android.util.AtomicFile(new File(getFilesDir(),"online-"+videoId+".json")).readFully(),StandardCharsets.UTF_8));
            int previous=saved.optInt("duration",0);
            if(previous>0&&Math.abs((long)previous-actualDuration)>1500)return null;
            String value=saved.optString("text","");
            if(value.length()>MAX_TEXT)return null;
            return LyricTiming.export(value,actualDuration);
        }catch(Exception ignored){return null;}
    }
    private void openOnline(MusicImport.Result found,String id){
        persist();pausePlayback();
        Intent intent=new Intent(this,OnlineLyricsActivity.class);
        intent.putExtra("libraryTree",getIntent().getStringExtra("libraryTree"));
        intent.putExtra("videoId",id);intent.putExtra("name",found.name);intent.putExtra("lyrics",found.words);
        startActivityForResult(intent,43);
    }
    private void chooseOnline(MusicImport.Result found){
        EditText url=new EditText(this);url.setSingleLine(true);url.setHint("https://www.youtube.com/watch?v=…");url.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this).setTitle("Vídeo correspondente").setMessage("Copie o link do vídeo do Letras ou do YouTube. A música será reproduzida online para marcar a letra.").setView(url)
            .setPositiveButton("Abrir player",null).setNeutralButton("Buscar vídeo",(d,w)->{
                try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://www.youtube.com/results?search_query="+Uri.encode(found.name))));}catch(Exception ignored){}
            }).setNegativeButton("Voltar",null).create();
        dialog.setOnShowListener(v->dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(b->{
            try{String id=YouTubeLink.parse(url.getText().toString());dialog.dismiss();openOnline(found,id);}catch(Exception ex){url.setError("Link de vídeo inválido.");}
        }));dialog.show();
    }
    private void useImportedLyrics(MusicImport.Result found){
        pausePlayback();generation++;
        if(video!=null){video.stopPlayback();preview.removeView(video);video=null;}
        source=null;candidate=null;duration=0;position=0;setReady(false);
        fileLabel.setText("Nenhum arquivo selecionado");audioCard.setVisibility(View.GONE);
        seek.setMax(1);seek.setProgress(0);showTime(0);
        lyrics.setText(found.words);lyrics.setSelection(0);undo.clear();
        showStep(2);persist();
        status.setText("Letra importada. Escolha o áudio na etapa Vídeo.");
    }
    private void pickVideo(){
        if(selecting||importing)return;
        pausePlayback();
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try{startActivityForResult(intent,PICK_VIDEO);}catch(RuntimeException ex){status.setText("Seletor de vídeo indisponível.");}
    }
    private String name(Uri uri){
        if(uri!=null&&"file".equals(uri.getScheme()))return new File(uri.getPath()).getName();
        try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst()&&!c.isNull(0))return c.getString(0);
        }catch(Exception ignored){}
        return "Arquivo selecionado";
    }
    private void openVideo(int at){
        int epoch=++generation;
        setReady(false);duration=0;position=Math.max(0,at);seek.setMax(1);seek.setProgress(0);showTime(0);
        audioCard.setVisibility(View.GONE);
        final Uri opening=candidate!=null?candidate:source;
        if(video!=null){video.stopPlayback();preview.removeView(video);}
        video=new VideoView(this);VideoView current=video;current.setOnClickListener(v->toggle());
        preview.addView(current,0,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        fileLabel.setText(name(opening));status.setText("Verificando mídia…");
        current.setOnPreparedListener(mp->{
            if(epoch!=generation||current!=video)return;
            duration=current.getDuration();
            if(duration<=0){rejectMedia("Não foi possível determinar a duração.");return;}
            if(selecting){
                if(source!=null&&!source.equals(opening)){
                    StringBuilder plain=new StringBuilder();
                    for(String line:lyrics.getText().toString().split("\\n",-1)){
                        String words=LyricTiming.lyric(line);if(!words.trim().isEmpty())plain.append(words).append('\n');
                    }
                    lyrics.setText(plain.toString());undo.clear();
                }
                source=opening;candidate=null;selecting=false;chooseVideo.setEnabled(true);importButton.setEnabled(true);
                if(importedFile!=null){
                    String saved=restoreOnlineMarks(importedVideoId,duration);
                    String automatic=saved!=null?saved:importedTiming==null?null:importedTiming.suggest(importedText,duration);
                    lyrics.setText(automatic!=null?automatic:importedText==null?"":importedText);lyrics.setSelection(0);undo.clear();fileLabel.setText(importedName);importedFile=null;importedText=null;importedName=null;importedTiming=null;importedVideoId=null;
                    if(automatic!=null)Toast.makeText(this,saved!=null?"Marcações do projeto online recuperadas.":"Tempos sugeridos automaticamente. Confira a sincronização.",Toast.LENGTH_LONG).show();
                }
            }
            audioCard.setVisibility(mp.getVideoWidth()==0||mp.getVideoHeight()==0?View.VISIBLE:View.GONE);
            seek.setMax(duration);setReady(true);seekTo(position);updateSelected();persist();
            status.setText("Arquivo pronto. Reproduza a música ou continue para a letra.");
        });
        current.setOnErrorListener((mp,what,extra)->{if(epoch==generation)rejectMedia("Formato não reproduzível neste aparelho.");return true;});
        current.setOnCompletionListener(mp->{if(epoch==generation){position=duration;play.setText("Reproduzir");showTime(duration);}});
        try{current.setVideoURI(opening);}catch(Exception ex){rejectMedia("Não foi possível abrir este arquivo.");}
    }
    private void rejectMedia(String message){
        generation++;if(video!=null){video.stopPlayback();preview.removeView(video);video=null;}
        setReady(false);audioCard.setVisibility(View.GONE);
        if(selecting){
            selecting=false;candidate=null;chooseVideo.setEnabled(true);importButton.setEnabled(true);duration=oldDuration;position=oldPosition;
            if(importedFile!=null){importedFile.delete();importedFile=null;importedText=null;importedName=null;importedTiming=null;importedVideoId=null;}
            if(source!=null){openVideo(position);android.widget.Toast.makeText(this,message+" Rascunho preservado.",Toast.LENGTH_LONG).show();return;}
        }
        fileLabel.setText(source==null?"Nenhum arquivo selecionado":name(source));
        status.setText(message+" Escolha outro áudio ou vídeo.");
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
        if(lyrics==null||selected==null||saveSummary==null||progressLabel==null)return;
        String text=lyrics.getText().toString();
        int p=LyricTiming.start(text,cursor()),e=LyricTiming.end(text,p);
        String row=text.substring(p,e);
        LyricTiming.Focus focus=LyricTiming.focus(text,cursor());
        previousVerse.setText("Verso anterior\n"+(focus.previous.isEmpty()?"—":focus.previous));
        nextVerse.setText("Próximo verso\n"+(focus.next.isEmpty()?"—":focus.next));
        verseMeta.setText(focus.complete?(focus.marked==focus.total?"Marcação concluída":"Fim da letra · há versos pendentes"):"Verso atual  ("+focus.ordinal+" / "+focus.total+")"+(focus.time>=0?"  ·  "+LyricTiming.stamp(focus.time):""));
        selected.setText(focus.complete?"Fim da letra":focus.current.isEmpty()?"Selecione um verso":focus.current);
        progressLabel.setText(focus.marked+" de "+focus.total+" versos marcados");
        saveSummary.setText(focus.marked+" / "+focus.total+" versos marcados\n"+(focus.marked==focus.total&&focus.total>0?"Pronto para validar e salvar.":"Ainda há versos sem tempo."));
        if(verseList!=null){
            boolean changed=!text.equals(listedText);int old=selectedRow;
            if(changed){listedText=text;verseLines.clear();verseOffsets.clear();for(int offset=0;offset<text.length();){int end=LyricTiming.end(text,offset);String raw=text.substring(offset,end);if(!raw.trim().isEmpty()){verseOffsets.add(offset);verseLines.add(raw);}offset=end+1;}}
            selectedRow=-1;for(int i=0;i<verseOffsets.size();i++)if(verseOffsets.get(i)>=p){selectedRow=i;break;}
            if(changed||old!=selectedRow){verseAdapter.notifyDataSetChanged();if(selectedRow>=0&&step==3)verseList.setSelection(Math.max(0,selectedRow-1));}
        }
        if(mark!=null)mark.setEnabled(ready&&!focus.complete&&focus.total>0);
    }
    private void select(int p){
        if(step==2)lyrics.requestFocus();lyrics.setSelection(Math.max(0,Math.min(lyrics.length(),p)));hideKeyboard();updateSelected();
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
        if(lyrics==null||selecting)return;
        android.util.AtomicFile file=new android.util.AtomicFile(draft());FileOutputStream out=null;
        try{
            JSONObject data=new JSONObject().put("step",step).put("duration",duration).put("source",source==null?"":source.toString()).put("text",lyrics.getText().toString()).put("cursor",cursor()).put("position",now());
            out=file.startWrite();out.write(data.toString().getBytes(StandardCharsets.UTF_8));file.finishWrite(out);
        }catch(Exception ex){if(out!=null)file.failWrite(out);}
    }
    private void restoreDraft(){
        try{
            android.util.AtomicFile file=new android.util.AtomicFile(draft());
            JSONObject data=new JSONObject(new String(file.readFully(),StandardCharsets.UTF_8));
            String uri=data.optString("source");if(!uri.isEmpty())source=Uri.parse(uri);
            lyrics.setText(data.optString("text"));lyrics.setSelection(Math.min(lyrics.length(),Math.max(0,data.optInt("cursor"))));position=data.optInt("position");step=data.optInt("step",1);duration=data.optInt("duration",0);
        }catch(Exception ignored){}
    }
    private void renderVideo(){
        try{
            String timed=LyricTiming.export(lyrics.getText().toString(),duration);
            pausePlayback();persist();
            Intent intent=new Intent(this,RenderActivity.class);
            intent.putExtra("libraryTree",getIntent().getStringExtra("libraryTree"));
            intent.setData(source);intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.putExtra("lyrics",timed);intent.putExtra("duration",duration);
            intent.putExtra("filename",name(source).replaceFirst("\\.[^.]+$","")+"_lyrics.mp4");
            startActivity(intent);
        }catch(Exception ex){status.setText(ex.getMessage()==null?"Não foi possível gerar vídeo.":ex.getMessage());}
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
        if(requestCode==43){
            if(resultCode==RESULT_OK&&data!=null){String words=data.getStringExtra("timedLyrics");if(words!=null&&words.length()<=MAX_TEXT){
                pausePlayback();generation++;if(video!=null){video.stopPlayback();preview.removeView(video);video=null;}
                source=null;candidate=null;duration=0;position=0;setReady(false);lyrics.setText(words);lyrics.setSelection(0);undo.clear();showStep(1);persist();status.setText("Marcações importadas. Escolha a mesma gravação em arquivo autorizado.");
            }}return;
        }
        if(resultCode!=RESULT_OK||data==null||data.getData()==null){if(requestCode==SAVE_LRC)pendingExport=null;return;}
        if(requestCode==PICK_VIDEO){
            Uri chosen=data.getData();
            try{getContentResolver().takePersistableUriPermission(chosen,data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
            if(chosen.equals(source)&&ready)return;
            persist();oldPosition=now();oldDuration=duration;
            candidate=chosen;selecting=true;chooseVideo.setEnabled(false);
            openVideo(0);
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
        persist();if(source!=null)out.putString("source",source.toString());out.putInt("position",selecting?oldPosition:now());out.putInt("step",step);out.putString("pendingExport",pendingExport);super.onSaveInstanceState(out);
    }
    @Override protected void onDestroy(){WorkService.end(this,this);generation++;handler.removeCallbacks(tick);importWorker.shutdownNow();if(video!=null)video.stopPlayback();if(importedFile!=null)importedFile.delete();super.onDestroy();}
}
