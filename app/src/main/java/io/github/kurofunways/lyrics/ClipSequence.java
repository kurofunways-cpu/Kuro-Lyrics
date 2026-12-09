package io.github.kurofunways.lyrics;
import java.util.*;
/** Stable snapshot of the filtered list, independently of live analysis changes. */
final class ClipSequence {
    private final ArrayList<String> entries;
    private int index;
    ClipSequence(List<String> names,String selected){
        entries=new ArrayList<>(new LinkedHashSet<>(names));
        index=entries.indexOf(selected);
        if(index<0&&!entries.isEmpty())index=0;
    }
    String current(){return index>=0&&index<entries.size()?entries.get(index):null;}
    int size(){return entries.size();}
    int position(){return index+1;}
    boolean canMove(int direction){return index+direction>=0&&index+direction<entries.size();}
    boolean move(int direction){if(!canMove(direction))return false;index+=direction;return true;}
    String removeCurrent(){
        if(current()==null)return null;
        entries.remove(index);
        if(index>=entries.size())index=entries.size()-1;
        return current();
    }
}
