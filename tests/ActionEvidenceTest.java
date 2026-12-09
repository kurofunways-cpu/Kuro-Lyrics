package io.github.kurofunways.lyrics;
import java.util.*;
public class ActionEvidenceTest {
 public static void main(String[] args){
  Map<Integer,String> m=new HashMap<>();m.put(4,"Dança");
  float[] logits=new float[400];logits[4]=12;
  if(ActionEvidence.choose(logits,m,15)==null)throw new AssertionError("strong action");
  if(ActionEvidence.choose(logits,m,0)!=null)throw new AssertionError("static frame");
  logits[3]=13;if(ActionEvidence.choose(logits,m,15)!=null)throw new AssertionError("unmapped best");
  logits[3]=11.9f;if(ActionEvidence.choose(logits,m,15)!=null)throw new AssertionError("ambiguous");
  if(!ActionEvidence.abruptCut(ActionEvidence.difference(new int[]{0xff000000},new int[]{0xffffffff})))throw new AssertionError("cut");
  if(ActionEvidence.difference(new int[]{7},new int[]{7})!=0)throw new AssertionError("still");
  System.out.println("6 action evidence checks passed");
 }
}
