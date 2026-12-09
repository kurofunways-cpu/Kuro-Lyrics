package io.github.kurofunways.lyrics;
import java.util.Locale;
import java.util.regex.*;

/** Manual, centisecond LRC timing. All lyric text is preserved verbatim. */
final class LyricTiming {
    private static final Pattern STAMP=Pattern.compile("^\\[(\\d{1,6}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    static final class Edit {
        final String text;final int cursor;
        Edit(String text,int cursor){this.text=text;this.cursor=cursor;}
    }
    static String stamp(long ms){
        long cs=Math.max(0,ms)/10;
        return String.format(Locale.ROOT,"[%02d:%02d.%02d]",cs/6000,cs/100%60,cs%100);
    }
    static long time(String line){
        Matcher m=STAMP.matcher(line);if(!m.find())return -1;
        long sec=Long.parseLong(m.group(2));if(sec>=60)return -1;
        String fraction=m.group(3);
        long sub=fraction==null?0:Long.parseLong((fraction+"000").substring(0,3));
        return Long.parseLong(m.group(1))*60000+sec*1000+sub;
    }
    static String lyric(String line){return STAMP.matcher(line).replaceFirst("");}
    static int start(String text,int cursor){
        int p=Math.max(0,Math.min(text.length(),cursor));
        return p==0?0:text.lastIndexOf('\n',p-1)+1;
    }
    static int end(String text,int line){int e=text.indexOf('\n',line);return e<0?text.length():e;}
    static int move(String text,int cursor,int direction){
        int p=start(text,cursor);
        if(direction<0){
            while(p>0){p=start(text,p-1);if(!text.substring(p,end(text,p)).trim().isEmpty())return p;}
            return 0;
        }
        while(end(text,p)<text.length()){
            p=end(text,p)+1;
            if(!text.substring(p,end(text,p)).trim().isEmpty())return p;
        }
        return text.length();
    }
    static final class Focus {
        final String previous,current,next;
        final int ordinal,total,marked;
        final long time;
        final boolean complete;
        Focus(String previous,String current,String next,int ordinal,int total,int marked,long time,boolean complete){
            this.previous=previous;this.current=current;this.next=next;this.ordinal=ordinal;this.total=total;this.marked=marked;this.time=time;this.complete=complete;
        }
    }
    static Focus focus(String text,int cursor){
        int selected=start(text,cursor),total=0,marked=0,ordinal=0;
        String previous="",current="",next="";
        long at=-1;
        boolean found=false;
        for(int p=0;p<text.length();){
            int e=end(text,p);String raw=text.substring(p,e);
            String words=lyric(raw);boolean verse=!words.trim().isEmpty();long timestamp=time(raw);
            if(verse){total++;if(timestamp>=0)marked++;}
            if(!raw.trim().isEmpty()){
                String shown=verse?words:"Fim / pausa";
                if(p<selected){previous=shown;}
                else if(!found){found=true;current=shown;ordinal=total;at=timestamp;}
                else if(next.isEmpty())next=shown;
            }
            p=e+1;
        }
        return new Focus(previous,current,next,found?Math.max(1,ordinal):total,total,marked,at,!found&&total>0);
    }
    private static void validateNeighbors(String text,int line,int after,long value,long duration,boolean pause){
        if(duration<=0||value<0||value>duration||(!pause&&value==duration))throw new IllegalArgumentException("Tempo fora da duração do vídeo.");
        long before=-1,next=-1;
        for(int p=0;p<line;){
            int e=end(text,p);long t=time(text.substring(p,e));if(t>=0)before=t;p=e+1;
        }
        for(int p=after;p<text.length();){
            int e=end(text,p);long t=time(text.substring(p,e));if(t>=0){next=t;break;}p=e+1;
        }
        if(value<=before||(next>=0&&value>=next))throw new IllegalArgumentException("Tempo precisa ficar entre as marcações vizinhas.");
    }
    static Edit mark(String text,int cursor,long ms,long duration){
        int p=start(text,cursor);
        while(text.substring(p,end(text,p)).trim().isEmpty()){
            int e=end(text,p);if(e==text.length())throw new IllegalArgumentException("Selecione um verso da letra.");p=e+1;
        }
        int e=end(text,p);
        String raw=text.substring(p,e);
        long value=Math.max(0,ms)/10*10;
        validateNeighbors(text,p,e<text.length()?e+1:e,value,duration,lyric(raw).trim().isEmpty());
        String replaced=text.substring(0,p)+stamp(value)+lyric(raw)+text.substring(e);
        int next=end(replaced,p);
        if(next==replaced.length())replaced+="\n";
        return new Edit(replaced,next+1);
    }
    static Edit pause(String text,int cursor,long ms,long duration){
        int p=start(text,cursor);long value=Math.max(0,ms)/10*10;
        validateNeighbors(text,p,p,value,duration,true);
        String line=stamp(value)+"\n";
        return new Edit(text.substring(0,p)+line+text.substring(p),p+line.length());
    }
    static Edit adjust(String text,int cursor,long delta,long duration){
        int p=start(text,cursor),e=end(text,p);
        String raw=text.substring(p,e);long old=time(raw);
        if(old<0)throw new IllegalArgumentException("Selecione um verso já marcado.");
        long value=(old+delta)/10*10;
        validateNeighbors(text,p,e<text.length()?e+1:e,value,duration,lyric(raw).trim().isEmpty());
        return new Edit(text.substring(0,p)+stamp(value)+lyric(raw)+text.substring(e),p);
    }
    static String active(String text,long ms){
        long best=-1;String active="";
        for(String row:text.split("\n",-1)){
            long t=time(row);if(t>=0&&t<=ms&&t>=best){best=t;active=lyric(row);}
        }
        return active;
    }
    static String export(String text,long duration){
        if(duration<=0)throw new IllegalArgumentException("Abra um vídeo válido antes de salvar.");
        long previous=-1;int verses=0;
        StringBuilder out=new StringBuilder();
        for(String row:text.split("\n",-1)){
            if(row.trim().isEmpty())continue;
            long t=time(row);String words=lyric(row);
            if(t<0)throw new IllegalArgumentException("Marque todos os versos antes de exportar.");
            if(t<=previous||t>duration||(!words.trim().isEmpty()&&t==duration))throw new IllegalArgumentException("Tempos fora de ordem ou da duração.");
            if(STAMP.matcher(words).find())throw new IllegalArgumentException("Use apenas um tempo por linha.");
            if(!words.trim().isEmpty())verses++;
            out.append(stamp(t)).append(words).append('\n');previous=t;
        }
        if(verses==0)throw new IllegalArgumentException("Insira e marque a letra.");
        return out.toString();
    }
}
