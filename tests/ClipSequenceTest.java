package io.github.kurofunways.lyrics;
import java.util.*;
public class ClipSequenceTest {
 public static void main(String[] args){
  ClipSequence s=new ClipSequence(Arrays.asList("a","b","c","b"),"b");
  if(s.size()!=3||s.position()!=2||!s.current().equals("b"))throw new AssertionError("snapshot");
  if(!s.move(1)||!s.current().equals("c")||s.move(1))throw new AssertionError("next boundary");
  if(!s.move(-1)||!s.current().equals("b"))throw new AssertionError("previous");
  if(!"c".equals(s.removeCurrent())||s.size()!=2)throw new AssertionError("delete advances");
  if(!"a".equals(s.removeCurrent())||s.position()!=1)throw new AssertionError("delete last");
  if(s.removeCurrent()!=null||s.size()!=0||s.move(-1)||s.move(1))throw new AssertionError("empty");
  System.out.println("6 clip sequence checks passed");
 }
}
