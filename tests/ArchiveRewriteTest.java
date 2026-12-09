package io.github.kurofunways.lyrics;
import java.io.*;import java.nio.file.*;import java.util.zip.*;
public class ArchiveRewriteTest{
 public static void main(String[] args)throws Exception{
  Path dir=Files.createTempDirectory("archive-edit");File src=dir.resolve("a.zip").toFile(),dst=dir.resolve("b.zip").toFile();
  try{
   try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(src))){
    z.putNextEntry(new ZipEntry("a/clip.mp4"));z.write(new byte[]{1,2});z.closeEntry();
    z.putNextEntry(new ZipEntry("b/clip.mp4"));z.write(new byte[]{3,4});z.closeEntry();
   }
   ArchiveRewrite.remove(src,dst,"a/clip.mp4");
   try(ZipFile z=new ZipFile(dst)){if(z.size()!=1||z.getEntry("a/clip.mp4")!=null||z.getEntry("b/clip.mp4")==null)throw new AssertionError("wrong entry removed");}
   try(ZipFile z=new ZipFile(src)){if(z.size()!=2)throw new AssertionError("source changed");}
   try{ArchiveRewrite.remove(src,dst,"missing");throw new AssertionError("missing");}catch(IOException expected){}
   System.out.println("3 archive rewrite checks passed");
  }finally{dst.delete();src.delete();Files.delete(dir);}
 }
}
