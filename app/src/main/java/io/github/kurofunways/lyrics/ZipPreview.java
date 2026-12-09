package io.github.kurofunways.lyrics;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Read-only ZIP preview: bounded temporary copy of one media entry at a time. */
final class ZipPreview {
    private static final long MAX_ENTRY = 32L * 1024 * 1024;
    private static final long MAX_TOTAL = 96L * 1024 * 1024;
    private static final int MAX_ENTRIES = 128;
    static Bitmap load(Context context, Uri document) {
        try (InputStream raw = context.getContentResolver().openInputStream(document)) {
            if (raw == null) return null;
            try (ZipInputStream zip = new ZipInputStream(new java.io.BufferedInputStream(raw))) {
                long remaining = MAX_TOTAL;
                byte[] buffer = new byte[65536];
                for (int count=0; count<MAX_ENTRIES && remaining>0; count++) {
                    if (Thread.currentThread().isInterrupted()) return null;
                    ZipEntry entry = zip.getNextEntry();
                    if (entry == null) break;
                    String name = entry.getName().toLowerCase(Locale.ROOT);
                    String base = name.substring(name.lastIndexOf('/')+1);
                    boolean skip = entry.isDirectory() || name.startsWith("__macosx/") || base.startsWith(".");
                    boolean image = !skip && (base.endsWith(".jpg") || base.endsWith(".jpeg") || base.endsWith(".png") || base.endsWith(".webp"));
                    boolean video = !skip && (base.endsWith(".mp4") || base.endsWith(".m4v") || base.endsWith(".webm") || base.endsWith(".mkv") || base.endsWith(".mov") || base.endsWith(".3gp"));
                    long budget = Math.min(MAX_ENTRY, remaining);
                    // Never let closeEntry/getNextEntry drain an unbounded payload.
                    if (entry.getSize() > budget) return null;
                    File temp = null;
                    try {
                        if (image || video) temp = File.createTempFile("zip-preview-", ".media", context.getCacheDir());
                        long copied = 0;
                        try (FileOutputStream out = temp == null ? null : new FileOutputStream(temp)) {
                            int n;
                            while ((n=zip.read(buffer)) != -1) {
                                if (Thread.currentThread().isInterrupted() || n>budget-copied) return null;
                                copied += n;
                                if(out!=null) out.write(buffer,0,n);
                            }
                        }
                        remaining -= copied;
                        zip.closeEntry();
                        if (temp != null) {
                            Bitmap frame = image ? decodeImage(temp) : decodeVideo(temp);
                            if (frame != null) return shrink(frame);
                        }
                    } finally {
                        if(temp != null) temp.delete();
                    }
                }
            }
        } catch (Exception ex) { /* Unreadable/unsupported ZIP: keep the placeholder. */ }
        return null;
    }
    private static Bitmap decodeImage(File file) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(),options);
        if(options.outWidth<=0 || options.outHeight<=0) return null;
        options.inSampleSize=1;
        while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>512) options.inSampleSize*=2;
        options.inJustDecodeBounds=false;
        return BitmapFactory.decodeFile(file.getAbsolutePath(),options);
    }
    private static Bitmap decodeVideo(File file) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long millis = duration == null ? 0 : Long.parseLong(duration);
            long time = millis > 0 ? Math.min(millis/2, 3000L)*1000L : -1;
            if (Build.VERSION.SDK_INT >= 27) {
                String ws=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                String hs=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                int w=ws==null?0:Integer.parseInt(ws), h=hs==null?0:Integer.parseInt(hs);
                if(w>0 && h>0){
                    float ratio=Math.min(1f, 384f/Math.max(w,h));
                    return retriever.getScaledFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio)));
                }
            }
            return retriever.getFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
        } catch (RuntimeException ex) { return null; }
        finally { try { retriever.release(); } catch (Exception ignored) {} }
    }
    private static Bitmap shrink(Bitmap frame) {
        int max=Math.max(frame.getWidth(),frame.getHeight());
        if(max<=384) return frame;
        float scale=384f/max;
        Bitmap small=Bitmap.createScaledBitmap(frame,Math.max(1,Math.round(frame.getWidth()*scale)),Math.max(1,Math.round(frame.getHeight()*scale)),true);
        if (small != frame) frame.recycle();
        return small;
    }
}
