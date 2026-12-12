package io.github.kurofunways.lyrics;

import android.content.Context;
import android.graphics.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import org.json.*;
import java.util.*;
import java.util.zip.*;
import java.io.*;
import static io.github.kurofunways.lyrics.BackgroundClips.*;

/** Read each ZIP's directory first. Stage only media needed for the final timeline. */
final class Montage implements AutoCloseable {
    interface VideoProbe { long duration(File file)throws Exception; }
    interface Progress { void show(String message); }
    private final Context context;
    private final File cache;
    private final Progress progress;
    private final List<Scene> library=new ArrayList<>();
    private final Map<Scene,File> files=new HashMap<>();
    private final Map<Scene,Long> lengths=new HashMap<>();
    private int skipped,archives;
    List<Shot> shots=Collections.emptyList();

    Montage(Context context,File cache,Progress progress){
        this.context=context;this.cache=cache;this.progress=progress;
    }
    File file(Shot shot){return files.get(shot.scene);}
    long length(Shot shot){return lengths.get(shot.scene);}
    int size(){return library.size();}
    String summary(){
        Set<Scene> shown=new HashSet<>();
        Set<String> sources=new HashSet<>();
        int matches=0;
        for(Shot shot:shots){
            shown.add(shot.scene);sources.add(shot.scene.archive);
            if(!Collections.disjoint(shot.themes,shot.scene.tags.keySet()))matches++;
        }
        return shown.size()+" mídias · "+sources.size()+"/"+archives+" ZIPs · "+matches+
            " cenas por tema"+(skipped>0?" · "+skipped+" indisponível(is)":"");
    }
    private interface Reader { void read(ZipFile zip)throws Exception; }
    private void open(Uri uri,Reader reader)throws Exception{
        ParcelFileDescriptor fd=null;
        File copy=null;
        ZipFile source=null;
        try{
            try{
                fd=context.getContentResolver().openFileDescriptor(uri,"r");
                if(fd!=null)source=new ZipFile("/proc/self/fd/"+fd.getFd());
            }catch(IOException ignored){}
            if(source==null){
                copy=File.createTempFile("archive-",".zip",cache);
                try(InputStream in=context.getContentResolver().openInputStream(uri);
                    OutputStream out=new FileOutputStream(copy)){
                    if(in==null)throw new IOException("ZIP inacessível");
                    ClipCopy.copy(in,out,Math.min(SceneIndex.MAX_STAGE,cache.getUsableSpace()-SceneIndex.MAX_ENTRY));
                }
                source=new ZipFile(copy);
            }
            reader.read(source);
        }finally{
            if(source!=null)try{source.close();}catch(IOException ignored){}
            if(fd!=null)try{fd.close();}catch(IOException ignored){}
            if(copy!=null)copy.delete();
        }
    }
    void scan(Uri tree,ZipScanner.Result found)throws Exception{
        archives=found.archives.size();
        int count=0;
        for(String path:found.archives){
            SceneIndex.check();
            progress.show("Lendo biblioteca · ZIP "+(++count)+" de "+archives);
            Uri uri=DocumentsContract.buildDocumentUriUsingTree(tree,found.documentIds.get(path));
            String key=uri.toString();
            Map<String,Scene> entries=new LinkedHashMap<>();
            try{
                open(uri,zip->{
                    Enumeration<? extends ZipEntry> all=zip.entries();
                    while(all.hasMoreElements()){
                        SceneIndex.check();
                        ZipEntry e=all.nextElement();
                        int type=SceneIndex.kind(e);
                        if(type==0)continue;
                        if(e.getSize()<=0||e.getSize()>SceneIndex.MAX_ENTRY){skipped++;continue;}
                        entries.put(e.getName(),new Scene(key,e.getName(),type==1));
                    }
                });
            }catch(InterruptedException ex){throw ex;}
            catch(Exception ex){skipped++;continue;}
            readLabels(key,entries);
            library.addAll(entries.values());
        }
    }
    private void readLabels(String key,Map<String,Scene> entries)throws InterruptedException{
        File index=new File(context.getFilesDir(),"scene-index-v1/"+AnalysisActivity.key(key)+"/index.json");
        if(!index.isFile())return;
        try(InputStream in=new FileInputStream(index);ByteArrayOutputStream data=new ByteArrayOutputStream()){
            ClipCopy.copy(in,data,16L*1024*1024);
            JSONObject json=new JSONObject(data.toString("UTF-8"));
            JSONArray rows=json.getJSONArray("rows");
            JSONObject manual=json.optJSONObject("manual");
            Map<String,Double> scores=new HashMap<>();
            for(int i=0;i<rows.length();i++){
                SceneIndex.check();
                JSONObject row=rows.getJSONObject(i);
                Scene scene=entries.get(row.optString("entry"));
                if(scene==null)continue;
                String label=row.optString("category");
                String id=scene.name+"\n"+label;
                double score=row.optDouble("score",0);
                if(score>scores.getOrDefault(id,-1.0)){
                    scores.put(id,score);
                    scene.tags.put(label,row.optLong("ms",-1));
                }
            }
            for(Scene scene:entries.values()){
                JSONArray correction=manual==null?null:manual.optJSONArray(scene.name);
                if(correction!=null){
                    Map<String,Long> old=new HashMap<>(scene.tags);
                    scene.tags.clear();
                    for(int i=0;i<correction.length();i++){
                        String label=correction.optString(i);
                        scene.tags.put(label,old.getOrDefault(label,-1L));
                    }
                }
            }
        }catch(InterruptedException ex){throw ex;}
        catch(Exception ignored){/* Missing or stale analysis does not exclude the media. */}
    }
    private void normalize(File input,File output)throws IOException{
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(input.getPath(),opts);
        if(opts.outWidth<=0||opts.outHeight<=0)throw new IOException("Imagem inválida");
        opts.inJustDecodeBounds=false;
        opts.inSampleSize=1;
        while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>2560)opts.inSampleSize*=2;
        Bitmap b=BitmapFactory.decodeFile(input.getPath(),opts);
        if(b==null)throw new IOException("Imagem inválida");
        try(FileOutputStream out=new FileOutputStream(output)){
            if(!b.compress(Bitmap.CompressFormat.JPEG,93,out))throw new IOException("Falha na imagem");
        }finally{b.recycle();}
    }
    private boolean stage(ZipFile zip,Scene scene,VideoProbe probe)throws InterruptedException{
        File raw=null,save=null;
        try{
            ZipEntry entry=zip.getEntry(scene.name);
            if(entry==null||entry.getSize()<=0||entry.getSize()>SceneIndex.MAX_ENTRY||
                cache.getUsableSpace()<SceneIndex.MAX_ENTRY+entry.getSize())return false;
            raw=File.createTempFile("media-",".tmp",cache);
            ClipCopy.entry(zip,scene.name,raw,entry.getSize());
            if(scene.image){
                save=File.createTempFile("still-",".jpg",cache);
                normalize(raw,save);
            }else{
                long length=probe.duration(raw);
                if(length<=0)return false;
                lengths.put(scene,length);
                save=raw;raw=null;
            }
            files.put(scene,save);save=null;
            return true;
        }catch(InterruptedException ex){throw ex;}
        catch(Exception ex){return false;}
        finally{if(raw!=null)raw.delete();if(save!=null)save.delete();}
    }
    void prepare(long duration,RenderTimeline timeline,boolean fast,VideoProbe probe)throws Exception{
        while(!library.isEmpty()){
            SceneIndex.check();
            shots=plan(library,duration,timeline,fast);
            Set<Scene> active=new HashSet<>();
            for(Shot shot:shots)active.add(shot.scene);
            for(Scene old:new ArrayList<>(files.keySet()))if(!active.contains(old)){
                files.remove(old).delete();lengths.remove(old);
            }
            Map<String,Set<Scene>> needed=new LinkedHashMap<>();
            for(Shot shot:shots)if(!files.containsKey(shot.scene))
                needed.computeIfAbsent(shot.scene.archive,k->new LinkedHashSet<>()).add(shot.scene);
            Set<Scene> failed=new HashSet<>();
            for(Map.Entry<String,Set<Scene>> group:needed.entrySet()){
                SceneIndex.check();
                try{
                    open(Uri.parse(group.getKey()),zip->{
                        for(Scene scene:group.getValue()){
                            SceneIndex.check();
                            if(files.size()%5==0)progress.show("Preparando fotos e vídeos · "+files.size()+" de "+Math.min(library.size(),shots.size()));
                            if(!stage(zip,scene,probe))failed.add(scene);
                        }
                    });
                }catch(InterruptedException ex){throw ex;}
                catch(Exception ex){for(Scene scene:group.getValue())if(!files.containsKey(scene))failed.add(scene);}
            }
            if(failed.isEmpty())return;
            skipped+=failed.size();
            library.removeAll(failed);
        }
        throw new IOException("Nenhuma foto ou vídeo utilizável. Confira os ZIPs e o espaço livre.");
    }
    @Override public void close(){
        for(File f:files.values())f.delete();
        files.clear();
    }
}
