package io.github.kurofunways.lyrics;
import java.util.*;
/** Independent multi-label scores; no broad zero-shot label competition. */
final class AnimeTags{
    static final class Group{
        final String label;final float threshold;final int[] indexes;
        Group(String label,float threshold,int[] indexes){this.label=label;this.threshold=threshold;this.indexes=indexes;}
    }
    static final class Hit{
        final String label;final float score;
        Hit(String label,float score){this.label=label;this.score=score;}
    }
    static List<Hit> select(List<Group> groups,float[] scores){
        List<Hit> hits=new ArrayList<>();
        for(Group group:groups){
            float score=0;
            for(int i:group.indexes)if(i>=0&&i<scores.length&&Float.isFinite(scores[i]))score=Math.max(score,scores[i]);
            if(score>=group.threshold)hits.add(new Hit(group.label,score));
        }
        hits.sort((a,b)->Float.compare(b.score,a.score));
        if(hits.isEmpty())hits.add(new Hit("Indefinido",0));
        return hits;
    }
}
