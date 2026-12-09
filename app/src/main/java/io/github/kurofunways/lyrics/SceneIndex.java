package io.github.kurofunways.lyrics;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Samples each supported entry independently. Originals are never written. */
final class SceneIndex {
    static final int MAX_MEDIA=1000;
    static final long MAX_ENTRY=128L*1024*1024, MAX_READ=8L*1024*1024*1024, MAX_STAGE=2L*1024*1024*1024;
    static final class Report {
        final JSONArray rows=new JSONArray();
        int total, scanned, skipped;
        boolean limited, deep;
        JSONObject json()throws JSONException{return new JSONObject().put("engine","wd-convnext-v3").put("deep",deep).put("rows",rows).put("total",total).put("scanned",scanned).put("skipped",skipped).put("limited",limited);}
    }
    static int kind(ZipEntry e){
        if(e.isDirectory())return 0;
        String s=e.getName().toLowerCase(Locale.ROOT),n=s.substring(s.lastIndexOf('/')+1);
        if(n.startsWith(".") || s.startsWith("__macosx/"))return 0;
        if(n.matches(".*\\.(jpg|jpeg|png|webp)$"))return 1;
        if(n.matches(".*\\.(mp4|m4v|mkv|mov|webm|avi|3gp|ts|mpeg|mpg)$"))return 2;
        return 0;
    }
    static void check()throws InterruptedException{if(Thread.currentThread().isInterrupted())throw new InterruptedException();}
    interface Listener {
        void entries(List<String> names);
        void clip(String name,JSONArray rows);
    }
    static Report analyze(Context c,Uri uri,File output,SceneClassifier model,ActionModel action,SceneClassifier.Progress progress,Listener listener,Set<String> pending)throws Exception{
        ParcelFileDescriptor fd=null;ZipFile zip=null;File staged=null;
        try{
            try{fd=c.getContentResolver().openFileDescriptor(uri,"r");if(fd!=null)zip=new ZipFile("/proc/self/fd/"+fd.getFd());}catch(Exception ignored){}
            if(zip==null){
                progress.show("Preparando leitura do ZIP...");
                staged=File.createTempFile("scene-archive-",".zip",c.getCacheDir());
                try(InputStream in=c.getContentResolver().openInputStream(uri);FileOutputStream out=new FileOutputStream(staged)){
                    if(in==null)throw new IOException("ZIP inacessível");
                    long copied=0;int n;byte[] buf=new byte[128*1024];
                    while((n=in.read(buf))!=-1){check();copied+=n;
                        if(copied>MAX_STAGE || c.getCacheDir().getUsableSpace()<MAX_ENTRY+64L*1024*1024)throw new IOException("ZIP grande demais ou espaço insuficiente");
                        out.write(buf,0,n);
                    }
                }
                zip=new ZipFile(staged);
            }
            List<ZipEntry> entries=new ArrayList<>();Enumeration<? extends ZipEntry> all=zip.entries();
            while(all.hasMoreElements()){
                check();ZipEntry e=all.nextElement();if(kind(e)!=0){entries.add(e);if(entries.size()>50000)throw new IOException("ZIP com entradas demais");}
            }
            Report report=new Report();report.total=entries.size();report.deep=action!=null;
            List<String> names=new ArrayList<>();
            for(int i=0;i<Math.min(MAX_MEDIA,entries.size());i++)names.add(entries.get(i).getName());
            listener.entries(names);
            long read=0;
            for(int i=0;i<entries.size();i++){
                check();if(i>=MAX_MEDIA || read>=MAX_READ){report.limited=true;break;}
                ZipEntry e=entries.get(i);long size=e.getSize();
                progress.show("Analisando "+(i+1)+" / "+entries.size()+" clipes · "+report.rows.length()+" cenas");
                if(pending.contains(e.getName())||size<0 || size>MAX_ENTRY || size>MAX_READ-read){report.skipped++;listener.clip(e.getName(),new JSONArray());continue;}
                int before=report.rows.length();
                File temp=File.createTempFile("scene-media-",".tmp",c.getCacheDir());
                try{
                    try(InputStream in=zip.getInputStream(e);FileOutputStream out=new FileOutputStream(temp)){
                        byte[] b=new byte[65536];int n;long copied=0;
                        while((n=in.read(b))!=-1){check();copied+=n;read+=n;if(copied>MAX_ENTRY || read>MAX_READ)throw new IOException("Limite de leitura");out.write(b,0,n);}
                    }
                    if(kind(e)==1){
                        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;BitmapFactory.decodeFile(temp.getPath(),opts);
                        opts.inSampleSize=1;while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>512)opts.inSampleSize*=2;
                        opts.inJustDecodeBounds=false;opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
                        save(BitmapFactory.decodeFile(temp.getPath(),opts),e.getName(),-1,model,output,report,new HashSet<>());
                    }else{
                        MediaMetadataRetriever r=new MediaMetadataRetriever();
                        try{
                            r.setDataSource(temp.getPath());
                            String duration=r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                            long ms=duration==null?0:Long.parseLong(duration);
                            int w=Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                            int h=Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                            Set<String> used=new HashSet<>();
                            int samples=(int)Math.max(3,Math.min(8,(ms+2499)/2500));
                            for(int sample=0;sample<samples;sample++){
                                if(pending.contains(e.getName()))break;
                                double fraction=(sample+.5)/samples;
                                check();long at=ms>0?(long)(ms*fraction):-1;
                                Bitmap frame=null;
                                try{
                                    if(Build.VERSION.SDK_INT>=27 && w>0 && h>0){
                                        float ratio=Math.min(1f,384f/Math.max(w,h));
                                        frame=r.getScaledFrameAtTime(at<0?-1:at*1000,MediaMetadataRetriever.OPTION_CLOSEST,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio)));
                                    }else if(w<=4096 && h<=4096)frame=r.getFrameAtTime(at<0?-1:at*1000,MediaMetadataRetriever.OPTION_CLOSEST);
                                }catch(RuntimeException ignored){}
                                save(frame,e.getName(),at,model,output,report,used);
                                if(ms<=0)break;
                            }
                            if(action!=null && ms>=1000 && !pending.contains(e.getName())){
                                progress.show("Analisando movimentos · "+(i+1)+" / "+entries.size());
                                for(double fraction:ms>=3000?new double[]{.33,.67}:new double[]{.5}){
                                    check();
                                    ActionModel.Result temporal=action.classify(r,(long)(ms*fraction),ms,w,h);
                                    if(temporal!=null)saveMatches(temporal.preview,e.getName(),temporal.position,java.util.Collections.singletonList(temporal.match),output,report,used,"video");
                                }
                            }
                        }finally{try{r.release();}catch(Exception ignored){}}
                    }
                    if(report.rows.length()>before)report.scanned++;else report.skipped++;
                }catch(InterruptedException ex){throw ex;}
                catch(ai.onnxruntime.OrtException ex){throw ex;}
                catch(Exception ex){report.skipped++;}
                finally{temp.delete();}
                JSONArray published=new JSONArray();
                for(int j=before;j<report.rows.length();j++)published.put(report.rows.getJSONObject(j));
                listener.clip(e.getName(),published);
            }
            return report;
        }finally{
            if(zip!=null)try{zip.close();}catch(Exception ignored){}
            if(fd!=null)try{fd.close();}catch(Exception ignored){}
            if(staged!=null)staged.delete();
        }
    }
    private static void save(Bitmap frame,String entry,long ms,SceneClassifier model,File output,Report report,Set<String> used)throws Exception{
        if(frame==null)return;
        try{
            check();
            if(Build.VERSION.SDK_INT>=26 && frame.getConfig()==Bitmap.Config.HARDWARE){
                Bitmap cpu=frame.copy(Bitmap.Config.ARGB_8888,false);frame.recycle();frame=cpu;if(frame==null)return;
            }
            int[] samples=new int[144];
            for(int y=0;y<12;y++)for(int x=0;x<12;x++)samples[y*12+x]=frame.getPixel(Math.min(frame.getWidth()-1,(2*x+1)*frame.getWidth()/24),Math.min(frame.getHeight()-1,(2*y+1)*frame.getHeight()/24));
            if(!FrameQuality.accept(samples))return;
            java.util.List<SceneClassifier.Match> matches=model.classify(frame);
            saveMatches(frame,entry,ms,matches,output,report,used,"anime");
            frame=null; // saveMatches owns the bitmap.
        }finally{if(frame!=null && !frame.isRecycled())frame.recycle();}
    }
    private static void saveMatches(Bitmap frame,String entry,long ms,List<SceneClassifier.Match> matches,File output,Report report,Set<String> used,String source)throws Exception{
        try{
            java.util.List<SceneClassifier.Match> fresh=new java.util.ArrayList<>();
            for(SceneClassifier.Match match:matches){
                if("Indefinido".equals(match.label) && !used.isEmpty())continue;
                if(!used.contains(match.label)){fresh.add(match);continue;}
                for(int i=report.rows.length()-1;i>=0;i--){
                    JSONObject prior=report.rows.getJSONObject(i);
                    if(!entry.equals(prior.optString("entry")))break;
                    if(match.label.equals(prior.optString("category")) && match.score>prior.optDouble("score",0)+.03){fresh.add(match);break;}
                }
            }
            if(fresh.isEmpty())return;
            if(output.getUsableSpace()<32L*1024*1024)throw new IOException("Espaço insuficiente");
            String name=String.format(Locale.ROOT,"%05d.jpg",report.rows.length());
            float scale=Math.min(1f,320f/Math.max(frame.getWidth(),frame.getHeight()));
            Bitmap small=Bitmap.createScaledBitmap(frame,Math.max(1,Math.round(frame.getWidth()*scale)),Math.max(1,Math.round(frame.getHeight()*scale)),true);
            try(FileOutputStream out=new FileOutputStream(new File(output,name))){if(!small.compress(Bitmap.CompressFormat.JPEG,80,out))throw new IOException("Falha ao salvar prévia");}
            finally{if(small!=frame)small.recycle();}
            for(SceneClassifier.Match match:fresh){
                used.add(match.label);
                report.rows.put(new JSONObject().put("entry",entry).put("ms",ms).put("category",match.label).put("thumb",name).put("score",match.score).put("source",source));
            }
        }finally{if(frame!=null && !frame.isRecycled())frame.recycle();}
    }
}
