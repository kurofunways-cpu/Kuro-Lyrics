package io.github.kurofunways.lyrics;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;
import static io.github.kurofunways.lyrics.BackgroundClips.*;
import static io.github.kurofunways.lyrics.RuntimeFiles.*;

final class Library {
    final List<Scene> scenes=new ArrayList<>();
    final Map<Scene,String> keys=new IdentityHashMap<>();
    final Set<Scene> manual=new HashSet<>();
    final Path index;
    final JSONObject data;
    int packages,skipped;

    Library(Path root)throws Exception{
        String id=hex(MessageDigest.getInstance("SHA-256").digest(root.toRealPath().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        index=home.resolve("index-"+id+".json");
        data=Files.exists(index)?new JSONObject(Files.readString(index)):new JSONObject();
        Files.walkFileTree(root,new SimpleFileVisitor<>(){
            public FileVisitResult visitFileFailed(Path file,IOException ex){skipped++;return FileVisitResult.CONTINUE;}
            public FileVisitResult visitFile(Path file,java.nio.file.attribute.BasicFileAttributes attrs)throws IOException{
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                if(attrs.isRegularFile()&&file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")){
                    try{scan(file.toAbsolutePath());}catch(IOException|IllegalArgumentException ex){skipped++;}
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }
    private void scan(Path file)throws IOException{
        try(ZipFile zip=new ZipFile(file.toFile())){
            packages++;
            Set<String> seen=new HashSet<>();
            Enumeration<? extends ZipEntry> all=zip.entries();
            while(all.hasMoreElements()){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                ZipEntry entry=all.nextElement();
                int kind=MediaEntry.kind(entry);
                if(kind==0)continue;
                if(entry.getSize()<=0||entry.getSize()>MediaEntry.LIMIT||!seen.add(entry.getName())){skipped++;continue;}
                Scene scene=new Scene(file.toString(),entry.getName(),kind==1);
                String key=scene.archive+"\n"+scene.name+"\n"+entry.getCrc();
                keys.put(scene,key);
                JSONObject tags=data.optJSONObject(key);
                if(tags!=null){
                    if(tags.optBoolean("_manual"))manual.add(scene);
                    for(String label:tags.keySet())if(!label.startsWith("_"))scene.tags.put(label,tags.optLong(label,-1));
                }
                scenes.add(scene);
            }
        }
    }
    void label(Scene scene,Map<String,Long> tags,boolean user)throws IOException{
        JSONObject row=new JSONObject(tags);
        if(user)row.put("_manual",true);
        data.put(keys.get(scene),row);
        if(user){save();manual.add(scene);}
        scene.tags.clear();scene.tags.putAll(tags);
    }
    void save()throws IOException{write(index,data.toString());}
    Path extract(Scene scene,Path dir)throws Exception{
        String suffix=scene.name.substring(scene.name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        Path tmp=Files.createTempFile(dir,"entry-",suffix);
        try(ZipFile zip=new ZipFile(scene.archive)){
            ZipEntry e=zip.getEntry(scene.name);
            if(e==null||!keys.get(scene).endsWith("\n"+e.getCrc()))throw new IOException("O ZIP mudou. Atualize a biblioteca.");
            ClipCopy.entry(zip,scene.name,tmp.toFile(),MediaEntry.LIMIT);
            return tmp;
        }catch(Exception e){Files.deleteIfExists(tmp);throw e;}
    }
    void removeEntry(Scene scene)throws Exception{
        Path archive=Path.of(scene.archive);
        long stamp=Files.getLastModifiedTime(archive).toMillis();
        Path tmp=Files.createTempFile(archive.getParent(),".kuro-",".tmp");
        try{
            try(ZipFile zip=new ZipFile(scene.archive)){
                ZipEntry e=zip.getEntry(scene.name);
                if(e==null||!keys.get(scene).endsWith("\n"+e.getCrc()))throw new IOException("Atualize a biblioteca antes de excluir.");
            }
            ArchiveRewrite.remove(archive.toFile(),tmp.toFile(),scene.name);
            check();
            if(stamp!=Files.getLastModifiedTime(archive).toMillis())throw new IOException("O ZIP mudou.");
            Files.move(tmp,archive,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            scenes.remove(scene);manual.remove(scene);data.remove(keys.remove(scene));save();
        }finally{Files.deleteIfExists(tmp);}
    }
}
