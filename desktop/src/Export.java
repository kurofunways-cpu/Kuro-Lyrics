package io.github.kurofunways.lyrics;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import static io.github.kurofunways.lyrics.BackgroundClips.*;
import static io.github.kurofunways.lyrics.RuntimeFiles.*;

/** All FFmpeg script and manifest paths are private, generated basenames. */
final class Export {
    private static String time(long ms){
        return String.format(Locale.ROOT,"%d:%02d:%02d.%02d",ms/3600000,ms/60000%60,ms/1000%60,ms/10%100);
    }
    static String subtitles(String lrc,long duration){
        StringBuilder text=new StringBuilder("""
            [Script Info]
            ScriptType: v4.00+
            PlayResX: 1280
            PlayResY: 720
            WrapStyle: 0
            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Lyric,Arial,46,&H00FFFFFF,&H00FFFFFF,&H680A080D,&HA00A080D,-1,0,0,0,100,100,0,0,3,7,0,2,70,70,70,1
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            """);
        String[] lines=lrc.split("\n");
        for(int i=0;i<lines.length;i++){
            long start=LyricTiming.time(lines[i]),end=i+1<lines.length?LyricTiming.time(lines[i+1]):duration;
            String words=LyricTiming.lyric(lines[i]).trim().replace('\\','＼').replace('{','｛').replace('}','｝').replace('\r',' ');
            if(!words.isEmpty())text.append("Dialogue: 0,").append(time(start)).append(',').append(time(end))
                .append(",Lyric,,0,0,0,,").append(words).append('\n');
        }
        return text.toString();
    }
    static final String SCALE="scale=1280:720:force_original_aspect_ratio=increase,crop=1280:720,setsar=1,fps=30,format=yuv420p";
    static void cut(Media media,Library lib,Shot shot,int frames,String name)throws Exception{
        Path file=lib.extract(shot.scene,media.work);
        try{
            var cmd=media.command("-loglevel","error");
            if(shot.scene.image)cmd.addAll(List.of("-loop","1","-framerate","30"));
            else{
                var info=media.probe(file);
                if(!info.video())throw new IOException("Clipe sem vídeo.");
                long seek=Math.max(0,Math.min(info.ms()-shot.duration,shot.focus-shot.duration/2));
                if(info.ms()<shot.duration)cmd.addAll(List.of("-stream_loop","-1"));
                if(seek>0)cmd.addAll(List.of("-ss",Media.seconds(seek)));
            }
            Media.input(cmd,file);
            cmd.addAll(List.of("-map","0:V:0","-an","-vf",SCALE+",tpad=stop_mode=clone:stop_duration="+Media.seconds(shot.duration+200),
                "-frames:v",String.valueOf(frames),"-c:v","libx264","-preset","veryfast","-crf","17","-bf","0","-threads","4",name));
            media.run(cmd,false);
            if(Files.size(media.work.resolve(name))<800)throw new IOException("Clipe sem quadros.");
        }finally{Files.deleteIfExists(file);}
    }
    static String render(Media base,Path source,Library library,String lyrics,boolean fast,Path dest)throws Exception{
        if(Files.exists(dest)&&Files.isSameFile(source,dest))throw new IOException("Escolha outro destino para preservar o original.");
        var info=base.probe(source);
        long duration=info.ms();
        String validated=LyricTiming.export(lyrics,duration);
        RenderTimeline timeline=new RenderTimeline(validated,duration);
        Path work=Files.createTempDirectory(base.work,"export-");
        Path tmp=Files.createTempFile(dest.toAbsolutePath().getParent(),".kuro-",".mp4");
        try{
            Media media=new Media(work,base.status);
            Files.writeString(work.resolve("lyrics.ass"),subtitles(validated,duration));
            var cmd=media.command("-loglevel","error");
            String summary;
            if(info.video()){
                Media.input(cmd,source);
                cmd.addAll(List.of("-map","0:V:0","-map","0:a:0?","-vf",
                    "scale=w='min(iw,1280)':h='min(ih,1280)':force_original_aspect_ratio=decrease:force_divisible_by=2,ass=lyrics.ass"));
                summary="Vídeo original";
            }else{
                if(!info.audio())throw new IOException("A música não tem áudio.");
                if(library==null||library.scenes.isEmpty()){
                    cmd.addAll(List.of("-f","lavfi","-i","gradients=s=1280x720:r=30:c0=0x491C3D:c1=0x121028:x0=0:y0=0:x1=1280:y1=720:speed=0.01"));
                    summary="Fundo em degradê";
                }else{
                    List<Shot> plan=plan(library.scenes,duration,timeline,fast);
                    var failed=new HashSet<Scene>();
                    var used=new HashSet<Scene>();
                    var spare=new ArrayDeque<>(library.scenes);
                    var scheduled=new HashSet<Scene>();
                    for(Shot s:plan)scheduled.add(s.scene);
                    spare.removeIf(scheduled::contains);
                    StringBuilder manifest=new StringBuilder("ffconcat version 1.0\n");
                    int i=0;
                    for(Shot shot:plan){
                        check();
                        media.status.accept("Montando cena "+(++i)+" de "+plan.size());
                        String name="part"+i+".mp4";
                        int frames=(int)(Math.round((shot.start+shot.duration)*.03)-Math.round(shot.start*.03));
                        while(true){
                            check();
                            if(!failed.contains(shot.scene)){
                                try{cut(media,library,shot,Math.max(1,frames),name);break;}
                                catch(InterruptedException ex){throw ex;}
                                catch(IOException ex){
                                    if(work.toFile().getUsableSpace()<64000000)throw new IOException("Espaço insuficiente para montar o vídeo.");
                                    failed.add(shot.scene);
                                    if(failed.size()==library.scenes.size())throw new IOException("Nenhuma cena compatível. "+ex.getMessage());
                                }
                            }
                            shot.scene=!spare.isEmpty()?spare.removeFirst():library.scenes.stream()
                                .filter(s->!failed.contains(s)).findFirst().orElseThrow();
                            shot.focus=-1;
                        }
                        used.add(shot.scene);
                        manifest.append("file '").append(name).append("'\n");
                    }
                    Files.writeString(work.resolve("list.txt"),manifest);
                    cmd.addAll(List.of("-f","concat","-safe","1","-i","list.txt"));
                    summary=used.size()+" mídias · "+plan.size()+" cenas · "+failed.size()+" com falha";
                }
                Media.input(cmd,source);
                cmd.addAll(List.of("-map","0:v:0","-map","1:a:0","-vf","tpad=stop_mode=clone:stop_duration=1,ass=lyrics.ass"));
            }
            media.status.accept("Gerando MP4 com a letra sincronizada…");
            cmd.addAll(List.of("-t",Media.seconds(duration),"-c:v","libx264","-preset","veryfast","-crf","19","-pix_fmt","yuv420p",
                "-c:a","aac","-b:a","192k","-movflags","+faststart",tmp.toString()));
            media.run(cmd,false);
            var result=media.probe(tmp);
            if(!result.video()||(info.audio()&&!result.audio())||Math.abs(result.ms()-duration)>500)
                throw new IOException("O MP4 ficou incompleto.");
            check();replace(tmp,dest);
            return summary;
        }finally{remove(work);Files.deleteIfExists(tmp);}
    }
}
