package io.github.kurofunways.lyrics;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Bounded, read-only sampling. Never use an archive path as a local filename. */
final class BackgroundClips {
    static final long MIB=1024L*1024;
    interface Probe { boolean playable(File file) throws Exception; }

    static List<File> read(ZipFile zip,File dir,Probe probe) throws InterruptedException,IOException {
        ArrayList<ZipEntry> candidates=new ArrayList<>();
        Enumeration<? extends ZipEntry> entries=zip.entries();
        while(entries.hasMoreElements()){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            ZipEntry e=entries.nextElement();
            String name=e.getName().toLowerCase(Locale.ROOT);
            if(!e.isDirectory() && e.getSize()>0 && e.getSize()<=128*MIB &&
               !name.startsWith("__macosx/") && !name.substring(name.lastIndexOf('/')+1).startsWith(".") &&
               (name.endsWith(".mp4")||name.endsWith(".m4v")||name.endsWith(".webm")||name.endsWith(".mkv")||name.endsWith(".mov")))
                candidates.add(e);
        }
        Collections.shuffle(candidates);
        ArrayList<File> result=new ArrayList<>();
        long remaining=384*MIB;
        int attempts=0;
        try{
            for(ZipEntry e:candidates){
                if(result.size()>=24||attempts>=40)break;
                if(e.getSize()>remaining||dir.getUsableSpace()<128*MIB+e.getSize())continue;
                attempts++;
                remaining-=e.getSize();
                File file=File.createTempFile("clip-",".video",dir);
                try{
                    ClipCopy.entry(zip,e.getName(),file,e.getSize());
                    if(probe.playable(file))result.add(file);
                }catch(InterruptedException ex){throw ex;}
                catch(Exception ignored){/* Skip corrupt or unsupported entries. */}
                finally{if(!result.contains(file))file.delete();}
            }
            return result;
        }catch(IOException|InterruptedException|RuntimeException ex){
            for(File file:result)file.delete();
            throw ex;
        }
    }
}
