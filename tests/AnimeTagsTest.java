package io.github.kurofunways.lyrics;
import java.util.*;
public class AnimeTagsTest{
 public static void main(String[] args){
  List<AnimeTags.Group> g=Arrays.asList(new AnimeTags.Group("Mãos",.45f,new int[]{0}),new AnimeTags.Group("Sangue",.55f,new int[]{1}),new AnimeTags.Group("Choro",.45f,new int[]{2}));
  List<AnimeTags.Hit> hits=AnimeTags.select(g,new float[]{.90f,.1f,.2f});
  if(hits.size()!=1||!hits.get(0).label.equals("Mãos"))throw new AssertionError("hands only");
  hits=AnimeTags.select(g,new float[]{.1f,.8f,.9f});
  if(hits.size()!=2||!hits.get(0).label.equals("Choro"))throw new AssertionError("independent tags");
  hits=AnimeTags.select(g,new float[]{.1f,.3f,Float.NaN});
  if(hits.size()!=1||!hits.get(0).label.equals("Indefinido"))throw new AssertionError("uncertain");
  System.out.println("3 anime tag selection checks passed");
 }
}
