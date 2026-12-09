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
    private static final String SHA="1b8a7abf13d9b8368267df47501d523789c4aeae66b2296ad98483239dfa32eb";
    private static final String URL="https://huggingface.co/SmilingWolf/wd-convnext-tagger-v3/resolve/7c4015e3bfa5e29dcee87ba0e7897d1e7604922d/model.onnx";
    private static final long MAX_MODEL=420L*1024*1024;
    interface Progress {void show(String text);}
    private final OrtEnvironment env;
    private final OrtSession session;
    private final String inputName;
    private final int size, outputs;
    private final java.util.List<AnimeTags.Group> groups=new java.util.ArrayList<>();
    static File model(Context c){return new File(c.getFilesDir(),"wd-convnext-v3.onnx");}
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
        File temp=File.createTempFile("anime-model-",".part",c.getFilesDir());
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
        JSONObject config;
        try(InputStream in=c.getAssets().open("scene_labels.json");ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)out.write(b,0,n);
            config=new JSONObject(out.toString("UTF-8"));
        }
        inputName=config.getString("input");size=config.getInt("size");outputs=config.getInt("outputs");
        JSONArray list=config.getJSONArray("groups");
        for(int i=0;i<list.length();i++){
            JSONObject row=list.getJSONObject(i);
            JSONArray indices=row.getJSONArray("indexes");int[] positions=new int[indices.length()];
            for(int j=0;j<positions.length;j++)positions[j]=indices.getInt(j);
            groups.add(new AnimeTags.Group(row.getString("label"),(float)row.getDouble("threshold"),positions));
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
        // Match upstream WD input: whole image, white square padding, NHWC BGR 0..255.
        Bitmap canvasImage=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
        int[] pixels=new int[size*size];
        try{
            android.graphics.Canvas canvas=new android.graphics.Canvas(canvasImage);
            canvas.drawColor(Color.WHITE);
            float scale=(float)size/Math.max(image.getWidth(),image.getHeight());
            float w=image.getWidth()*scale,h=image.getHeight()*scale;
            canvas.drawBitmap(image,null,new android.graphics.RectF((size-w)/2,(size-h)/2,(size+w)/2,(size+h)/2),new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
            canvasImage.getPixels(pixels,0,size,0,0,size,size);
        }finally{canvasImage.recycle();}
        float[] data=new float[3*pixels.length];
        for(int i=0;i<pixels.length;i++){data[i*3]=Color.blue(pixels[i]);data[i*3+1]=Color.green(pixels[i]);data[i*3+2]=Color.red(pixels[i]);}
        try(OnnxTensor tensor=OnnxTensor.createTensor(env,FloatBuffer.wrap(data),new long[]{1,size,size,3});
            OrtSession.Result result=session.run(Collections.singletonMap(inputName,tensor))){
            float[] scores=((float[][])result.get(0).getValue())[0];
            if(scores.length!=outputs)throw new IOException("Modelo e tags incompatíveis");
            java.util.List<Match> matches=new java.util.ArrayList<>();
            for(AnimeTags.Hit hit:AnimeTags.select(groups,scores))matches.add(new Match(hit.label,hit.score));
            return matches;
        }
    }
    @Override public void close()throws OrtException{session.close();}
}
