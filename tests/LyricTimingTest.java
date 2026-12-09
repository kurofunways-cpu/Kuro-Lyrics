package io.github.kurofunways.lyrics;
public class LyricTimingTest{
    static void check(boolean value,String name){if(!value)throw new AssertionError(name);}
    public static void main(String[] args){
        String original="Primeira linha\n\nSegunda linha";
        LyricTiming.Edit a=LyricTiming.mark(original,0,1234,10000);
        check(a.text.startsWith("[00:01.23]Primeira linha"),"mark first");
        LyricTiming.Edit b=LyricTiming.mark(a.text,a.cursor,3456,10000);
        check(b.text.contains("[00:03.45]Segunda linha"),"skip blank");
        LyricTiming.Edit p=LyricTiming.pause(b.text,b.cursor,5000,10000);
        check(p.text.endsWith("[00:05.00]\n"),"pause");
        check(LyricTiming.active(p.text,4000).equals("Segunda linha")&&LyricTiming.active(p.text,5000).isEmpty(),"preview");
        LyricTiming.Edit adjusted=LyricTiming.adjust(p.text,p.text.indexOf("Segunda"),250,10000);
        check(adjusted.text.contains("[00:03.70]Segunda linha"),"adjust");
        check(LyricTiming.export(adjusted.text,10000).equals("[00:01.23]Primeira linha\n[00:03.70]Segunda linha\n[00:05.00]\n"),"export");
        check(LyricTiming.move(b.text,b.text.indexOf("Segunda"),-1)==0,"previous verse");
        try{LyricTiming.mark(a.text,a.cursor,100,10000);throw new AssertionError("order");}catch(IllegalArgumentException expected){}
        try{LyricTiming.export(original,10000);throw new AssertionError("unmarked");}catch(IllegalArgumentException expected){}
        try{LyricTiming.adjust(p.text,0,-2000,10000);throw new AssertionError("negative");}catch(IllegalArgumentException expected){}
        check(LyricTiming.time("[01:02.345]abc")==62345,"parse");
        LyricTiming.Focus first=LyricTiming.focus(original,0);
        check(first.total==2&&first.ordinal==1&&first.next.equals("Segunda linha"),"focus first");
        LyricTiming.Focus second=LyricTiming.focus(a.text,a.cursor);
        check(second.ordinal==2&&second.marked==1&&second.previous.equals("Primeira linha")&&second.current.equals("Segunda linha"),"focus blank gap");
        LyricTiming.Focus done=LyricTiming.focus(p.text,p.cursor);
        check(done.complete&&done.marked==2&&done.previous.equals("Fim / pausa"),"focus end");
        System.out.println("14 manual lyric timing checks passed");
    }
}
