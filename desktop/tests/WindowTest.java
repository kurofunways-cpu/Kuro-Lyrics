package io.github.kurofunways.lyrics;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import javax.imageio.ImageIO;
import javax.swing.*;
import static io.github.kurofunways.lyrics.RuntimeFiles.*;

public class WindowTest {
    static void layout(Component c){
        if(c instanceof Container container){
            container.doLayout();
            for(var child:container.getComponents())layout(child);
        }
    }
    public static void main(String[] args)throws Exception{
        Files.createDirectories(home);
        Path dir=Files.createTempDirectory(home,"test-ui-");
        SwingUtilities.invokeAndWait(()->{
            Theme.install();
            Studio studio=new Studio(dir);
            try{
                for(int w:new int[]{980,1190}){
                    studio.setSize(w,w==980?670:795);
                    for(int i=0;i<4;i++){
                        studio.showPage(i);
                        layout(studio);
                        var b=new BufferedImage(w,studio.getHeight(),BufferedImage.TYPE_INT_RGB);
                        Graphics2D g=b.createGraphics();
                        studio.printAll(g);g.dispose();
                        ImageIO.write(b,"png",home.resolve("ui-"+w+"-"+i+".png").toFile());
                    }
                }
            }catch(Exception e){throw new RuntimeException(e);}
            finally{studio.close();}
        });
        System.out.println("Four desktop views painted at two sizes.");
    }
}
