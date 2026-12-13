package io.github.kurofunways.lyrics;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import javax.imageio.ImageIO;
import static io.github.kurofunways.lyrics.RuntimeFiles.*;

public final class DesktopTest {
    static void require(boolean value,String what){if(!value)throw new AssertionError(what);}
    private static void archive(Path target,Path media)throws Exception{
        try(ZipOutputStream zip=new ZipOutputStream(Files.newOutputStream(target))){
            zip.putNextEntry(new ZipEntry("pasta/"+media.getFileName()));
            Files.copy(media,zip);zip.closeEntry();
        }
    }
    public static void main(String[] args)throws Exception{
        Files.createDirectories(home);
        Path dir=Files.createTempDirectory(home,"teste música ");
        try{
            Media m=new Media(dir,System.out::println);
            Path wav=dir.resolve("som.wav"),video=dir.resolve("cena.mp4"),photo=dir.resolve("céu.png"),dest=dir.resolve("pronto.mp4");
            m.run(m.command("-f","lavfi","-i","sine=frequency=440:duration=4",wav.toString()),false);
            m.run(m.command("-f","lavfi","-i","color=blue:s=320x240:r=30:d=1","-c:v","libx264",video.toString()),false);
            BufferedImage image=new BufferedImage(240,320,BufferedImage.TYPE_INT_RGB);
            Graphics2D g=image.createGraphics();g.setColor(Color.RED);g.fillRect(0,0,240,320);g.setColor(Color.BLACK);g.fillOval(100,140,40,40);g.dispose();
            ImageIO.write(image,"png",photo.toFile());
            Path sub=Files.createDirectory(dir.resolve("sub"));
            archive(dir.resolve("A.zip"),video);
            archive(sub.resolve("B.zip"),photo);
            Library l=new Library(dir);require(l.scenes.size()==2&&l.packages==2,"recursive ZIPs");
            if(Files.isRegularFile(home.resolve("wd-convnext-v3.onnx"))){
                String result=new Analysis(m,false).analyze(l);
                require(result.startsWith("2 analisadas"),result);
                System.out.println("WD ConvNext inference OK");
            }
            for(var s:l.scenes)l.label(s,Map.of(s.image?"Fogo":"Água",0L),true);
            l=new Library(dir);require(l.manual.size()==2,"manual categories");
            String lyrics="[00:00.00]Fogo e paixão\n[00:02.00]Água do mar\n[00:03.50]\n";
            String summary=Export.render(m,wav,l,lyrics,false,dest);
            require(summary.startsWith("2 mídias"),summary);
            var info=m.probe(dest);
            require(info.video()&&info.audio()&&Math.abs(info.ms()-4000)<100,"streams and duration");
            var first=m.frame(dest,700,640);var second=m.frame(dest,2600,640);
            require(new Color(first.getRGB(55,55)).getRed()>200,"red photo first");
            require(new Color(second.getRGB(55,55)).getBlue()>200,"blue video second");
            int light=0;
            for(int y=200;y<first.getHeight();y++)for(int x=0;x<first.getWidth();x++)
                if(new Color(first.getRGB(x,y)).getGreen()>185)light++;
            require(light>30,"visible lyrics");
            Export.render(m,wav,null,lyrics,false,dest);
            Export.render(m,video,null,"[00:00.00]Original",false,dest);
            require(m.probe(dest).video(),"video mode");
            try{Export.render(m,wav,null,"faltam tempos",false,dest);throw new AssertionError();}
            catch(IllegalArgumentException expected){require(m.probe(dest).video(),"preserve previous output");}
            System.out.println("PASS: real MP4, sound, ordered red/blue ZIPs, burned lyrics, original, fallback and save safety");
        }finally{remove(dir);}
    }
}
