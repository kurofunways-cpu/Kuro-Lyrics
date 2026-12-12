package io.github.kurofunways.lyrics;

import java.util.*;
import static io.github.kurofunways.lyrics.BackgroundClips.*;

public class BackgroundClipsTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void coverage(List<Shot> shots,long duration,int expected){
        Set<Scene> used=new HashSet<>();
        long cursor=0;
        for(Shot shot:shots){
            check(shot.start==cursor && shot.duration>0 && shot.scene!=null);
            cursor+=shot.duration;
            if(used.size()<expected)check(used.add(shot.scene));
        }
        check(cursor==duration && used.size()==expected);
    }
    public static void main(String[] args){
        RenderTimeline lyrics=new RenderTimeline("[00:02.00]A CHUVA caiu\n[00:04.00]Olhos no céu",6000);
        Scene rain=new Scene("A","same.mp4",false);rain.tags.put("Chuva",1450L);
        Scene sky=new Scene("B","same.mp4",false);sky.tags.put("Céu",3800L);
        Scene photo=new Scene("C","photo.jpg",true);
        List<Scene> all=new ArrayList<>(Arrays.asList(rain,sky,photo));
        List<Shot> shots=plan(all,6000,lyrics,false);
        coverage(shots,6000,3);
        check(shots.get(0).scene==photo && shots.get(1).scene==rain && shots.get(1).focus==1450);
        check(shots.get(2).scene==sky && shots.get(2).focus==3800);
        for(int i=0;i<60;i++)all.add(new Scene("ZIP"+(i%4),"img"+i+".png",true));
        coverage(plan(all,90123,lyrics,false),90123,63);
        coverage(plan(all,6000,lyrics,true),6000,63);
        coverage(plan(all,6000,lyrics,false),6000,6);
        coverage(plan(all,1000,lyrics,true),1000,29);
        coverage(plan(Collections.singletonList(photo),12001,lyrics,false),12001,1);
        check(plan(Collections.emptyList(),6000,lyrics,false).isEmpty());
        check(themes("LÁGRIMAS e coração").containsAll(Arrays.asList("Choro","Romance")));
        check(themes("amar").size()==1);
        System.out.println("Mixed ZIP coverage, timing, repeat and scene matches passed");
    }
}
