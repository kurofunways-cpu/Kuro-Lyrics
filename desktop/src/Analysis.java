package io.github.kurofunways.lyrics;

import ai.onnxruntime.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.FloatBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import org.json.*;
import static io.github.kurofunways.lyrics.RuntimeFiles.*;

final class Analysis {
    private final Media media;
    private final OrtEnvironment env=OrtEnvironment.getEnvironment();
    private final List<AnimeTags.Group> groups=new ArrayList<>();
    private final Map<Integer,String> actions=new HashMap<>();
    private final String input;
    private final int size;
    private final Path model,action;
    Analysis(Media media,boolean deep)throws Exception{
        this.media=media;
        JSONObject cfg=new JSONObject(Files.readString(app.resolve("scene_labels.json")));
        input=cfg.getString("input");size=cfg.getInt("size");
        for(Object item:cfg.getJSONArray("groups")){
            JSONObject group=(JSONObject)item;
            JSONArray a=group.getJSONArray("indexes");
            int[] indexes=new int[a.length()];
            for(int i=0;i<indexes.length;i++)indexes[i]=a.getInt(i);
            groups.add(new AnimeTags.Group(group.getString("label"),(float)group.getDouble("threshold"),indexes));
        }
        model=home.resolve("wd-convnext-v3.onnx");
        get(cfg.getString("url"),model,420L*1024*1024,cfg.getString("sha256"),media.status);
        if(deep){
            JSONObject temporal=new JSONObject(Files.readString(app.resolve("action_model.json")));
            String sha=temporal.getString("sha256");
            if(!sha.matches("[a-f0-9]{64}"))throw new IOException("Modelo inválido.");
            action=home.resolve("action-r3d18-"+sha+".onnx");
            get(RELEASE+action.getFileName(),action,160L*1024*1024,sha,media.status);
            JSONObject mapping=temporal.getJSONObject("mapping");
            for(String key:mapping.keySet())actions.put(Integer.valueOf(key),mapping.getString(key));
        }else action=null;
    }
    private OrtSession open(Path path)throws Exception{
        try(var opts=new OrtSession.SessionOptions()){
            opts.setIntraOpNumThreads(3);opts.setInterOpNumThreads(1);
            return env.createSession(path.toString(),opts);
        }
    }
    private float[] predict(OrtSession session,String name,float[] payload,long... shape)throws Exception{
        try(var tensor=OnnxTensor.createTensor(env,FloatBuffer.wrap(payload),shape);
            var results=session.run(Map.of(name,tensor))){
            return ((float[][])results.get(0).getValue())[0];
        }
    }
    private List<AnimeTags.Hit> classify(BufferedImage img,OrtSession session)throws Exception{
        BufferedImage square=new BufferedImage(size,size,BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g=square.createGraphics();
        g.setColor(Color.WHITE);g.fillRect(0,0,size,size);
        double scale=(double)size/Math.max(img.getWidth(),img.getHeight());
        int w=(int)Math.round(scale*img.getWidth()),h=(int)Math.round(scale*img.getHeight());
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(img,(size-w)/2,(size-h)/2,w,h,null);g.dispose();
        byte[] raw=((java.awt.image.DataBufferByte)square.getRaster().getDataBuffer()).getData();
        float[] data=new float[raw.length];
        for(int i=0;i<data.length;i++)data[i]=raw[i]&255;
        return AnimeTags.select(groups,predict(session,input,data,1,size,size,3));
    }
    private ActionEvidence.Hit motion(Path file,long start,OrtSession session)throws Exception{
        Path raw=Files.createTempFile(media.work,"frames-",".rgb");
        try{
            var cmd=media.command("-ss",Media.seconds(start));
            Media.input(cmd,file);
            cmd.addAll(List.of("-an","-vf","fps=15,scale=171:128,crop=112:112:29:8","-frames:v","16","-pix_fmt","rgb24","-f","rawvideo",raw.toString()));
            media.run(cmd,false);
            final int plane=112*112;
            byte[] data=Files.readAllBytes(raw);
            if(data.length!=plane*3*16)return null;
            float[] values=new float[data.length],mean={.43216f,.394666f,.37645f},std={.22803f,.22145f,.216989f};
            int[] last=null;
            float motion=0;
            for(int t=0;t<16;t++){
                int[] rgb=new int[plane];
                for(int i=0;i<plane;i++)for(int c=0;c<3;c++){
                    int value=data[(t*plane+i)*3+c]&255;
                    rgb[i]=(rgb[i]<<8)|value;
                    values[(c*16+t)*plane+i]=(value/255f-mean[c])/std[c];
                }
                if(last!=null){
                    float delta=ActionEvidence.difference(last,rgb);
                    if(ActionEvidence.abruptCut(delta))return null;
                    motion+=delta;
                }
                last=rgb;
            }
            return ActionEvidence.choose(predict(session,"video",values,1,3,16,112,112),actions,motion/15);
        }finally{Files.deleteIfExists(raw);}
    }
    private Map<String,Long> sample(Path file,boolean image,OrtSession wd,OrtSession temporal)throws Exception{
        Map<String,Long> labels=new HashMap<>();
        Map<String,Float> scores=new HashMap<>();
        long ms=image?0:media.probe(file).ms();
        int n=image?1:(int)Math.max(3,Math.min(8,(ms+2499)/2500));
        for(int k=0;k<n;k++){
            check();
            long at=(long)(ms*(k+.5)/n);
            BufferedImage frame=media.frame(file,at,size);
            if(!FrameQuality.accept(frame.getRGB(0,0,frame.getWidth(),frame.getHeight(),null,0,frame.getWidth())))continue;
            for(var hit:classify(frame,wd)){
                if(hit.score>scores.getOrDefault(hit.label,0f)){
                    labels.put(hit.label,image?-1L:at);scores.put(hit.label,hit.score);
                }
            }
        }
        if(temporal!=null&&ms>=1000){
            for(double fraction:ms>=3000?new double[]{.33,.67}:new double[]{.5}){
                long start=Math.max(0,Math.min(ms-1067,(long)(ms*fraction)-500));
                var hit=motion(file,start,temporal);
                if(hit!=null&&hit.score>scores.getOrDefault(hit.label,0f))labels.put(hit.label,start+533);
            }
        }
        return labels;
    }
    String analyze(Library lib)throws Exception{
        int i=0,done=0,skipped=0;
        try(OrtSession wd=open(model);OrtSession temporal=action==null?null:open(action)){
            for(var scene:lib.scenes){
                check();
                media.status.accept("Analisando cenas  ·  "+(++i)+" de "+lib.scenes.size());
                if(lib.manual.contains(scene))continue;
                Path file=null;
                try{
                    file=lib.extract(scene,media.work);
                    lib.label(scene,sample(file,scene.image,wd,temporal),false);
                    done++;
                }catch(IOException ex){skipped++;}
                finally{if(file!=null)Files.deleteIfExists(file);}
                if(i%20==0)lib.save();
            }
        }finally{lib.save();}
        return done+" analisadas  ·  "+lib.manual.size()+" correções preservadas  ·  "+skipped+" indisponíveis";
    }
}
