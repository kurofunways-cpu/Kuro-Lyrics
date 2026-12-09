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
    private Button start;
    private Spinner filter;
    private ListView list;
    private JSONArray rows=new JSONArray();
    private boolean busy;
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
        Button back=Cinema.button(this,"‹  Voltar à biblioteca",false);root.addView(back,new LinearLayout.LayoutParams(-1,dp(48)));back.setOnClickListener(v->finish());
        TextView title=new TextView(this);title.setText(name==null?"Análise de cenas":name);title.setTextColor(Color.WHITE);title.setTextSize(21);title.setTypeface(null,android.graphics.Typeface.BOLD);title.setPadding(0,dp(16),0,dp(8));root.addView(title);
        status=new TextView(this);status.setTextColor(0xffc7b9bf);status.setTextSize(13);status.setText("IA especializada em imagens de anime, offline. Até 8 quadros por vídeo; categorias são estimativas.");root.addView(status);
        start=Cinema.button(this,SceneClassifier.installed(this)?"Analisar ZIP":"Baixar IA de anime (~395 MB)",true);root.addView(start,new LinearLayout.LayoutParams(-1,dp(52)));start.setOnClickListener(v->begin());
        filter=new Spinner(this);root.addView(filter,new LinearLayout.LayoutParams(-1,dp(48)));
        list=new ListView(this);list.setDividerHeight(dp(5));root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        list.setOnItemClickListener((parent,view,position,id)->{
            if(busy){Toast.makeText(this,"Conclua ou cancele a análise primeiro.",Toast.LENGTH_SHORT).show();return;}
            Object item=parent.getItemAtPosition(position);
            if(!(item instanceof JSONObject))return;
            JSONObject row=(JSONObject)item;
            Intent intent=new Intent(this,ClipActivity.class);
            intent.setData(document);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.putExtra("entry",row.optString("entry"));
            intent.putExtra("positionMs",row.optLong("ms",-1));
            intent.putExtra("parentUri",getIntent().getStringExtra("parentUri"));
            startActivityForResult(intent,21);
        });
        filter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int pos,long id){showRows(pos);}
            public void onNothingSelected(AdapterView<?> p){}
        });
        load();
    }
    private static String key(String uri){
        try{byte[] bytes=MessageDigest.getInstance("SHA-256").digest(uri.getBytes("UTF-8"));StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();}
        catch(Exception ex){throw new IllegalStateException(ex);}
    }
    private static void delete(File f){File[] children=f.listFiles();if(children!=null)for(File c:children)delete(c);f.delete();}
    private void post(String s){runOnUiThread(()->{if(!isDestroyed()&&!isFinishing())status.setText(s);});}
    private void begin(){
        if(busy){if(task!=null)task.cancel(true);start.setEnabled(false);status.setText("Cancelando...");return;}
        busy=true;start.setText("Cancelar análise");
        Context context=getApplicationContext();
        task=worker.submit(()->{
            File staged=null;
            try{
                SceneClassifier.ensure(context,this::post);
                post("Carregando modelo local...");
                File parent=directory.getParentFile();if(!parent.mkdirs()&&!parent.isDirectory())throw new IOException("Pasta de resultados inacessível");
                staged=new File(parent,directory.getName()+"-tmp-"+System.nanoTime());if(!staged.mkdir())throw new IOException("Falha ao criar índice");
                SceneIndex.Report report;
                try(SceneClassifier classifier=new SceneClassifier(context)){report=SceneIndex.analyze(context,document,staged,classifier,this::post);}
                SceneIndex.check();
                try(FileOutputStream out=new FileOutputStream(new File(staged,"index.json"))){out.write(report.json().toString().getBytes("UTF-8"));}
                File old=new File(parent,directory.getName()+"-old");delete(old);
                if(directory.exists()&&!directory.renameTo(old))throw new IOException("Não foi possível substituir índice");
                if(!staged.renameTo(directory)){old.renameTo(directory);throw new IOException("Não foi possível salvar índice");}
                delete(old);staged=null;
                runOnUiThread(()->{if(!isDestroyed()&&!isFinishing())load();});
            }catch(InterruptedException ex){post("Análise cancelada. Resultados anteriores preservados.");}
            catch(Exception|LinkageError ex){post(Thread.currentThread().isInterrupted()?"Análise cancelada.":("Falha: "+(ex.getMessage()==null?ex.getClass().getSimpleName():ex.getMessage())));}
            finally{
                if(staged!=null)delete(staged);
                runOnUiThread(()->{if(!isDestroyed()&&!isFinishing()){busy=false;start.setEnabled(true);start.setText(SceneClassifier.installed(this)?"Analisar novamente":"Baixar IA de anime (~395 MB)");}});
            }
        });
    }
    private final List<String> categories=new ArrayList<>();
    private void load(){
        rows=new JSONArray();
        File index=new File(directory,"index.json");
        if(index.isFile()){
            try(InputStream in=new FileInputStream(index);ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
                JSONObject data=new JSONObject(out.toString("UTF-8"));rows=data.getJSONArray("rows");
                status.setText(data.getInt("scanned")+" / "+data.getInt("total")+" mídias analisadas · "+rows.length()+" cenas · "+data.getInt("skipped")+" sem resultado"+(data.optBoolean("limited")?" · limite atingido":"")+"\nCategorias sugeridas, não verificadas.");
                start.setText(SceneClassifier.installed(this)?"Analisar novamente":"Baixar IA de anime (~395 MB)");
                if(!"wd-convnext-v3".equals(data.optString("engine")))status.append("\nResultado antigo (CLIP). Analise novamente com a IA de anime.");
            }catch(Exception ex){status.setText("Não foi possível abrir o índice anterior.");}
        }
        TreeMap<String,Set<String>> counts=new TreeMap<>();
        Map<String,Map<String,JSONObject>> grouped=groupedRows();
        for(Map.Entry<String,Map<String,JSONObject>> entry:grouped.entrySet())
            for(String c:entry.getValue().keySet())counts.computeIfAbsent(c,k->new HashSet<>()).add(entry.getKey());
        categories.clear();categories.add("Todas");categories.addAll(counts.keySet());
        ArrayList<String> labels=new ArrayList<>();labels.add("Todas ("+grouped.size()+")");
        for(String c:counts.keySet())labels.add(c+" ("+counts.get(c).size()+")");
        ArrayAdapter<String> options=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);options.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);filter.setAdapter(options);showRows(0);
    }
    private Map<String,Map<String,JSONObject>> groupedRows(){
        Map<String,Map<String,JSONObject>> grouped=new LinkedHashMap<>();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);if(row==null)continue;
            String name=row.optString("entry"),category=row.optString("category");
            Map<String,JSONObject> byTag=grouped.computeIfAbsent(name,k->new LinkedHashMap<>());
            JSONObject previous=byTag.get(category);
            if(previous==null||row.optDouble("score",0)>previous.optDouble("score",0))byTag.put(category,row);
        }
        for(Map<String,JSONObject> tags:grouped.values())if(tags.size()>1){tags.remove("Indefinido");tags.remove("Outros");}
        return grouped;
    }
    private void showRows(int position){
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
                card.put("displayCategories",android.text.TextUtils.join(" · ",names));visible.add(card);
            }catch(JSONException ignored){}
        }
        list.setAdapter(new ArrayAdapter<JSONObject>(this,android.R.layout.simple_list_item_1,visible){
            @Override public View getView(int pos,View recycled,ViewGroup parent){
                JSONObject row=getItem(pos);
                LinearLayout card=new LinearLayout(AnalysisActivity.this);card.setGravity(Gravity.CENTER_VERTICAL);card.setPadding(dp(8),dp(8),dp(8),dp(8));card.setBackground(Cinema.round(AnalysisActivity.this,0xff191519,12));
                ImageView img=new ImageView(AnalysisActivity.this);img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                String thumb=row.optString("thumb");if(thumb.matches("[0-9]+\\.jpg"))img.setImageBitmap(android.graphics.BitmapFactory.decodeFile(new File(directory,thumb).getPath()));
                card.addView(img,new LinearLayout.LayoutParams(dp(96),dp(64)));
                TextView text=new TextView(AnalysisActivity.this);text.setTextColor(Color.WHITE);text.setTextSize(13);text.setPadding(dp(10),0,0,0);long ms=row.optLong("ms",-1);
                text.setText(row.optString("displayCategories",row.optString("category"))+"\n"+row.optString("entry")+(ms<0?"":String.format(Locale.ROOT," · %d:%02d",ms/60000,(ms/1000)%60)));
                text.setMaxLines(5);card.addView(text,new LinearLayout.LayoutParams(0,-2,1));
                TextView action=new TextView(AnalysisActivity.this);action.setText(row.optString("entry").toLowerCase(Locale.ROOT).matches(".*\\.(jpg|jpeg|png|webp)$")?"Ver":"▶");
                action.setTextColor(0xfff6a0a8);action.setTextSize(20);action.setPadding(dp(8),0,dp(4),0);
                card.addView(action,new LinearLayout.LayoutParams(-2,-2));
                return card;
            }
        });
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode!=21||resultCode!=RESULT_OK||data==null)return;
        String removed=data.getStringExtra("deletedEntry");
        Uri next=data.getData();
        if(removed==null||next==null)return;
        setResult(RESULT_OK);
        File previous=directory;
        File target=new File(getFilesDir(),"scene-index-v1/"+key(next.toString()));
        document=next;getIntent().setData(next);
        try{
            android.util.AtomicFile atomic=new android.util.AtomicFile(new File(previous,"index.json"));
            JSONObject index=new JSONObject(new String(atomic.readFully(),java.nio.charset.StandardCharsets.UTF_8));
            JSONArray old=index.getJSONArray("rows"),kept=new JSONArray();
            Set<String> obsolete=new HashSet<>(),retained=new HashSet<>();
            for(int i=0;i<old.length();i++){
                JSONObject row=old.getJSONObject(i);
                if(removed.equals(row.optString("entry")))obsolete.add(row.optString("thumb"));
                else {kept.put(row);retained.add(row.optString("thumb"));}
            }
            index.put("rows",kept).put("total",Math.max(0,index.optInt("total")-1)).put("scanned",Math.max(0,index.optInt("scanned")-1));
            FileOutputStream out=atomic.startWrite();
            try{out.write(index.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));atomic.finishWrite(out);}
            catch(Exception ex){atomic.failWrite(out);throw ex;}
            obsolete.removeAll(retained);
            for(String thumb:obsolete)if(thumb.matches("[0-9]+\\.jpg"))new File(previous,thumb).delete();
            if(!previous.equals(target)){
                if(target.exists()||!previous.renameTo(target))throw new IOException("Índice precisa ser atualizado");
            }
            directory=target;load();
            Toast.makeText(this,"Clipe excluído do ZIP.",Toast.LENGTH_SHORT).show();
        }catch(Exception ex){
            directory=target;
            rows=new JSONArray();categories.clear();list.setAdapter(null);filter.setAdapter(null);
            status.setText("Clipe excluído. Analise novamente para atualizar o índice.");
        }
    }
    @Override protected void onDestroy(){if(task!=null)task.cancel(true);worker.shutdownNow();super.onDestroy();}
}
