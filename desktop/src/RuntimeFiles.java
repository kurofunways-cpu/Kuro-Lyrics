package io.github.kurofunways.lyrics;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;
import org.json.*;

final class RuntimeFiles {
    static final String RELEASE="https://github.com/kurofunways-cpu/Kuro-Lyrics/releases/download/android-latest/";
    static final Path home=Path.of(System.getProperty("kuro.home",
        Path.of(System.getenv().getOrDefault("LOCALAPPDATA",System.getProperty("user.home")),"KuroLyrics").toString())).toAbsolutePath();
    static final Path app;
    static final int version;
    static {
        try {
            app=Path.of(RuntimeFiles.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
            version=Integer.parseInt(Files.readString(app.resolve("version.txt")).trim());
        } catch(Exception e){throw new ExceptionInInitializerError(e);}
    }
    static void check()throws InterruptedException {
        if(Thread.currentThread().isInterrupted())throw new InterruptedException();
    }
    static String hex(byte[] bytes){return HexFormat.of().formatHex(bytes);}
    static String hash(Path file)throws Exception{
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        try(InputStream in=Files.newInputStream(file)){
            byte[] buf=new byte[131072]; int n;
            while((n=in.read(buf))!=-1){check();md.update(buf,0,n);}
        }
        return hex(md.digest());
    }
    static void write(Path file,String text)throws IOException{
        Path tmp=Files.createTempFile(file.getParent(),"save-",".tmp");
        try{
            Files.writeString(tmp,text);
            replace(tmp,file);
        }finally{Files.deleteIfExists(tmp);}
    }
    static void replace(Path tmp,Path dest)throws IOException{
        try{Files.move(tmp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(AtomicMoveNotSupportedException ex){Files.move(tmp,dest,StandardCopyOption.REPLACE_EXISTING);}
    }
    static void remove(Path root){
        if(root==null)return;
        try(var entries=Files.walk(root)){
            for(Path p:entries.sorted(Comparator.reverseOrder()).toList())p.toFile().delete();
        }catch(IOException ignored){}
    }
    static void get(String url,Path dest,long limit,String sha,Consumer<String> progress)throws Exception{
        if(Files.isRegularFile(dest)&&sha!=null&&hash(dest).equals(sha))return;
        Path tmp=Files.createTempFile(dest.getParent(),"download-",".part");
        HttpURLConnection conn=(HttpURLConnection)URI.create(url).toURL().openConnection();
        try{
            conn.setConnectTimeout(20000);conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent","KuroLyrics/0."+version);
            if(conn.getResponseCode()!=200||!"https".equals(conn.getURL().getProtocol()))throw new IOException("Download indisponível. Confira sua conexão.");
            try(InputStream in=conn.getInputStream();OutputStream out=Files.newOutputStream(tmp)){
                byte[] buf=new byte[131072];long count=0,last=0;
                for(int n;(n=in.read(buf))!=-1;){
                    check();count+=n;
                    if(count>limit)throw new IOException("Download maior que o esperado.");
                    out.write(buf,0,n);
                    if(count-last>=1048576){last=count;progress.accept("Baixando "+dest.getFileName()+"  ·  "+count/1048576+" MB");}
                }
            }
            if(sha!=null&&!hash(tmp).equals(sha))throw new IOException("Download inválido. Tente novamente.");
            replace(tmp,dest);
        }finally{conn.disconnect();Files.deleteIfExists(tmp);}
    }
    // Fetch the unmodified Windows binary on demand from the pinned PyPI distribution.
    static synchronized String ffmpeg(Consumer<String> progress)throws Exception{
        if(engine!=null)return engine;
        Path target=home.resolve("ffmpeg-7.1.exe");
        String digest="2ce797a0f88d7f067180338fb227f7b1928ea727bd9a4d7a1d022f7c52af71a3";
        if(!Files.exists(target)||!hash(target).equals(digest)){
            progress.accept("Preparando o motor de vídeo pela primeira vez…");
            Path wheel=home.resolve("imageio-ffmpeg.whl");
            get("https://files.pythonhosted.org/packages/2c/c6/fa760e12a2483469e2bf5058c5faff664acf66cadb4df2ad6205b016a73d/imageio_ffmpeg-0.6.0-py3-none-win_amd64.whl",
                wheel,32000000,"02fa47c83703c37df6bfe4896aab339013f62bf02c5ebf2dce6da56af04ffc0a",progress);
            Path tmp=Files.createTempFile(home,"media-",".part");
            try(ZipFile zip=new ZipFile(wheel.toFile())){
                ClipCopy.entry(zip,"imageio_ffmpeg/binaries/ffmpeg-win-x86_64-v7.1.exe",tmp.toFile(),90000000);
                if(!hash(tmp).equals(digest))throw new IOException("Motor inválido.");
                replace(tmp,target);
            }finally{Files.deleteIfExists(tmp);Files.deleteIfExists(wheel);}
        }
        return engine=target.toString();
    }
    static String engine=System.getProperty("kuro.ffmpeg");
    static Path update(Consumer<String> status)throws Exception{
        Path meta=Files.createTempFile(home,"update-",".json");
        try{
            get(RELEASE+"windows.json?t="+System.currentTimeMillis(),meta,16384,null,status);
            JSONObject json=new JSONObject(Files.readString(meta));
            int next=json.getInt("versionCode");
            if(next<=version)return null;
            Path dest=home.resolve("Kuro-Lyrics-Windows-0."+next+".zip");
            get(RELEASE+"Kuro-Lyrics-Windows.zip",dest,350_000_000,json.getString("sha256"),status);
            return dest;
        }finally{Files.deleteIfExists(meta);}
    }
}
