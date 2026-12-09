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
    private static final long MAX_ENTRY = 96L * 1024 * 1024;
    private static final long MAX_TOTAL = 256L * 1024 * 1024;
    private static final int MAX_ATTEMPTS = 12;
    static Bitmap load(Context context, Uri document) {
        try (ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(document, "r")) {
            if (fd != null) {
                try (ZipFile zip = new ZipFile("/proc/self/fd/" + fd.getFd())) {
                    Bitmap result = randomAccess(context, zip);
                    if (result != null || Thread.currentThread().isInterrupted()) return result;
                    // Directory was readable; no need to re-read the same archive sequentially.
                    return null;
                }
            }
        } catch (Exception ex) { /* Non-seekable provider: use bounded sequential fallback. */ }
        if (Thread.currentThread().isInterrupted()) return null;
        return sequential(context, document);
    }
    private static int kind(ZipEntry entry) {
        String name=entry.getName().toLowerCase(Locale.ROOT);
        String base=name.substring(name.lastIndexOf('/')+1);
        if(entry.isDirectory() || name.startsWith("__macosx/") || base.startsWith(".")) return 0;
        if(base.endsWith(".jpg") || base.endsWith(".jpeg") || base.endsWith(".png") || base.endsWith(".webp")) return 1;
        if(base.endsWith(".mp4") || base.endsWith(".m4v") || base.endsWith(".webm") || base.endsWith(".mkv") || base.endsWith(".mov") || base.endsWith(".3gp")) return 2;
        return 0;
    }
    private static Bitmap randomAccess(Context context, ZipFile zip) {
        List<ZipEntry> videos = new ArrayList<>(), images = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries=zip.entries();
        for(int i=0; i<50000 && entries.hasMoreElements(); i++){
            if(Thread.currentThread().isInterrupted()) return null;
            ZipEntry e=entries.nextElement();
            if(e.getSize()<0 || e.getSize()>MAX_ENTRY) continue;
            int k=kind(e);
            if(k==1) images.add(e); else if(k==2) videos.add(e);
        }
        // Spread across the archive to avoid black intro/outro clips and skip oversized entries.
        List<ZipEntry> candidates = new ArrayList<>();
        addSamples(candidates, videos, 9);
        addSamples(candidates, images, 3);
        if(videos.isEmpty()) { candidates.clear(); addSamples(candidates,images,MAX_ATTEMPTS); }
        long[] remaining={MAX_TOTAL};
        for(ZipEntry e:candidates){
            if(Thread.currentThread().isInterrupted() || remaining[0]<=0) break;
            if(e.getSize()>remaining[0]) continue;
            try(InputStream in=zip.getInputStream(e)){
                Bitmap photo=readMedia(context,in,kind(e),remaining);
                if(photo!=null) return photo;
            }catch(Exception ignored){ /* Try another clip. */ }
        }
        return null;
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
    private static Bitmap sequential(Context context, Uri document){
        try(InputStream raw=context.getContentResolver().openInputStream(document)){
            if(raw==null) return null;
            try(ZipInputStream zip=new ZipInputStream(new java.io.BufferedInputStream(raw))){
                long[] remaining={MAX_TOTAL};
                int attempts=0;
                for(int i=0;i<512 && attempts<MAX_ATTEMPTS && remaining[0]>0;i++){
                    if(Thread.currentThread().isInterrupted()) return null;
                    ZipEntry e=zip.getNextEntry();
                    if(e==null) break;
                    int type=kind(e);
                    if(e.getSize()>remaining[0]) return null;
                    if(type!=0 && e.getSize()<=MAX_ENTRY){
                        attempts++;
                        try {
                            Bitmap frame=readMedia(context,zip,type,remaining);
                            if(frame!=null) return frame;
                        }catch(LimitException ex){
                            // Drain only within the total remaining budget before moving to next entry.
                        }catch(Exception ignored){}
                    }
                    byte[] buffer=new byte[65536];
                    int n;
                    while((n=zip.read(buffer))!=-1){
                        if(Thread.currentThread().isInterrupted() || n>remaining[0]) return null;
                        remaining[0]-=n;
                    }
                    zip.closeEntry();
                }
            }
        }catch(Exception ignored){}
        return null;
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
        try{
            retriever.setDataSource(file.getAbsolutePath());
            String duration=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long millis=duration==null?0:Long.parseLong(duration);
            int w=number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int h=number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            // Avoid decoding giant full-resolution frames on Android 6/7.
            if(Build.VERSION.SDK_INT<27 && (w>4096 || h>4096)) return null;
            for(double fraction:new double[]{.5,.75,.25,.9}){
                if(Thread.currentThread().isInterrupted()) return null;
                long us=millis>0?(long)(millis*1000d*fraction):-1;
                Bitmap frame=null;
                try{
                    if(Build.VERSION.SDK_INT>=27 && w>0 && h>0){
                        float ratio=Math.min(1f,384f/Math.max(w,h));
                        frame=retriever.getScaledFrameAtTime(us,MediaMetadataRetriever.OPTION_CLOSEST,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio)));
                    }else frame=retriever.getFrameAtTime(us,MediaMetadataRetriever.OPTION_CLOSEST);
                    Bitmap photo=usable(frame);
                    if(photo!=null) return photo;
                }catch(RuntimeException ignored){if(frame!=null && !frame.isRecycled()) frame.recycle();}
                if(millis<=0) break;
            }
        }catch(RuntimeException ignored){}
        finally{try{retriever.release();}catch(Exception ignored){}}
        return null;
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
