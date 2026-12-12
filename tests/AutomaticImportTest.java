package io.github.kurofunways.lyrics;
public final class AutomaticImportTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        String cc0="https://creativecommons.org/publicdomain/zero/1.0/";
        check(OpenAudioMatch.item("Música","Artista","Musica","Artista",cc0,"audio"));
        check(!OpenAudioMatch.item("Música","Artista","Musica","Outro",cc0,"audio"));
        check(!OpenAudioMatch.item("Música","Artista","Musica","Artista","https://creativecommons.org/licenses/by-nd/4.0/","audio"));
        check(OpenAudioMatch.file("Música","Musica.mp3","","original","",1000));
        check(!OpenAudioMatch.file("Música","Outro.mp3","","original","",1000));
        check(!OpenAudioMatch.file("Música","../Musica.mp3","Musica","original","",1000));
        check(!OpenAudioMatch.file("Música","Musica.mp3","","original","true",1000));
        check(!OpenAudioMatch.file("Música","Musica.mp3","","original","",101L*1024*1024));
        AutoTiming t=new AutoTiming();
        t.add("Primeiro\nSegundo","[00:01.00]Primeiro\n[00:03.00]Segundo",10);
        check(t.suggest("Primeiro\nSegundo",10000)!=null);
        check(t.suggest("Primeiro\nSegundo",13000)==null);
        check(t.suggest("Outra letra",10000)==null);
        t.add("Primeiro\nSegundo","[00:02.00]Primeiro\n[00:03.00]Segundo",10);
        check(t.suggest("Primeiro\nSegundo",10000)==null);
        AutoTiming bad=new AutoTiming();bad.add("Primeiro\nSegundo","[00:01.00]Primeiro",10);
        check(bad.suggest("Primeiro\nSegundo",10000)==null);
        System.out.println("13 automatic import checks passed");
    }
}
