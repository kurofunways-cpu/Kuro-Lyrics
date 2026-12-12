package io.github.kurofunways.lyrics;
import java.util.ArrayList;
import java.util.Locale;
import java.text.Normalizer;
final class AutoTiming {
    private static final class Entry{
        final String words,synced;final long duration;
        Entry(String w,String s,long d){words=w;synced=s;duration=d;}
    }
    private final ArrayList<Entry> entries=new ArrayList<>();
    void add(String words,String synced,double seconds){
        if(words==null||synced==null||synced.trim().isEmpty()||synced.length()>100000||!Double.isFinite(seconds)||seconds<=0||seconds>Integer.MAX_VALUE/1000.0)return;
        entries.add(new Entry(words,synced,Math.round(seconds*1000)));
    }
    private static String normalized(String s){
        return Normalizer.normalize(s,Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replaceAll("\\s+"," ").trim();
    }
    String suggest(String words,long duration){
        if(words==null||duration<=0)return null;
        String best=null;long distance=Long.MAX_VALUE;boolean ambiguous=false;
        for(Entry e:entries){
            long diff=Math.abs(e.duration-duration);
            if(diff>1500||!normalized(e.words).equals(normalized(words)))continue;
            try{
                String validated=LyricTiming.export(e.synced,duration);
                StringBuilder plain=new StringBuilder();
                for(String row:validated.split("\\n",-1))if(!row.isEmpty())plain.append(LyricTiming.lyric(row)).append(' ');
                if(!normalized(plain.toString()).equals(normalized(words)))continue;
                if(diff<distance){best=validated;distance=diff;ambiguous=false;}
                else if(diff==distance&&!validated.equals(best))ambiguous=true;
            }catch(IllegalArgumentException ignored){}
        }
        return ambiguous?null:best;
    }
}
