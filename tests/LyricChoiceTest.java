package io.github.kurofunways.lyrics;
public final class LyricChoiceTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        LyricChoice c=new LyricChoice();check(c.best()==null);
        c.add("Versão A",false);c.add("Versão B",true);check("Versão B".equals(c.best()));
        c.add(" versão   a ",false);check("Versão A".equals(c.best()));check(c.variants()==2);
        c.add("Versão C",true);c.add("Versão C",true);check("Versão C".equals(c.best()));
        c.add(" ",true);check(c.variants()==3);
        System.out.println("6 lyric variant selection checks passed");
    }
}
