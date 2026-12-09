package io.github.kurofunways.lyrics;
import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.database.Cursor;
import java.io.*;
import java.security.MessageDigest;
import java.util.UUID;

/** Stage and verify sibling before swapping names. Never truncate the original. */
final class ArchiveEdit {
    static final Object SWAP_LOCK=new Object();
    private static final java.util.concurrent.ConcurrentHashMap<Uri,Uri> aliases=new java.util.concurrent.ConcurrentHashMap<>();
    static Uri latest(Uri uri){for(int i=0;i<1000;i++){Uri next=aliases.get(uri);if(next==null||next.equals(uri))return uri;uri=next;}return uri;}
    static final class Result{
        final Uri uri;final String warning;
        Result(Uri uri,String warning){this.uri=uri;this.warning=warning;}
    }
    private static String display(ContentResolver r,Uri uri)throws IOException{
        try(Cursor c=r.query(uri,new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst())return c.getString(0);
        }throw new IOException("Nome do ZIP inacessível");
    }
    private static byte[] hash(InputStream in)throws Exception{
        if(in==null)throw new IOException("Arquivo inacessível");
        try(InputStream s=in){MessageDigest md=MessageDigest.getInstance("SHA-256");byte[] b=new byte[128*1024];int n;while((n=s.read(b))!=-1)md.update(b,0,n);return md.digest();}
    }
    static synchronized Result remove(Context c,Uri original,Uri parent,String entry)throws Exception{
        original=latest(original);
        ContentResolver r=c.getContentResolver();
        String name=display(r,original),tag=UUID.randomUUID().toString();
        File source=null,target=null;Uri staged=null,backup=null,updated=null;
        boolean committed=false;
        try{
            long free=c.getCacheDir().getUsableSpace()-64L*1024*1024;
            if(free<=0)throw new IOException("Espaço insuficiente");
            source=File.createTempFile("edit-source-",".zip",c.getCacheDir());
            target=File.createTempFile("edit-result-",".zip",c.getCacheDir());
            try(InputStream in=r.openInputStream(original);OutputStream out=new FileOutputStream(source)){
                if(in==null)throw new IOException("ZIP inacessível");
                ClipCopy.copy(in,out,Math.min(free/3,SceneIndex.MAX_STAGE));
            }
            ArchiveRewrite.remove(source,target,entry);
            byte[] expected=hash(new FileInputStream(target));
            staged=DocumentsContract.createDocument(r,parent,"application/octet-stream","kuro-"+tag+".tmp");
            if(staged==null)throw new IOException("Pasta não permite criar arquivos");
            try(OutputStream out=r.openOutputStream(staged,"wt");InputStream in=new FileInputStream(target)){
                if(out==null)throw new IOException("Não foi possível gravar ZIP");
                ClipCopy.copy(in,out,target.length());
            }
            if(!MessageDigest.isEqual(expected,hash(r.openInputStream(staged))))throw new IOException("Cópia não verificada");
            synchronized(SWAP_LOCK){
            try{
            if(!MessageDigest.isEqual(hash(new FileInputStream(source)),hash(r.openInputStream(original))))throw new IOException("ZIP mudou durante a edição");
            backup=DocumentsContract.renameDocument(r,original,"kuro-"+tag+".bak");
            if(backup==null)throw new IOException("Pasta não permite renomear ZIP");
            updated=DocumentsContract.renameDocument(r,staged,name);
            if(updated==null)throw new IOException("Não foi possível substituir ZIP");
            staged=null;
            if(!name.equals(display(r,updated))||!MessageDigest.isEqual(expected,hash(r.openInputStream(updated))))throw new IOException("ZIP novo não verificado");
            committed=true;
            if(!original.equals(updated))aliases.put(original,updated);
            String warning=null;
            // Keep the original on exceptional provider failures, not silently lose data.
            try{if(!DocumentsContract.deleteDocument(r,backup))throw new IOException("Backup não removido");backup=null;}
            catch(Exception ex){warning="Clipe removido do ZIP, mas backup kuro-"+tag+".bak não foi apagado.";}
            return new Result(updated,warning);
            }catch(Exception ex){
            if(!committed&&backup!=null){
                try{
                    if(updated!=null){if(!DocumentsContract.deleteDocument(r,updated))throw new IOException("Não foi possível remover substituto");}
                    Uri restored=DocumentsContract.renameDocument(r,backup,name);
                    if(restored==null||!name.equals(display(r,restored)))throw new IOException("Restauração incompleta");
                    backup=null;
                }catch(Exception restore){throw new IOException("ZIP original preservado como kuro-"+tag+".bak; restaure o nome manualmente",ex);}
            }
            throw ex;
            }
            }
        }finally{
            if(staged!=null)try{DocumentsContract.deleteDocument(r,staged);}catch(Exception ignored){}
            if(source!=null)source.delete();if(target!=null)target.delete();
        }
    }
}
