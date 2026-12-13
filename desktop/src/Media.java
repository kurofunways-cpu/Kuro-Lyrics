package io.github.kurofunways.lyrics;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.*;
import javax.imageio.ImageIO;
import static io.github.kurofunways.lyrics.RuntimeFiles.*;

final class Media {
    record Info(long ms,boolean video,boolean audio){}
    final Consumer<String> status;
    final Path work;
    Media(Path work,Consumer<String> status){this.work=work;this.status=status;}

    static void stop(Process p){
        if(p!=null&&p.isAlive()){
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
        }
    }
    String run(List<String> cmd,boolean probe)throws Exception{
        check();
        Path log=Files.createTempFile(work,"command-",".log");
        Process p=null;
        try{
            p=new ProcessBuilder(cmd).directory(work.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            while(!p.waitFor(250,java.util.concurrent.TimeUnit.MILLISECONDS)){
                check();
                if(Files.size(log)>4_000_000)throw new IOException("Mídia inválida ou danificada.");
            }
            String text;
            try(var in=Files.newInputStream(log)){text=new String(in.readNBytes(100000),java.nio.charset.StandardCharsets.UTF_8);}
            if(!probe&&p.exitValue()!=0){
                String detail=text.strip().replaceAll("https?://\\S+","[link]");
                throw new IOException(detail.isBlank()?"Falha ao processar a mídia.":detail.substring(Math.max(0,detail.length()-400)));
            }
            return text;
        }finally{stop(p);log.toFile().delete();}
    }
    List<String> command(String... args)throws Exception{
        List<String> cmd=new ArrayList<>(List.of(ffmpeg(status),"-nostdin","-hide_banner","-y"));
        if(args.length!=0)cmd.addAll(List.of("-loglevel","error"));
        Collections.addAll(cmd,args);return cmd;
    }
    static void input(List<String> cmd,Path path){
        cmd.addAll(List.of("-protocol_whitelist","file,pipe","-format_whitelist",
            "mov,mp4,m4a,3gp,3g2,mj2,matroska,webm,ogg,wav,flac,mp3,aac,avi,mpegts,mpeg,asf,flv,aiff,ape,ac3,image2,jpeg_pipe,png_pipe,webp_pipe,bmp_pipe",
            "-i",path.toAbsolutePath().toString()));
    }
    void convert(Path file,String... after)throws Exception{
        var cmd=command("-loglevel","error");input(cmd,file);Collections.addAll(cmd,after);run(cmd,false);
    }
    Info probe(Path file)throws Exception{
        var cmd=command();input(cmd,file);
        String s=run(cmd,true);
        Matcher m=Pattern.compile("Duration: (\\d+):(\\d+):([0-9.]+)").matcher(s);
        if(!m.find())throw new IOException("Não foi possível ler a duração de "+file.getFileName());
        long ms=Long.parseLong(m.group(1))*3600000L+Long.parseLong(m.group(2))*60000+Math.round(Double.parseDouble(m.group(3))*1000);
        if(ms<=0||ms>Integer.MAX_VALUE)throw new IOException("Duração inválida.");
        boolean video=s.lines().anyMatch(l->l.contains("Stream #")&&l.contains("Video:")&&!l.contains("attached pic"));
        boolean audio=s.lines().anyMatch(l->l.contains("Stream #")&&l.contains("Audio:"));
        return new Info(ms,video,audio);
    }
    static String seconds(long ms){return String.format(Locale.ROOT,"%.3f",ms/1000.0);}
    BufferedImage frame(Path file,long ms,int size)throws Exception{
        Path tmp=Files.createTempFile(work,"frame-",".png");
        try{
            var cmd=command("-loglevel","error");
            if(ms>0)cmd.addAll(List.of("-ss",seconds(ms)));
            input(cmd,file);
            cmd.addAll(List.of("-an","-frames:v","1","-vf","scale="+size+":"+size+":force_original_aspect_ratio=decrease",tmp.toString()));
            run(cmd,false);
            BufferedImage image=ImageIO.read(tmp.toFile());
            if(image==null)throw new IOException("Sem imagem compatível.");
            return image;
        }finally{Files.deleteIfExists(tmp);}
    }
    File download(File dir,String id)throws Exception{
        if(!YouTubeLink.valid(id))throw new IOException("Link do YouTube inválido.");
        Files.createDirectories(dir.toPath());
        status.accept("Baixando áudio autorizado…");
        Path python=app.resolve("python");
        String result=run(List.of(python.resolve("python.exe").toString(),"-I","-X","utf8",python.resolve("import_music.py").toString(),
            id,dir.getAbsolutePath()),false).strip();
        String name=result.substring(result.lastIndexOf('\n')+1);
        if(!name.matches("audio-[a-f0-9]{32}\\.[a-z0-9]+"))throw new IOException("Falha na importação de áudio.");
        File file=new File(dir,name);
        if(!file.isFile()||file.length()==0||file.length()>100L*1024*1024)throw new IOException("Áudio inválido.");
        return file;
    }
}
