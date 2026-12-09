package io.github.kurofunways.lyrics;
import java.io.*;
import java.nio.file.*;
import java.util.zip.*;
public class ClipCopyTest{
 public static void main(String[] args)throws Exception{
  Path dir=Files.createTempDirectory("clip-copy-test");
  File archive=dir.resolve("input.zip").toFile(), output=dir.resolve("private.mp4").toFile();
  try{
   try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(archive))){
    z.putNextEntry(new ZipEntry("nested/clip.mp4"));z.write(new byte[]{1,2,3});z.closeEntry();
    z.putNextEntry(new ZipEntry("../other.mp4"));z.write(new byte[]{4,5});z.closeEntry();
   }
   try(ZipFile z=new ZipFile(archive)){
    ClipCopy.entry(z,"nested/clip.mp4",output,3);
    if(!java.util.Arrays.equals(Files.readAllBytes(output.toPath()),new byte[]{1,2,3}))throw new AssertionError("entry bytes");
    try{ClipCopy.entry(z,"nested/clip.mp4",output,2);throw new AssertionError("limit");}catch(IOException expected){}
    try{ClipCopy.entry(z,"missing.mp4",output,3);throw new AssertionError("missing");}catch(IOException expected){}
    ClipCopy.entry(z,"../other.mp4",output,3);
    if(!java.util.Arrays.equals(Files.readAllBytes(output.toPath()),new byte[]{4,5}))throw new AssertionError("exact path");
   }
   Thread.currentThread().interrupt();
   try{ClipCopy.copy(new ByteArrayInputStream(new byte[]{1}),new ByteArrayOutputStream(),1);throw new AssertionError("cancel");}catch(InterruptedException expected){Thread.interrupted();}
   System.out.println("5 clip copy checks passed");
  }finally{output.delete();archive.delete();Files.delete(dir);}
 }
}
