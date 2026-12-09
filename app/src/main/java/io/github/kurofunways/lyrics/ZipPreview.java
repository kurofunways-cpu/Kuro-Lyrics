package io.github.kurofunways.lyrics;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/** Read-only, bounded sampling of archive media; no whole-archive extraction. */
final class ZipPreview {
    private static final long MAX_ENTRY = 128L * 1024 * 1024;
    private static final long MAX_TOTAL = 384L * 1024 * 1024;
    private static final long MAX_ZIP_COPY = 1024L * 1024 * 1024;
    private static final int MAX_ATTEMPTS = 24;
    static final class Result {
        final Bitmap photo;
        final String message;
        final boolean face;
        Result(Bitmap photo, String message){this.photo=photo;this.message=message;this.face=hasFace(photo);}
    }
    private static final class Probe {
        boolean indexed, readError, oversized, limited;
        int media, attempted;
        Bitmap fallback;
        int extra;
        boolean prefer(Bitmap photo){
            if(photo==null) return false;
            if(hasFace(photo)){if(fallback!=null){fallback.recycle();fallback=null;}return true;}
            if(fallback==null) fallback=photo; else {photo.recycle();extra++;}
            return false;
        }
        Bitmap takeFallback(){Bitmap result=fallback;fallback=null;return result;}
        boolean done(){return fallback!=null && extra>=5;}
        String reason(){
            if(indexed && media==0) return "ZIP sem mídia compatível";
            if(attempted==0 && oversized) return "Clipes acima do limite";
            if(limited) return "Limite de leitura atingido";
            if(!indexed && readError) return "ZIP incompleto ou ilegível";
            if(attempted>0) return "Sem quadro válido (codec ou imagem escura)";
            return "Prévia indisponível";
        }
    }
    static Result load(Context context, Uri document) {
        Probe probe=new Probe();
        try (ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(document, "r")) {
            if (fd != null) {
                try (ZipFile zip = new ZipFile("/proc/self/fd/" + fd.getFd())) {
                    probe.indexed=true;
                    Bitmap result = randomAccess(context, zip, probe);
                    return new Result(result,result==null?probe.reason():null);
                }
            }
        } catch (Exception ex) { probe.readError=true; }
        if(Thread.currentThread().isInterrupted()) return new Result(null,"Leitura cancelada");
        Bitmap streamed=sequential(context,document,probe);
        if(streamed!=null) return new Result(streamed,null);
        if(Thread.currentThread().isInterrupted()) return new Result(null,"Leitura cancelada");
        // Browser-built ZIPs may use STORED data descriptors unsupported by
        // ZipInputStream. Stage only the compressed archive in bounded private cache.
        File staged=null;
        try{
            long size=-1;
            try(ParcelFileDescriptor fd=context.getContentResolver().openFileDescriptor(document,"r")){
                if(fd!=null) size=fd.getStatSize();
            }
            if(size<0){
                try(android.database.Cursor cursor=context.getContentResolver().query(document,new String[]{android.provider.OpenableColumns.SIZE},null,null,null)){
                    if(cursor!=null && cursor.moveToFirst() && !cursor.isNull(0)) size=cursor.getLong(0);
                }
            }
            if(size<=0 || size>MAX_ZIP_COPY){
                if(size>MAX_ZIP_COPY) return new Result(null,"ZIP grande demais para leitura alternativa");
                return new Result(null,probe.reason());
            }
            if(context.getCacheDir().getUsableSpace()<size+MAX_ENTRY+64L*1024*1024)
                return new Result(null,"Espaço insuficiente para prévia");
            staged=File.createTempFile("zip-index-", ".zip",context.getCacheDir());
            try(InputStream in=context.getContentResolver().openInputStream(document);FileOutputStream out=new FileOutputStream(staged)){
                if(in==null) return new Result(null,"ZIP inacessível");
                byte[] buffer=new byte[128*1024]; long copied=0; int n;
                while((n=in.read(buffer))!=-1){
                    if(Thread.currentThread().isInterrupted()) return new Result(null,"Leitura cancelada");
                    if(n>size-copied || n>MAX_ZIP_COPY-copied) return new Result(null,"Tamanho do ZIP mudou");
                    out.write(buffer,0,n);copied+=n;
                }
                if(copied!=size) return new Result(null,"ZIP incompleto");
            }
            Probe stagedProbe=new Probe();
            try(ZipFile zip=new ZipFile(staged)){
                stagedProbe.indexed=true;
                Bitmap result=randomAccess(context,zip,stagedProbe);
                return new Result(result,result==null?stagedProbe.reason():null);
            }
        }catch(java.util.zip.ZipException ex){return new Result(null,"ZIP inválido ou incompleto");}
        catch(Exception ex){return new Result(null,"Falha na leitura do ZIP");}
        finally{if(staged!=null) staged.delete();}
    }
    private static int kind(ZipEntry entry) {
        String name=entry.getName().toLowerCase(Locale.ROOT);
        String base=name.substring(name.lastIndexOf('/')+1);
        if(entry.isDirectory() || name.startsWith("__macosx/") || base.startsWith(".")) return 0;
        if(base.endsWith(".jpg") || base.endsWith(".jpeg") || base.endsWith(".png") || base.endsWith(".webp")) return 1;
        if(base.endsWith(".mp4") || base.endsWith(".m4v") || base.endsWith(".webm") || base.endsWith(".mkv") || base.endsWith(".mov") || base.endsWith(".3gp") || base.endsWith(".avi") || base.endsWith(".ts") || base.endsWith(".mpeg") || base.endsWith(".mpg")) return 2;
        return 0;
    }
    private static Bitmap randomAccess(Context context, ZipFile zip, Probe probe) {
        List<ZipEntry> videos = new ArrayList<>(), images = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries=zip.entries();
        for(int i=0; i<50000 && entries.hasMoreElements(); i++){
            if(Thread.currentThread().isInterrupted()) return null;
            ZipEntry e=entries.nextElement();
            int k=kind(e);
            if(k!=0) probe.media++;
            if(e.getSize()<0 || e.getSize()>MAX_ENTRY){if(k!=0)probe.oversized=true;continue;}
            if(k==1) images.add(e); else if(k==2) videos.add(e);
        }
        // Spread across the archive to avoid black intro/outro clips and skip oversized entries.
        List<ZipEntry> candidates = new ArrayList<>();
        addSamples(candidates, images, 6);
        addSamples(candidates, videos, images.isEmpty()?MAX_ATTEMPTS:18);
        if(videos.isEmpty()) { candidates.clear(); addSamples(candidates,images,MAX_ATTEMPTS); }
        long[] remaining={MAX_TOTAL};
        for(ZipEntry e:candidates){
            if(Thread.currentThread().isInterrupted() || remaining[0]<=0) break;
            if(e.getSize()>remaining[0]) {probe.limited=true;continue;}
            probe.attempted++;
            try(InputStream in=zip.getInputStream(e)){
                Bitmap photo=readMedia(context,in,kind(e),remaining);
                if(probe.prefer(photo)) return photo;
                if(probe.done()) break;
            }catch(Exception ignored){probe.readError=true; /* Try another clip. */ }
        }
        return probe.takeFallback();
    }
    private static void addSamples(List<ZipEntry> out,List<ZipEntry> entries,int count){
        int n=entries.size(), k=Math.min(n,count);
        java.util.LinkedHashSet<Integer> indices=new java.util.LinkedHashSet<>();
        if(n>0) indices.add(n/2);
        for(int i=0;i<k;i++) indices.add((int)((i+.5)*n/k));
        for(int i=0;i<n && indices.size()<k;i++) indices.add(i);
        int added=0;
        for(int index:indices){if(added++>=k) break; out.add(entries.get(index));}
    }
    private static Bitmap sequential(Context context, Uri document, Probe probe){
        try(InputStream raw=context.getContentResolver().openInputStream(document)){
            if(raw==null) return probe.takeFallback();
            try(ZipInputStream zip=new ZipInputStream(new java.io.BufferedInputStream(raw))){
                long[] remaining={MAX_TOTAL};
                int attempts=0;
                for(int i=0;i<512 && attempts<MAX_ATTEMPTS && remaining[0]>0;i++){
                    if(Thread.currentThread().isInterrupted()) return probe.takeFallback();
                    ZipEntry e=zip.getNextEntry();
                    if(e==null) break;
                    int type=kind(e);
                    if(type!=0) probe.media++;
                    if(type!=0 && e.getSize()>MAX_ENTRY) probe.oversized=true;
                    if(e.getSize()>remaining[0]) {probe.limited=true;return probe.takeFallback();}
                    if(type!=0 && e.getSize()<=MAX_ENTRY){
                        attempts++; probe.attempted++;
                        try {
                            Bitmap frame=readMedia(context,zip,type,remaining);
                            if(probe.prefer(frame)) return frame;
                            if(probe.done()) return probe.takeFallback();
                        }catch(LimitException ex){
                            // Drain only within the total remaining budget before moving to next entry.
                        }catch(Exception ignored){}
                    }
                    byte[] buffer=new byte[65536];
                    int n;
                    while((n=zip.read(buffer))!=-1){
                        if(Thread.currentThread().isInterrupted() || n>remaining[0]) return probe.takeFallback();
                        remaining[0]-=n;
                    }
                    zip.closeEntry();
                }
            }
        }catch(Exception ignored){probe.readError=true;}
        return probe.takeFallback();
    }
    private static final class LimitException extends java.io.IOException {}
    private static Bitmap readMedia(Context context, InputStream in,int type,long[] remaining) throws Exception {
        File temp=File.createTempFile("zip-preview-", type==1?".img":".video",context.getCacheDir());
        try{
            byte[] buffer=new byte[65536];
            long copied=0;
            try(FileOutputStream out=new FileOutputStream(temp)){
                int n;
                while((n=in.read(buffer))!=-1){
                    if(Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    if(n>remaining[0]) { remaining[0]=0; throw new LimitException(); }
                    remaining[0]-=n;
                    if(n>MAX_ENTRY-copied) throw new LimitException();
                    copied+=n; out.write(buffer,0,n);
                }
            }
            Bitmap frame=type==1?decodeImage(temp):decodeVideo(temp);
            return usable(frame);
        }finally{temp.delete();}
    }
    private static Bitmap decodeImage(File file){
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getAbsolutePath(),options);
        if(options.outWidth<=0 || options.outHeight<=0) return null;
        options.inSampleSize=1;
        while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>512) options.inSampleSize*=2;
        options.inJustDecodeBounds=false;
        options.inPreferredConfig=Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(file.getAbsolutePath(),options);
    }
    private static Bitmap decodeVideo(File file){
        MediaMetadataRetriever retriever=new MediaMetadataRetriever();
        Bitmap fallback=null;
        try{
            retriever.setDataSource(file.getAbsolutePath());
            String duration=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long millis=duration==null?0:Long.parseLong(duration);
            int w=number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int h=number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            // Avoid decoding giant full-resolution frames on Android 6/7.
            if(Build.VERSION.SDK_INT<27 && (w>4096 || h>4096)) return null;
            for(double fraction:new double[]{.5,.75,.25,.9,.1}){
                if(Thread.currentThread().isInterrupted()) break;
                long us=millis>0?(long)(millis*1000d*fraction):-1;
                Bitmap frame=null;
                try{
                    if(Build.VERSION.SDK_INT>=27 && w>0 && h>0){
                        float ratio=Math.min(1f,384f/Math.max(w,h));
                        frame=retriever.getScaledFrameAtTime(us,MediaMetadataRetriever.OPTION_CLOSEST,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio)));
                    }else frame=retriever.getFrameAtTime(us,MediaMetadataRetriever.OPTION_CLOSEST);
                    if(frame==null){
                        if(Build.VERSION.SDK_INT>=27 && w>0 && h>0){
                            float ratio=Math.min(1f,384f/Math.max(w,h));
                            frame=retriever.getScaledFrameAtTime(us,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio)));
                        }else frame=retriever.getFrameAtTime(us,MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    }
                    Bitmap photo=usable(frame);
                    if(photo!=null){
                        if(hasFace(photo)){if(fallback!=null)fallback.recycle();return photo;}
                        if(fallback==null)fallback=photo;else photo.recycle();
                    }
                }catch(RuntimeException ignored){if(frame!=null && !frame.isRecycled()) frame.recycle();}
                if(millis<=0) break;
            }
        }catch(RuntimeException ignored){}
        finally{try{retriever.release();}catch(Exception ignored){}}
        return fallback;
    }
    // Native offline detector: no identification, model download or network.
    // It is intended for human faces and may miss stylized anime faces.
    private static boolean hasFace(Bitmap photo){
        if(photo==null || photo.isRecycled() || Thread.currentThread().isInterrupted()) return false;
        Bitmap rgb=null;
        try{
            int w=photo.getWidth() & ~1, h=photo.getHeight();
            if(w<32 || h<32) return false;
            rgb=Bitmap.createBitmap(w,h,Bitmap.Config.RGB_565);
            android.graphics.Canvas canvas=new android.graphics.Canvas(rgb);
            canvas.drawBitmap(photo,null,new android.graphics.Rect(0,0,w,h),new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
            android.media.FaceDetector detector=new android.media.FaceDetector(w,h,4);
            android.media.FaceDetector.Face[] faces=new android.media.FaceDetector.Face[4];
            int count=detector.findFaces(rgb,faces);
            for(int i=0;i<count;i++){
                if(faces[i]!=null && faces[i].confidence()>=0.4f && faces[i].eyesDistance()>=Math.min(w,h)*0.07f) return true;
            }
        }catch(RuntimeException ignored){}
        finally{if(rgb!=null)rgb.recycle();}
        return false;
    }
    private static int number(String value){try{return Integer.parseInt(value);}catch(Exception ex){return 0;}}
    private static Bitmap usable(Bitmap frame){
        if(frame==null) return null;
        int max=Math.max(frame.getWidth(),frame.getHeight());
        if(max>384){
            float scale=384f/max;
            Bitmap small=Bitmap.createScaledBitmap(frame,Math.max(1,Math.round(frame.getWidth()*scale)),Math.max(1,Math.round(frame.getHeight()*scale)),true);
            if(small!=frame) frame.recycle();
            frame=small;
        }
        if(Build.VERSION.SDK_INT>=26 && frame.getConfig()==Bitmap.Config.HARDWARE){
            Bitmap copy=frame.copy(Bitmap.Config.ARGB_8888,false);
            frame.recycle(); frame=copy;
            if(frame==null) return null;
        }
        int[] pixels=new int[144];
        for(int y=0;y<12;y++) for(int x=0;x<12;x++)
            pixels[y*12+x]=frame.getPixel(Math.min(frame.getWidth()-1,(2*x+1)*frame.getWidth()/24),Math.min(frame.getHeight()-1,(2*y+1)*frame.getHeight()/24));
        if(!FrameQuality.accept(pixels)){frame.recycle();return null;}
        return frame;
    }
}
