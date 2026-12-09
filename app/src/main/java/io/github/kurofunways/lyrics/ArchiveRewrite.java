package io.github.kurofunways.lyrics;
import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Rebuild, without trusting entry names as filesystem paths. Verify all retained data. */
final class ArchiveRewrite {
    static final long LIMIT=8L*1024*1024*1024;
    static void remove(File source,File target,String name)throws Exception{
        Map<String,Long> expected=new LinkedHashMap<>();
        boolean removed=false;long total=0;
        try(ZipFile in=new ZipFile(source);ZipOutputStream out=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(target)))){
            out.setLevel(0);
            Enumeration<? extends ZipEntry> all=in.entries();
            Set<String> seen=new HashSet<>();
            while(all.hasMoreElements()){
                ZipEntry old=all.nextElement();
                if(!seen.add(old.getName())||seen.size()>50000)throw new IOException("ZIP com nomes duplicados ou entradas demais");
                if(old.getName().equals(name)){if(old.isDirectory())throw new IOException("Entrada inválida");removed=true;continue;}
                if(old.getSize()<0 || old.getSize()>LIMIT-total)throw new IOException("ZIP acima do limite");
                total+=old.getSize();
                ZipEntry next=new ZipEntry(old.getName());if(old.getTime()>=0)next.setTime(old.getTime());
                if(old.getComment()!=null)next.setComment(old.getComment());
                next.setMethod(ZipEntry.STORED);next.setSize(old.getSize());next.setCompressedSize(old.getSize());next.setCrc(old.getCrc());
                out.putNextEntry(next);
                try(InputStream stream=in.getInputStream(old)){if(ClipCopy.copy(stream,out,old.getSize())!=old.getSize())throw new IOException("Entrada incompleta");}
                out.closeEntry();expected.put(old.getName(),old.getCrc());
            }
            if(!removed)throw new IOException("Clipe não encontrado");
            if(in.getComment()!=null)out.setComment(in.getComment());
        }
        try(ZipFile check=new ZipFile(target)){
            if(check.size()!=expected.size()||check.getEntry(name)!=null)throw new IOException("Falha na verificação");
            for(Map.Entry<String,Long> row:expected.entrySet()){
                ZipEntry e=check.getEntry(row.getKey());
                if(e==null||e.getCrc()!=row.getValue())throw new IOException("Entrada alterada");
                CRC32 crc=new CRC32();
                try(InputStream in=check.getInputStream(e)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)crc.update(b,0,n);}
                if(crc.getValue()!=row.getValue())throw new IOException("CRC incorreto");
            }
        }
    }
}
