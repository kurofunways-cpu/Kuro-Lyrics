package io.github.kurofunways.lyrics;
import java.util.*;
/** Conservative gating: do not infer an action just because it is the nearest class. */
final class ActionEvidence {
    static final class Hit{
        final String label;final float score;
        Hit(String label,float score){this.label=label;this.score=score;}
    }
    static Hit choose(float[] logits,Map<Integer,String> labels,float motion){
        if(logits.length!=400)return null;
        int best=0;float max=-Float.MAX_VALUE;
        for(int i=0;i<logits.length;i++){if(!Float.isFinite(logits[i]))return null;if(logits[i]>max){max=logits[i];best=i;}}
        String label=labels.get(best);if(label==null)return null;
        double denominator=0;float runner=-Float.MAX_VALUE;
        for(int i=0;i<logits.length;i++){
            denominator+=Math.exp(logits[i]-max);
            if(i!=best)runner=Math.max(runner,logits[i]);
        }
        float score=(float)(1/denominator);
        if(score<.45f || max-runner<.45f)return null;
        if((label.equals("Dança")||label.equals("Ação")||label.equals("Correndo")||label.equals("Caminhando"))&&motion<3f)return null;
        return new Hit(label,score);
    }
    static float difference(int[] a,int[] b){
        if(a.length!=b.length||a.length==0)return 0;
        long diff=0;
        for(int i=0;i<a.length;i++){
            diff+=Math.abs(((a[i]>>16)&255)-((b[i]>>16)&255));
            diff+=Math.abs(((a[i]>>8)&255)-((b[i]>>8)&255));
            diff+=Math.abs((a[i]&255)-(b[i]&255));
        }
        return diff/(3f*a.length);
    }
    static boolean abruptCut(float difference){return difference>65f;}
}
