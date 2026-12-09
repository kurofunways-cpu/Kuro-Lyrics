package io.github.kurofunways.lyrics;

import java.io.*;
import java.util.zip.*;

/** Copies one exact entry into a caller-owned private file; entry paths are never used as output paths. */
final class ClipCopy {
    static long copy(InputStream in,OutputStream out,long limit)throws IOException,InterruptedException{
        if(limit<0)throw new IOException("Limite inválido");
        byte[] buffer=new byte[128*1024];
        long count=0;int n;
        while(true){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            n=in.read(buffer);if(n<0)break;
            if(n>limit-count)throw new IOException("Arquivo acima do limite");
            out.write(buffer,0,n);count+=n;
        }
        return count;
    }
    static void entry(ZipFile zip,String name,File destination,long max)throws IOException,InterruptedException{
        ZipEntry e=zip.getEntry(name);
        if(e==null || e.isDirectory())throw new IOException("Clipe não encontrado no ZIP. Atualize a análise.");
        long size=e.getSize();
        if(size<0 || size>max)throw new IOException("Clipe acima do limite de reprodução");
        CRC32 crc=new CRC32();
        try(InputStream in=new CheckedInputStream(zip.getInputStream(e),crc);OutputStream out=new FileOutputStream(destination)){
            long count=copy(in,out,Math.min(max,size));
            if(count!=size || (e.getCrc()>=0 && crc.getValue()!=e.getCrc()))throw new IOException("Clipe incompleto ou corrompido");
        }
    }
}
