package io.github.kurofunways.lyrics;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import java.nio.file.Files;

public class BackgroundClipsTest {
    public static void main(String[] args)throws Exception{
        File dir=Files.createTempDirectory("background-test").toFile();
        File archive=new File(dir,"sample.zip");
        try(ZipOutputStream out=new ZipOutputStream(new FileOutputStream(archive))){
            for(String name:new String[]{"folder/one.MP4","two.webm","bad.mov","cover.png","__MACOSX/extra.mp4",".hidden.mp4"}){
                out.putNextEntry(new ZipEntry(name));
                out.write(name.startsWith("bad")?0:1);
                out.closeEntry();
            }
        }
        try(ZipFile zip=new ZipFile(archive)){
            List<File> files=BackgroundClips.read(zip,dir,file->Files.readAllBytes(file.toPath())[0]==1);
            if(files.size()!=2||dir.list().length!=3)throw new AssertionError();
            for(File f:files)if(!f.delete())throw new AssertionError();
            if(!BackgroundClips.read(zip,dir,f->false).isEmpty())throw new AssertionError();
            try{
                BackgroundClips.read(zip,dir,f->{throw new InterruptedException();});
                throw new AssertionError();
            }catch(InterruptedException expected){}
            if(dir.list().length!=1)throw new AssertionError();
        }
        if(!archive.delete()||!dir.delete())throw new AssertionError();
    }
}
