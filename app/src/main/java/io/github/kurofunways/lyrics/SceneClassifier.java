package io.github.kurofunways.lyrics;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import ai.onnxruntime.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.FloatBuffer;
import java.security.MessageDigest;
import java.util.Collections;

final class SceneClassifier implements AutoCloseable {
    private static final String SHA="44eece4fe5fe4e0359a88268a327adf758633a1aade3917690b952bef1501f96";
    private static final String URL="https://huggingface.co/Xenova/clip-vit-base-patch16/resolve/342fdf2f67aded64d138ff074745fb4a5d2bba5f/onnx/vision_model_quantized.onnx";
    private static final long MAX_MODEL=100L*1024*1024;
    interface Progress {void show(String text);}
    private final OrtEnvironment env;
    private final OrtSession session;
    private final String[] labels;
    private final float[][] vectors;
    static File model(Context c){return new File(c.getFilesDir(),"clip-vision-b16.onnx");}
    static boolean installed(Context c){return model(c).isFile();}
    private static String hash(File file)throws Exception{
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){
            byte[] buf=new byte[128*1024];int n;
            while((n=in.read(buf))!=-1){if(Thread.currentThread().isInterrupted())throw new InterruptedException();md.update(buf,0,n);}
        }
        StringBuilder s=new StringBuilder();for(byte b:md.digest())s.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return s.toString();
    }
    static void ensure(Context c,Progress progress)throws Exception{
        File target=model(c);
        if(target.isFile() && SHA.equals(hash(target))) return;
        if(target.exists())target.delete();
        if(c.getFilesDir().getUsableSpace()<MAX_MODEL+32L*1024*1024)throw new IOException("Espaço insuficiente para o modelo");
        File temp=File.createTempFile("clip-",".part",c.getFilesDir());
        HttpURLConnection conn=null;
        try{
            conn=(HttpURLConnection)new java.net.URL(URL).openConnection();
            conn.setConnectTimeout(20000);conn.setReadTimeout(30000);conn.setInstanceFollowRedirects(true);
            if(conn.getResponseCode()!=200 || !"https".equals(conn.getURL().getProtocol()))throw new IOException("Download do modelo indisponível");
            long count=0,last=0;
            try(InputStream in=conn.getInputStream();FileOutputStream out=new FileOutputStream(temp)){
                byte[] buf=new byte[128*1024];int n;
                while((n=in.read(buf))!=-1){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    count+=n;if(count>MAX_MODEL)throw new IOException("Modelo acima do limite");
                    out.write(buf,0,n);
                    if(count-last>=1024*1024){last=count;progress.show("Baixando modelo: "+(count/1024/1024)+" MB");}
                }
            }
            if(!SHA.equals(hash(temp)))throw new IOException("Modelo com assinatura SHA-256 inválida");
            if(!temp.renameTo(target))throw new IOException("Não foi possível salvar o modelo");
        }finally{if(conn!=null)conn.disconnect();temp.delete();}
    }
    SceneClassifier(Context c)throws Exception{
        JSONArray list;
        try(InputStream in=c.getAssets().open("scene_labels.json");ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)out.write(b,0,n);
            list=new JSONArray(out.toString("UTF-8"));
        }
        labels=new String[list.length()];vectors=new float[list.length()][512];
        for(int i=0;i<list.length();i++){
            JSONObject row=list.getJSONObject(i);labels[i]=row.getString("label");
            JSONArray v=row.getJSONArray("vector");if(v.length()!=512)throw new IOException("Modelo incompatível");
            for(int j=0;j<512;j++)vectors[i][j]=(float)v.getDouble(j);
        }
        env=OrtEnvironment.getEnvironment();
        try(OrtSession.SessionOptions options=new OrtSession.SessionOptions()){
            options.setIntraOpNumThreads(2);options.setInterOpNumThreads(1);
            session=env.createSession(model(c).getAbsolutePath(),options);
        }
    }
    static final class Match {
        final String label;final float score;
        Match(String label,float score){this.label=label;this.score=score;}
    }
    java.util.List<Match> classify(Bitmap image)throws Exception{
        int side=Math.min(image.getWidth(),image.getHeight());
        Bitmap crop=Bitmap.createBitmap(image,(image.getWidth()-side)/2,(image.getHeight()-side)/2,side,side);
        Bitmap scaled=Bitmap.createScaledBitmap(crop,224,224,true);
        int[] pixels=new int[224*224];scaled.getPixels(pixels,0,224,0,0,224,224);
        if(scaled!=crop && scaled!=image)scaled.recycle();if(crop!=image)crop.recycle();
        float[] data=new float[3*pixels.length];
        float[] mean={.48145466f,.4578275f,.40821073f},std={.26862954f,.26130258f,.27577711f};
        for(int i=0;i<pixels.length;i++){
            int p=pixels[i];data[i]=(Color.red(p)/255f-mean[0])/std[0];
            data[i+pixels.length]=(Color.green(p)/255f-mean[1])/std[1];
            data[i+2*pixels.length]=(Color.blue(p)/255f-mean[2])/std[2];
        }
        try(OnnxTensor tensor=OnnxTensor.createTensor(env,FloatBuffer.wrap(data),new long[]{1,3,224,224});
            OrtSession.Result result=session.run(Collections.singletonMap("pixel_values",tensor))){
            float[] x=((float[][])result.get("image_embeds").get().getValue())[0];
            double norm=0;for(float v:x)norm+=v*v;norm=Math.sqrt(norm);
            if(x.length!=512 || norm<=0 || !Double.isFinite(norm))return Collections.singletonList(new Match("Indefinido",0));
            java.util.ArrayList<Match> ranked=new java.util.ArrayList<>();
            for(int i=0;i<labels.length;i++){
                float dot=0;for(int j=0;j<x.length;j++)dot+=x[j]*vectors[i][j]/norm;
                ranked.add(new Match(labels[i],dot));
            }
            ranked.sort((a,b)->Float.compare(b.score,a.score));
            java.util.ArrayList<Match> selected=new java.util.ArrayList<>();
            float top=ranked.get(0).score;
            for(Match m:ranked){
                if(selected.size()>=3)break;
                if(m.score>=.19f && m.score>=top-.025f)selected.add(m);
            }
            if(selected.isEmpty())selected.add(new Match("Indefinido",top));
            return selected;
        }
    }
    @Override public void close()throws OrtException{session.close();}
}
