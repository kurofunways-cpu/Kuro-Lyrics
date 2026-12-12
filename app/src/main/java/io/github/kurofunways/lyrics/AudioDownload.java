package io.github.kurofunways.lyrics;

import android.content.Context;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import java.io.*;

/** Native Python backend, initialized only on explicit link import. No account credentials or proxies. */
public final class AudioDownload {
    private static final long LIMIT=100L*1024*1024;
    public interface Progress { void update(long done,long total); }
    public static final class Observer {
        private final Progress progress;
        private long last;
        Observer(Progress progress){this.progress=progress;}
        public boolean cancelled(){return Thread.currentThread().isInterrupted();}
        public void report(long done,long total){
            long now=android.os.SystemClock.elapsedRealtime();
            if(progress!=null&&now-last>=300){last=now;progress.update(done,total);}
        }
    }
    private static synchronized void initialize(Context context){
        if(!Python.isStarted())Python.start(new AndroidPlatform(context.getApplicationContext()));
    }
    static String message(Throwable t){
        String s=t.getMessage();
        if(s==null)return t.getClass().getSimpleName();
        s=s.replaceAll("https?://\\S+","[URL]").replaceAll("[\\r\\n]+"," ");
        return s.length()>240?s.substring(0,240):s;
    }
    static File youtube(Context context,File dir,String id,Progress progress)throws Exception{
        if(!YouTubeLink.valid(id))throw new IOException("Identificador de vídeo inválido.");
        if(!dir.mkdirs()&&!dir.isDirectory())throw new IOException("Armazenamento indisponível.");
        if(dir.getUsableSpace()<LIMIT+16L*1024*1024)throw new IOException("Espaço insuficiente.");
        File runtime=new File(context.getApplicationInfo().nativeLibraryDir,"libkuroqjs.so");
        if(!runtime.canExecute())throw new IOException("Motor JavaScript indisponível neste aparelho.");
        initialize(context);
        String result=Python.getInstance().getModule("audio_import").callAttr("download_youtube",id,dir.getAbsolutePath(),runtime.getAbsolutePath(),new Observer(progress)).toJava(String.class);
        File file=new File(result).getCanonicalFile();
        if(!dir.getCanonicalFile().equals(file.getParentFile())||!file.isFile()||file.length()==0||file.length()>LIMIT)throw new IOException("Arquivo de áudio inválido.");
        return file;
    }
}
