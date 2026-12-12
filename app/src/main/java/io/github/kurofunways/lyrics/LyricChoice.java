package io.github.kurofunways.lyrics;

import java.util.LinkedHashMap;
import java.text.Normalizer;
import java.util.Locale;

/** Prefer the most repeated version; break ties by presence of synchronized lyrics, then source order. */
final class LyricChoice {
    private static final class Entry {
        final String text;
        int votes;
        boolean synced;
        Entry(String text){this.text=text;}
    }
    private final LinkedHashMap<String,Entry> entries=new LinkedHashMap<>();
    private static String key(String text){
        return Normalizer.normalize(text,Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replaceAll("\\s+"," ").trim();
    }
    void add(String words,boolean synced){
        if(words==null||words.trim().isEmpty())return;
        String cleaned=words.trim(),k=key(cleaned);
        Entry entry=entries.get(k);
        if(entry==null){entry=new Entry(cleaned);entries.put(k,entry);}
        entry.votes++;entry.synced|=synced;
    }
    String best(){
        Entry best=null;
        for(Entry e:entries.values()){
            if(best==null||e.votes>best.votes||(e.votes==best.votes&&e.synced&&!best.synced))best=e;
        }
        return best==null?null:best.text;
    }
    int variants(){return entries.size();}
}
