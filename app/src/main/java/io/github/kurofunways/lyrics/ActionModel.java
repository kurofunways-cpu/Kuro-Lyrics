package io.github.kurofunways.lyrics;
import android.content.Context;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import ai.onnxruntime.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.FloatBuffer;
import java.security.MessageDigest;
import java.util.*;

/** Optional temporal inference: 16 consecutive frames sampled at 15 fps. */
final class ActionModel implements AutoCloseable{
    private static final String BASE="https://github.com/kurofunways-cpu/Kuro-Lyrics/releases/download/android-latest/";
    private final OrtEnvironment env;
    private final OrtSession session;
    private final Map<Integer,String> labels=new HashMap<>();
    private static JSONObject config(Context c)throws Exception{
        try(InputStream in=c.getAssets().open("action_model.json");ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[4096];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
            return new JSONObject(out.toString("UTF-8"));
        }
    }
    private static File model(Context c,JSONObject cfg)throws Exception{
        String name=cfg.getString("name");
        if(!name.matches("action-r3d18-[a-f0-9]{64}\\.onnx"))throw new IOException("Modelo inválido");
        return new File(c.getFilesDir(),name);
    }
    static boolean installed(Context c){try{return model(c,config(c)).isFile();}catch(Exception ex){return false;}}
    private static String hash(File file)throws Exception{
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){
            byte[] b=new byte[128*1024];int n;while((n=in.read(b))!=-1){SceneIndex.check();md.update(b,0,n);}
        }
        StringBuilder out=new StringBuilder();for(byte b:md.digest())out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();
    }
    static void ensure(Context c,SceneClassifier.Progress progress)throws Exception{
        JSONObject cfg=config(c);File target=model(c,cfg);long size=cfg.getLong("size");
        String sha=cfg.getString("sha256");
        if(size<=0||size>160L*1024*1024||!target.getName().equals("action-r3d18-"+sha+".onnx"))throw new IOException("Metadados de ações inválidos");
        if(target.isFile()&&target.length()==size&&sha.equals(hash(target)))return;
        if(c.getFilesDir().getUsableSpace()<size+32L*1024*1024)throw new IOException("Espaço insuficiente para IA de vídeo");
        File tmp=File.createTempFile("action-model-",".part",c.getFilesDir());HttpURLConnection conn=null;
        try{
            conn=(HttpURLConnection)new java.net.URL(BASE+target.getName()).openConnection();
            conn.setConnectTimeout(20000);conn.setReadTimeout(30000);conn.setInstanceFollowRedirects(true);
            if(conn.getResponseCode()!=200||!"https".equals(conn.getURL().getProtocol()))throw new IOException("Download da IA de vídeo indisponível");
            try(InputStream in=conn.getInputStream();FileOutputStream out=new FileOutputStream(tmp)){
                byte[] b=new byte[128*1024];long count=0,last=0;int n;
                while((n=in.read(b))!=-1){SceneIndex.check();count+=n;if(count>size)throw new IOException("Tamanho inválido");out.write(b,0,n);
                    if(count-last>=1024*1024){last=count;progress.show("Baixando IA de vídeo: "+count/1024/1024+" MB");}}
            }
            if(tmp.length()!=size||!sha.equals(hash(tmp)))throw new IOException("Modelo de vídeo não verificado");
            if(!tmp.renameTo(target))throw new IOException("Falha ao salvar IA de vídeo");
        }finally{if(conn!=null)conn.disconnect();tmp.delete();}
    }
    ActionModel(Context c)throws Exception{
        JSONObject cfg=config(c),mapping=cfg.getJSONObject("mapping");
        Iterator<String> keys=mapping.keys();while(keys.hasNext()){String k=keys.next();labels.put(Integer.parseInt(k),mapping.getString(k));}
        env=OrtEnvironment.getEnvironment();
        try(OrtSession.SessionOptions opts=new OrtSession.SessionOptions()){
            opts.setIntraOpNumThreads(2);opts.setInterOpNumThreads(1);
            opts.setMemoryPatternOptimization(false);
            session=env.createSession(model(c,cfg).getAbsolutePath(),opts);
        }
    }
    static final class Result{
        final SceneClassifier.Match match;final Bitmap preview;final long position;
        Result(SceneClassifier.Match match,Bitmap preview,long position){this.match=match;this.preview=preview;this.position=position;}
    }
    Result classify(MediaMetadataRetriever r,long center,long duration,int width,int height)throws Exception{
        if(duration<1000||width<=0||height<=0||(Build.VERSION.SDK_INT<27&&(width>4096||height>4096)))return null;
        long start=Math.max(0,Math.min(center-500,duration-1001));
        final int T=16,S=112,P=S*S;
        float[] input=new float[3*T*P];
        float[] mean={.43216f,.394666f,.37645f},std={.22803f,.22145f,.216989f};
        int[] previous=null;float motion=0;Bitmap preview=null;boolean success=false;
        try{
            for(int t=0;t<T;t++){
                SceneIndex.check();long at=Math.min(duration-1,start+Math.round(t*1000f/15));
                Bitmap frame=null,scaled=null;
                try{
                    if(Build.VERSION.SDK_INT>=27){
                        float scale=Math.min(1f,384f/Math.max(width,height));
                        frame=r.getScaledFrameAtTime(at*1000,MediaMetadataRetriever.OPTION_CLOSEST,Math.max(1,Math.round(width*scale)),Math.max(1,Math.round(height*scale)));
                    }else frame=r.getFrameAtTime(at*1000,MediaMetadataRetriever.OPTION_CLOSEST);
                    if(frame==null)return null;
                    if(Build.VERSION.SDK_INT>=26&&frame.getConfig()==Bitmap.Config.HARDWARE){
                        Bitmap cpu=frame.copy(Bitmap.Config.ARGB_8888,false);frame.recycle();frame=cpu;if(frame==null)return null;
                    }
                    if(t==8)preview=Bitmap.createScaledBitmap(frame,Math.max(1,Math.round(frame.getWidth()*Math.min(1f,320f/Math.max(frame.getWidth(),frame.getHeight())))),Math.max(1,Math.round(frame.getHeight()*Math.min(1f,320f/Math.max(frame.getWidth(),frame.getHeight())))),true);
                    if(preview==frame)preview=frame.copy(Bitmap.Config.ARGB_8888,false);
                    scaled=Bitmap.createScaledBitmap(frame,171,128,true);
                    int[] pixels=new int[P];scaled.getPixels(pixels,0,S,(171-S)/2,(128-S)/2,S,S);
                    if(previous!=null){
                        float diff=ActionEvidence.difference(previous,pixels);
                        if(ActionEvidence.abruptCut(diff))return null;
                        motion+=diff;
                    }
                    previous=pixels;
                    for(int i=0;i<P;i++){
                        int p=pixels[i];input[t*P+i]=(Color.red(p)/255f-mean[0])/std[0];
                        input[(T+t)*P+i]=(Color.green(p)/255f-mean[1])/std[1];
                        input[(2*T+t)*P+i]=(Color.blue(p)/255f-mean[2])/std[2];
                    }
                }finally{if(scaled!=null&&scaled!=frame)scaled.recycle();if(frame!=null&&!frame.isRecycled())frame.recycle();}
            }
            try(OnnxTensor tensor=OnnxTensor.createTensor(env,FloatBuffer.wrap(input),new long[]{1,3,T,S,S});
                OrtSession.Result result=session.run(Collections.singletonMap("video",tensor))){
                float[] logits=((float[][])result.get(0).getValue())[0];
                ActionEvidence.Hit hit=ActionEvidence.choose(logits,labels,motion/(T-1));
                if(hit==null||preview==null)return null;
                success=true;return new Result(new SceneClassifier.Match(hit.label,hit.score),preview,start+533);
            }
        }finally{if(!success&&preview!=null)preview.recycle();}
    }
    @Override public void close()throws OrtException{session.close();}
}
