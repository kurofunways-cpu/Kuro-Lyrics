package io.github.kurofunways.lyrics;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.security.MessageDigest;

public final class AnalysisActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Future<?> task;
    private Uri document;
    private File directory;
    private TextView status;
    private Button start, deepButton;
    private JSONObject manual=new JSONObject();
    private Spinner filter;
    private ListView list;
    private JSONArray rows=new JSONArray();
    private boolean busy, editing;
    private volatile boolean cancelling;
    private final Set<String> pending=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final ArrayDeque<String> deleteQueue=new ArrayDeque<>();
    private TextView queueStatus;
    private File liveDirectory;
    private volatile Thread analysisThread;
    private boolean refreshing, scrolling;
    private String currentFilter="Todas";
    private final Set<String> knownEntries=new LinkedHashSet<>();
    private ArrayAdapter<JSONObject> cardAdapter;
    private String playbackId;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private boolean visible,liveDirty,liveQueued;
    private final Runnable liveRefresh=()->{liveQueued=false;if(visible&&liveDirty&&!isDestroyed())refreshRows();};
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        document=getIntent().getData();
        if(document==null){finish();return;}
        String name=getIntent().getStringExtra("archiveName");
        directory=new File(getFilesDir(),"scene-index-v1/"+key(document.toString()));
        LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setBackgroundColor(Cinema.BACKGROUND);root.setPadding(dp(16),dp(12),dp(16),dp(12));
        root.setOnApplyWindowInsetsListener((v,i)->{
            if(Build.VERSION.SDK_INT>=30){android.graphics.Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(dp(16)+a.left,dp(12)+a.top,dp(16)+a.right,dp(12)+a.bottom);}
            else v.setPadding(dp(16)+i.getSystemWindowInsetLeft(),dp(12)+i.getSystemWindowInsetTop(),dp(16)+i.getSystemWindowInsetRight(),dp(12)+i.getSystemWindowInsetBottom());
            return WindowInsets.CONSUMED;
        });
        setContentView(root);root.requestApplyInsets();
        Button back=Cinema.button(this,"‹  Voltar à biblioteca",false);root.addView(back,new LinearLayout.LayoutParams(-1,dp(48)));back.setOnClickListener(v->onBackPressed());
        TextView title=new TextView(this);title.setText(name==null?"Análise de cenas":name);title.setTextColor(Color.WHITE);title.setTextSize(21);title.setTypeface(null,android.graphics.Typeface.BOLD);title.setPadding(0,dp(16),0,dp(8));root.addView(title);
        status=new TextView(this);status.setTextColor(0xffc7b9bf);status.setTextSize(13);status.setText("IA especializada em imagens de anime, offline. Até 8 quadros por vídeo; categorias são estimativas.");root.addView(status);
        queueStatus=new TextView(this);queueStatus.setTextColor(0xfff6a0a8);queueStatus.setTextSize(13);queueStatus.setVisibility(View.GONE);root.addView(queueStatus);
        start=Cinema.button(this,SceneClassifier.installed(this)?"Analisar ZIP":"Baixar IA de anime (~395 MB)",true);root.addView(start,new LinearLayout.LayoutParams(-1,dp(52)));start.setOnClickListener(v->begin(false));
        deepButton=Cinema.button(this,ActionModel.installed(this)?"Análise profunda · vídeo":"Análise profunda · +128 MB",false);
        root.addView(deepButton,new LinearLayout.LayoutParams(-1,dp(46)));deepButton.setOnClickListener(v->begin(true));
        filter=new Spinner(this);root.addView(filter,new LinearLayout.LayoutParams(-1,dp(48)));
        list=new ListView(this);list.setDividerHeight(dp(5));root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        list.setOnScrollListener(new AbsListView.OnScrollListener(){
            public void onScrollStateChanged(AbsListView view,int state){scrolling=state!=SCROLL_STATE_IDLE;}
            public void onScroll(AbsListView view,int first,int count,int total){}
        });
        list.setOnItemClickListener((parent,view,position,id)->{
            Object item=parent.getItemAtPosition(position);
            if(!(item instanceof JSONObject))return;
            JSONObject row=(JSONObject)item;
            if(pending.contains(row.optString("entry")))return;
            Intent intent=new Intent(this,ClipActivity.class);
            intent.setData(document);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.putExtra("entry",row.optString("entry"));
            intent.putExtra("positionMs",row.optLong("ms",-1));
            intent.putExtra("parentUri",getIntent().getStringExtra("parentUri"));
            ArrayList<String> sequence=new ArrayList<>();
            for(int i=0;i<cardAdapter.getCount();i++){
                JSONObject card=cardAdapter.getItem(i);
                if(card!=null&&!pending.contains(card.optString("entry")))sequence.add(card.optString("entry"));
            }
            PlaybackSession.close(playbackId);
            playbackId=PlaybackSession.open(sequence,row.optString("entry"),new PlaybackSession.Owner(){
                public void delete(String entry){enqueueDelete(entry);}
                public Uri document(){return document;}
            });
            intent.putExtra("playbackId",playbackId);
            startActivityForResult(intent,21);
        });
        list.setOnItemLongClickListener((parent,view,position,id)->{
            if(busy||editing)return true;
            Object item=parent.getItemAtPosition(position);
            if(item instanceof JSONObject)correct((JSONObject)item);
            return true;
        });
        filter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int pos,long id){
                if(!refreshing&&pos>=0&&pos<categories.size()&&!currentFilter.equals(categories.get(pos))){currentFilter=categories.get(pos);showRows(pos,false);}
            }
            public void onNothingSelected(AdapterView<?> p){}
        });
        load();
    }
    static String key(String uri){
        try{byte[] bytes=MessageDigest.getInstance("SHA-256").digest(uri.getBytes("UTF-8"));StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();}
        catch(Exception ex){throw new IllegalStateException(ex);}
    }
    private static void delete(File f){File[] children=f.listFiles();if(children!=null)for(File c:children)delete(c);f.delete();}
    private void post(String s){WorkService.update(this,s,-1);runOnUiThread(()->{if(!isDestroyed()&&!isFinishing())status.setText(s);});}
    // Rebuilding the whole list for every clip is expensive in large ZIPs and useless off screen.
    private void refreshSoon(){liveDirty=true;if(visible&&!liveQueued){liveQueued=true;ui.postDelayed(liveRefresh,1200);}}
    @Override protected void onResume(){super.onResume();visible=true;WorkService.dismissReady(this);if(liveDirty)refreshSoon();}
    @Override protected void onPause(){visible=false;super.onPause();}
    private void begin(boolean deep){
        if(busy){cancelling=true;Thread thread=analysisThread;if(thread!=null)thread.interrupt();start.setEnabled(false);status.setText("Cancelando...");return;}
        if(editing||!deleteQueue.isEmpty())return;
        busy=true;cancelling=false;start.setText("Cancelar análise");deepButton.setEnabled(false);
        final String savedManual=manual.toString();
        WorkService.askNotifications(this);WorkService.begin(this,this,"Análise de cenas");
        Context context=getApplicationContext();
        task=worker.submit(()->{
            analysisThread=Thread.currentThread();
            File staged=null;
            String failure=null;
            try{
                if(cancelling)throw new InterruptedException();
                SceneClassifier.ensure(context,this::post);
                if(deep){
                    ActivityManager manager=(ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
                    ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();manager.getMemoryInfo(info);
                    if(info.lowMemory||info.availMem<900L*1024*1024)throw new IOException("Memória insuficiente para dois modelos. Use a análise normal.");
                    ActionModel.ensure(context,this::post);
                }
                post("Carregando modelo local...");
                File parent=directory.getParentFile();if(!parent.mkdirs()&&!parent.isDirectory())throw new IOException("Pasta de resultados inacessível");
                staged=new File(parent,directory.getName()+"-tmp-"+System.nanoTime());if(!staged.mkdir())throw new IOException("Falha ao criar índice");
                final File currentStage=staged;
                SceneIndex.Listener listener=new SceneIndex.Listener(){
                    public void entries(List<String> names){runOnUiThread(()->{if(!isDestroyed()&&!isFinishing()&&busy){liveDirectory=currentStage;seedRows(names);}});}
                    public void clip(String name,JSONArray result){runOnUiThread(()->{if(!isDestroyed()&&!isFinishing()&&busy){liveDirectory=currentStage;replaceLive(name,result);}});}
                };
                SceneIndex.Report report;
                try(SceneClassifier classifier=new SceneClassifier(context);ActionModel action=deep?new ActionModel(context):null){report=SceneIndex.analyze(context,document,staged,classifier,action,this::post,listener,pending);}
                SceneIndex.check();
                try(FileOutputStream out=new FileOutputStream(new File(staged,"index.json"))){out.write(report.json().put("manual",new JSONObject(savedManual)).toString().getBytes("UTF-8"));}
                File old=new File(parent,directory.getName()+"-old");delete(old);
                if(directory.exists()&&!directory.renameTo(old))throw new IOException("Não foi possível substituir índice");
                if(!staged.renameTo(directory)){old.renameTo(directory);throw new IOException("Não foi possível salvar índice");}
                delete(old);staged=null;
            }catch(InterruptedException ex){failure="Análise cancelada. Resultados anteriores preservados.";}
            catch(OutOfMemoryError ex){failure="Memória insuficiente. Resultados anteriores preservados. Feche outros aplicativos e tente de novo.";}
            catch(Exception|LinkageError ex){failure=Thread.currentThread().isInterrupted()?"Análise cancelada.":("Falha: "+(ex.getMessage()==null?ex.getClass().getSimpleName():ex.getMessage()));}
            finally{
                if(staged!=null)delete(staged);
                analysisThread=null;
                Thread.interrupted();
                final String message=failure;
                WorkService.end(this,this);
                runOnUiThread(()->{
                    if(!visible&&!isFinishing()&&!isDestroyed())WorkService.ready(this,message==null?"Análise concluída":"Análise encerrada",message==null?"Toque para ver as cenas.":message);
                    if(!isDestroyed()&&!isFinishing()){
                    busy=false;cancelling=false;liveDirectory=null;load();
                    if(message!=null)status.setText(message);
                    updateControls();drainDeletes();
                }});
            }
        });
    }
    private void updateControls(){
        start.setEnabled(busy?!cancelling:!editing&&pending.isEmpty());
        deepButton.setEnabled(!busy&&!editing&&pending.isEmpty());
        if(!busy)start.setText(SceneClassifier.installed(this)?"Analisar novamente":"Baixar IA de anime (~395 MB)");
        deepButton.setText(ActionModel.installed(this)?"Análise profunda · vídeo":"Análise profunda · +128 MB");
        queueStatus.setVisibility(pending.isEmpty()?View.GONE:View.VISIBLE);
        queueStatus.setText(pending.size()+" exclusão(ões) · "+(busy?"aguardando análise":editing?"gravando ZIP":"na fila"));
    }
    private JSONObject placeholder(String name,String label){
        try{return new JSONObject().put("entry",name).put("category",label).put("ms",-1).put("thumb","").put("score",0);}
        catch(JSONException ex){throw new IllegalStateException(ex);}
    }
    private void seedRows(List<String> names){
        knownEntries.clear();knownEntries.addAll(names);
        JSONArray valid=new JSONArray();
        for(int i=0;i<rows.length();i++){JSONObject row=rows.optJSONObject(i);if(row!=null&&knownEntries.contains(row.optString("entry")))valid.put(row);}
        rows=valid;ensureKnownRows("Aguardando análise");refreshRows();
    }
    private void ensureKnownRows(String label){
        Set<String> existing=new HashSet<>();
        for(int i=0;i<rows.length();i++){JSONObject row=rows.optJSONObject(i);if(row!=null)existing.add(row.optString("entry"));}
        for(String name:knownEntries)if(existing.add(name))rows.put(placeholder(name,label));
    }
    private void replaceLive(String name,JSONArray result){
        if(pending.contains(name))return;
        JSONArray next=new JSONArray();boolean inserted=false;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null)continue;
            if(name.equals(row.optString("entry"))){
                if(!inserted){appendLive(next,name,result);inserted=true;}
            }else next.put(row);
        }
        if(!inserted)appendLive(next,name,result);
        rows=next;refreshSoon();
    }
    private void appendLive(JSONArray next,String name,JSONArray result){
        if(result.length()==0){next.put(placeholder(name,"Sem prévia"));return;}
        for(int i=0;i<result.length();i++){
            JSONObject row=result.optJSONObject(i);if(row==null)continue;
            try{JSONObject copy=new JSONObject(row.toString());copy.put("_live",true);next.put(copy);}catch(JSONException ignored){}
        }
    }
    private final List<String> categories=new ArrayList<>();
    private void load(){
        rows=new JSONArray();manual=new JSONObject();
        File index=new File(directory,"index.json");
        if(index.isFile()){
            try(InputStream in=new FileInputStream(index);ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
                JSONObject data=new JSONObject(out.toString("UTF-8"));rows=data.getJSONArray("rows");manual=data.optJSONObject("manual");if(manual==null)manual=new JSONObject();
                status.setText(data.getInt("scanned")+" / "+data.getInt("total")+" mídias analisadas · "+rows.length()+" cenas · "+data.getInt("skipped")+" sem resultado"+(data.optBoolean("limited")?" · limite atingido":"")+"\nCategorias sugeridas, não verificadas.");
                start.setText(SceneClassifier.installed(this)?"Analisar novamente":"Baixar IA de anime (~395 MB)");
                status.append(data.optBoolean("deep")?"\nAnálise de vídeo experimental.":"");
                status.append("\nSegure um clipe para corrigir as categorias.");
                if(!"wd-convnext-v3".equals(data.optString("engine")))status.append("\nResultado antigo (CLIP). Analise novamente com a IA de anime.");
            }catch(Exception ex){status.setText("Não foi possível abrir o índice anterior.");}
        }
        ensureKnownRows("Sem prévia");refreshRows();
    }
    private void refreshRows(){
        liveDirty=false;
        String selected=currentFilter;
        TreeMap<String,Set<String>> counts=new TreeMap<>();
        Map<String,Map<String,JSONObject>> grouped=groupedRows();
        for(Map.Entry<String,Map<String,JSONObject>> entry:grouped.entrySet())
            for(String c:entry.getValue().keySet())counts.computeIfAbsent(c,k->new HashSet<>()).add(entry.getKey());
        categories.clear();categories.add("Todas");categories.addAll(counts.keySet());
        ArrayList<String> labels=new ArrayList<>();labels.add("Todas ("+grouped.size()+")");
        for(String c:counts.keySet())labels.add(c+" ("+counts.get(c).size()+")");
        ArrayAdapter<String> options=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);options.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        int selectedPosition=Math.max(0,categories.indexOf(selected));
        currentFilter=categories.get(selectedPosition);
        refreshing=true;filter.setAdapter(options);filter.setSelection(selectedPosition);refreshing=false;
        showRows(selectedPosition,true);
    }
    private Map<String,Map<String,JSONObject>> groupedRows(){
        Map<String,Map<String,JSONObject>> grouped=new LinkedHashMap<>();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);if(row==null)continue;
            String name=row.optString("entry"),category=row.optString("category");
            if(pending.contains(name))continue;
            Map<String,JSONObject> byTag=grouped.computeIfAbsent(name,k->new LinkedHashMap<>());
            JSONObject previous=byTag.get(category);
            if(previous==null||row.optDouble("score",0)>previous.optDouble("score",0))byTag.put(category,row);
        }
        for(Map.Entry<String,Map<String,JSONObject>> entry:grouped.entrySet()){
            Map<String,JSONObject> tags=entry.getValue();
            if(tags.size()>1){tags.remove("Indefinido");tags.remove("Outros");}
            JSONArray override=manual.optJSONArray(entry.getKey());
            if(override==null||tags.isEmpty())continue;
            JSONObject base=tags.values().iterator().next();
            Map<String,JSONObject> corrected=new LinkedHashMap<>();
            for(int i=0;i<override.length();i++){
                String label=override.optString(i);
                if(label.isEmpty())continue;
                try{
                    JSONObject row=new JSONObject(tags.containsKey(label)?tags.get(label).toString():base.toString());
                    row.put("category",label).put("source","manual").put("score",1.0);corrected.put(label,row);
                }catch(JSONException ignored){}
            }
            if(!corrected.isEmpty())entry.setValue(corrected);
        }
        return grouped;
    }
    private void showRows(int position,boolean keepScroll){
        if(position<0||position>=categories.size())return;
        ArrayList<JSONObject> visible=new ArrayList<>();
        for(Map<String,JSONObject> tags:groupedRows().values()){
            if(tags.isEmpty())continue;
            List<JSONObject> ranked=new ArrayList<>(tags.values());
            ranked.sort((x,y)->Double.compare(y.optDouble("score",0),x.optDouble("score",0)));
            JSONObject best=position==0?ranked.get(0):tags.get(categories.get(position));
            if(best==null)continue;
            try{
                JSONObject card=new JSONObject(best.toString());
                ArrayList<String> names=new ArrayList<>();
                for(JSONObject row:ranked)names.add(row.optString("category"));
                card.put("displayCategories",(manual.has(best.optString("entry"))?"Corrigido · ":"")+android.text.TextUtils.join(" · ",names));visible.add(card);
            }catch(JSONException ignored){}
        }
        int first=list.getFirstVisiblePosition(),top=list.getChildCount()>0?list.getChildAt(0).getTop():0;
        String anchor=null;
        if(cardAdapter!=null&&first>=0&&first<cardAdapter.getCount())anchor=cardAdapter.getItem(first).optString("entry");
        int target=first;
        if(anchor!=null)for(int i=0;i<visible.size();i++)if(anchor.equals(visible.get(i).optString("entry"))){target=i;break;}
        if(cardAdapter!=null){
            cardAdapter.setNotifyOnChange(false);cardAdapter.clear();cardAdapter.addAll(visible);cardAdapter.notifyDataSetChanged();
        }else{
        cardAdapter=new ArrayAdapter<JSONObject>(this,android.R.layout.simple_list_item_1,visible){
            @Override public View getView(int pos,View recycled,ViewGroup parent){
                JSONObject row=getItem(pos);
                LinearLayout card=new LinearLayout(AnalysisActivity.this);card.setGravity(Gravity.CENTER_VERTICAL);card.setPadding(dp(8),dp(8),dp(8),dp(8));card.setBackground(Cinema.round(AnalysisActivity.this,0xff191519,12));
                ImageView img=new ImageView(AnalysisActivity.this);img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                String thumb=row.optString("thumb");File base=row.optBoolean("_live")?liveDirectory:directory;
                if(base!=null&&thumb.matches("[0-9]+\\.jpg"))img.setImageBitmap(android.graphics.BitmapFactory.decodeFile(new File(base,thumb).getPath()));
                card.addView(img,new LinearLayout.LayoutParams(dp(96),dp(64)));
                TextView text=new TextView(AnalysisActivity.this);text.setTextColor(Color.WHITE);text.setTextSize(13);text.setPadding(dp(10),0,0,0);long ms=row.optLong("ms",-1);
                text.setText(row.optString("displayCategories",row.optString("category"))+"\n"+row.optString("entry")+(ms<0?"":String.format(Locale.ROOT," · %d:%02d",ms/60000,(ms/1000)%60)));
                text.setMaxLines(5);card.addView(text,new LinearLayout.LayoutParams(0,-2,1));
                TextView action=new TextView(AnalysisActivity.this);action.setText(row.optString("entry").toLowerCase(Locale.ROOT).matches(".*\\.(jpg|jpeg|png|webp)$")?"Ver":"▶");
                action.setTextColor(0xfff6a0a8);action.setTextSize(20);action.setPadding(dp(8),0,dp(4),0);
                card.addView(action,new LinearLayout.LayoutParams(-2,-2));
                return card;
            }
        };
        list.setAdapter(cardAdapter);
        }
        if(keepScroll&&!scrolling&&!visible.isEmpty())list.setSelectionFromTop(Math.max(0,Math.min(target,visible.size()-1)),top);
        else if(!keepScroll&&!visible.isEmpty())list.setSelection(0);
    }
    private void correct(JSONObject row){
        String name=row.optString("entry");
        TreeSet<String> all=new TreeSet<>(Arrays.asList("Romance","Ação","Sangue","Choro","Tristeza","Fogo","Explosão","Morte","Beijo","Dança","Praia / piscina","Alegria","Raiva","Medo","Chuva","Natureza","Cidade","Abraço","Armas","Céu","Noite","Água","Caminhando","Correndo","Veículos","Interior","Personagem","Olhos","Mãos","Comida","Sono","Música","Neve","Indefinido"));
        Map<String,JSONObject> current=groupedRows().get(name);
        if(current!=null)all.addAll(current.keySet());
        String[] choices=all.toArray(new String[0]);boolean[] checked=new boolean[choices.length];
        for(int i=0;i<choices.length;i++)checked[i]=current!=null&&current.containsKey(choices[i]);
        new AlertDialog.Builder(this).setTitle("Corrigir categorias")
            .setMultiChoiceItems(choices,checked,(dialog,which,isChecked)->checked[which]=isChecked)
            .setPositiveButton("Salvar",(dialog,which)->{
                JSONArray chosen=new JSONArray();for(int i=0;i<choices.length;i++)if(checked[i])chosen.put(choices[i]);
                if(chosen.length()==0)chosen.put("Indefinido");
                saveCorrection(name,chosen);
            }).setNeutralButton("Usar IA",(dialog,which)->saveCorrection(name,null))
            .setNegativeButton("Cancelar",null).show();
    }
    private void saveCorrection(String entry,JSONArray chosen){
        try{
            android.util.AtomicFile file=new android.util.AtomicFile(new File(directory,"index.json"));
            JSONObject index=new JSONObject(new String(file.readFully(),java.nio.charset.StandardCharsets.UTF_8));
            JSONObject updated=index.optJSONObject("manual");if(updated==null)updated=new JSONObject();
            if(chosen==null)updated.remove(entry);else updated.put(entry,chosen);
            index.put("manual",updated);
            FileOutputStream out=file.startWrite();
            try{out.write(index.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));file.finishWrite(out);}
            catch(Exception ex){file.failWrite(out);throw ex;}
            load();
        }catch(Exception ex){Toast.makeText(this,"Não foi possível salvar correção",Toast.LENGTH_LONG).show();}
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode!=21)return;
        PlaybackSession.close(playbackId);playbackId=null;
        if(resultCode!=RESULT_OK||data==null)return;
        enqueueDelete(data.getStringExtra("deleteEntry"));
    }
    private void enqueueDelete(String removed){
        if(removed==null||removed.isEmpty()||!pending.add(removed))return;
        deleteQueue.add(removed);
        refreshRows();updateControls();drainDeletes();
    }
    private void drainDeletes(){
        if(busy||editing||deleteQueue.isEmpty()){updateControls();return;}
        String removed=deleteQueue.removeFirst();
        String parent=getIntent().getStringExtra("parentUri");
        Uri original=document;
        File previous=directory;
        editing=true;updateControls();
        // Rewriting a ZIP continues after this screen closes, so it has its own token.
        Object editToken=new Object();
        WorkService.begin(this,editToken,"Exclusão de clipe");
        worker.submit(()->{
            ArchiveEdit.Result outcome=null;String error=null;boolean indexOkay=true;
            try{
                if(parent==null)throw new IOException("Pasta sem autorização de edição");
                outcome=ArchiveEdit.remove(getApplicationContext(),original,Uri.parse(parent),removed);
                try{updateDeletedIndex(previous,outcome.uri,removed);}
                catch(Exception ex){indexOkay=false;}
            }catch(Exception|OutOfMemoryError ex){error=ex.getMessage()==null?"Falha ao excluir":ex.getMessage();}
            finally{WorkService.end(getApplicationContext(),editToken);}
            final ArchiveEdit.Result done=outcome;final String message=error;final boolean saved=indexOkay;
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing())return;
                editing=false;pending.remove(removed);
                if(done!=null){
                    knownEntries.remove(removed);
                    document=done.uri;getIntent().setData(document);
                    directory=new File(getFilesDir(),"scene-index-v1/"+key(document.toString()));
                    setResult(RESULT_OK);
                    if(saved)load();else{
                        JSONArray kept=new JSONArray();for(int i=0;i<rows.length();i++){JSONObject row=rows.optJSONObject(i);if(row!=null&&!removed.equals(row.optString("entry")))kept.put(row);}
                        rows=kept;manual.remove(removed);refreshRows();status.setText("Clipe excluído. Reanalise para atualizar o índice.");
                    }
                    Toast.makeText(this,done.warning==null?"Clipe excluído do ZIP.":done.warning,Toast.LENGTH_LONG).show();
                }else{knownEntries.add(removed);ensureKnownRows("Sem prévia");refreshRows();Toast.makeText(this,"Falha na exclusão: "+message,Toast.LENGTH_LONG).show();}
                updateControls();drainDeletes();
            });
        });
    }
    private void updateDeletedIndex(File previous,Uri next,String removed)throws Exception{
        File target=new File(getFilesDir(),"scene-index-v1/"+key(next.toString()));
        File indexPath=new File(previous,"index.json");
        if(!indexPath.isFile())return;
        android.util.AtomicFile atomic=new android.util.AtomicFile(indexPath);
        JSONObject index=new JSONObject(new String(atomic.readFully(),java.nio.charset.StandardCharsets.UTF_8));
        JSONArray old=index.getJSONArray("rows"),kept=new JSONArray();
        Set<String> obsolete=new HashSet<>(),retained=new HashSet<>();
        boolean analyzed=false;
        for(int i=0;i<old.length();i++){
            JSONObject row=old.getJSONObject(i);
            if(removed.equals(row.optString("entry"))){obsolete.add(row.optString("thumb"));analyzed=true;}
            else {kept.put(row);retained.add(row.optString("thumb"));}
        }
        JSONObject corrections=index.optJSONObject("manual");if(corrections!=null)corrections.remove(removed);
        index.put("rows",kept).put("total",Math.max(0,index.optInt("total")-1));
        if(analyzed)index.put("scanned",Math.max(0,index.optInt("scanned")-1));
        else index.put("skipped",Math.max(0,index.optInt("skipped")-1));
        FileOutputStream out=atomic.startWrite();
        try{out.write(index.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));atomic.finishWrite(out);}
        catch(Exception ex){atomic.failWrite(out);throw ex;}
        obsolete.removeAll(retained);
        for(String thumb:obsolete)if(thumb.matches("[0-9]+\\.jpg"))new File(previous,thumb).delete();
        if(!previous.equals(target)&&(target.exists()||!previous.renameTo(target)))throw new IOException("Índice precisa ser atualizado");
    }
    @Override public void onBackPressed(){
        if(!pending.isEmpty()){Toast.makeText(this,"As exclusões continuam na fila. Você pode navegar ou cancelar a análise.",Toast.LENGTH_SHORT).show();return;}
        super.onBackPressed();
    }
    @Override protected void onDestroy(){ui.removeCallbacksAndMessages(null);WorkService.end(this,this);PlaybackSession.close(playbackId);if(editing)worker.shutdown();else{if(task!=null)task.cancel(true);worker.shutdownNow();}super.onDestroy();}
}
