package io.github.kurofunways.lyrics;

import java.awt.image.*;
import java.io.*;
import java.nio.file.*;
import java.util.List;
import java.util.function.Consumer;
import javax.sound.sampled.*;
import javax.swing.SwingUtilities;
import static io.github.kurofunways.lyrics.RuntimeFiles.*;

/** Decode the preview only. The encoder always reads the original file. */
final class Player implements AutoCloseable {
    final Path file;
    final Media media;
    final Media.Info info;
    private Clip audio;
    private volatile long offset,started;
    private volatile boolean playing;
    private volatile Thread video;
    private Consumer<BufferedImage> view;
    private Player(Media media,Path file,Media.Info info){
        this.file=file;this.media=media;this.info=info;
    }
    static Player load(Media m,Path file)throws Exception{
        var info=m.probe(file);
        Player p=new Player(m,file,info);
        if(!info.audio()&&!info.video())throw new IOException("Arquivo sem áudio ou vídeo compatível.");
        if(info.audio()){
            Path tmp=Files.createTempFile(m.work,"audio-",".wav");
            try{
                if(info.ms()>1800000)throw new IOException("Use uma faixa com até 30 minutos para a prévia.");
                m.convert(file,"-vn","-ac","1","-ar","24000","-c:a","pcm_s16le",tmp.toString());
                try(AudioInputStream in=AudioSystem.getAudioInputStream(tmp.toFile())){
                    p.audio=AudioSystem.getClip();
                    p.audio.open(in);
                }
            }catch(LineUnavailableException|IllegalArgumentException ex){
                if(p.audio!=null)p.audio.close();p.audio=null;
                m.status.accept("Saída de som indisponível. O áudio original continua no MP4.");
            }finally{Files.deleteIfExists(tmp);}
        }
        return p;
    }
    void attach(Consumer<BufferedImage> view){this.view=view;show();}
    boolean playing(){return playing;}
    long ms(){
        if(!playing)return offset;
        return Math.min(info.ms(),audio!=null?audio.getMicrosecondPosition()/1000:offset+(System.nanoTime()-started)/1000000);
    }
    boolean ended(){return playing&&(ms()>=info.ms()||(audio!=null&&!audio.isRunning()&&audio.getFramePosition()>=audio.getFrameLength()));}
    void play(){
        if(playing)return;
        if(offset>=info.ms()-30)offset=0;
        if(audio!=null){audio.setMicrosecondPosition(offset*1000);audio.start();}
        started=System.nanoTime();playing=true;show();
    }
    void pause(){
        offset=ms();playing=false;
        if(audio!=null)audio.stop();
        stopVideo();
    }
    void seek(long value){
        boolean resume=playing;pause();
        offset=Math.min(info.ms(),Math.max(0,value));
        if(resume&&offset<info.ms())play();else show();
    }
    private void stopVideo(){Thread old=video;video=null;if(old!=null)old.interrupt();}
    private void show(){
        stopVideo();
        if(view==null||!info.video())return;
        long from=ms();
        Thread thread=new Thread(()->{
            Thread self=Thread.currentThread();
            Process process=null;
            try{
                var cmd=media.command("-ss",Media.seconds(from));Media.input(cmd,file);
                cmd.addAll(List.of("-an","-vf","fps=15,scale=640:360:force_original_aspect_ratio=decrease,pad=640:360:(ow-iw)/2:(oh-ih)/2",
                    "-f","rawvideo","-pix_fmt","bgr24","pipe:1"));
                process=new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                try(InputStream in=process.getInputStream()){
                    for(long i=0;video==self;i++){
                        long time=from+i*1000/15;
                        BufferedImage image=new BufferedImage(640,360,BufferedImage.TYPE_3BYTE_BGR);
                        byte[] bytes=((DataBufferByte)image.getRaster().getDataBuffer()).getData();
                        if(in.readNBytes(bytes,0,bytes.length)!=bytes.length)break;
                        while(video==self&&playing&&ms()<time)Thread.sleep(8);
                        if(i==0||ms()-time<90)SwingUtilities.invokeLater(()->{if(video==self)view.accept(image);});
                        if(!playing)break;
                    }
                }
            }catch(Exception ignored){/* The audio clock and the original source remain usable. */}
            finally{Media.stop(process);}
        },"kuro-preview");
        thread.setDaemon(true);video=thread;thread.start();
    }
    @Override public void close(){pause();if(audio!=null){audio.close();audio=null;}}
}
