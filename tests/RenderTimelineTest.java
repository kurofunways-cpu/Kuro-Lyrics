package io.github.kurofunways.lyrics;
public final class RenderTimelineTest {
    private static void equal(String a,String b){if(!a.equals(b))throw new AssertionError(a+" != "+b);}
    public static void main(String[] args){
        RenderTimeline t=new RenderTimeline("[00:01.00]Olá mundo\n[00:02.50]\n[00:03.00]Outro verso\n",4000);
        equal(t.at(0),"");equal(t.at(999999),"");equal(t.at(1000000),"Olá mundo");
        equal(t.at(2499999),"Olá mundo");equal(t.at(2500000),"");equal(t.at(2999999),"");
        equal(t.at(3000000),"Outro verso");equal(t.at(3999999),"Outro verso");
        try{new RenderTimeline("sem marcação",4000);throw new AssertionError("invalid");}catch(IllegalArgumentException expected){}
        try{new RenderTimeline("[00:03.00]a\n[00:02.00]b",4000);throw new AssertionError("order");}catch(IllegalArgumentException expected){}
        System.out.println("10 render timeline checks passed");
    }
}
