package io.github.kurofunways.lyrics;

import java.text.Normalizer;
import java.util.*;

/** Plan on metadata only. Files with the same path in different ZIPs stay distinct. */
final class BackgroundClips {
    static final class Scene {
        final String archive,name;
        final boolean image;
        final Map<String,Long> tags=new HashMap<>();
        Scene(String archive,String name,boolean image){
            this.archive=archive;this.name=name;this.image=image;
        }
    }
    static final class Shot {
        final long start,duration;
        final Set<String> themes;
        Scene scene;
        long focus=-1;
        Shot(long start,long end,String text){
            this.start=start;duration=end-start;themes=themes(text);
        }
    }
    private static final Map<String,String> labels=new HashMap<>();
    private static void words(String label,String tokens){
        for(String word:tokens.split(" "))labels.put(word,label);
    }
    static {
        words("Mãos","mao maos dedos hand hands");
        words("Choro","choro chora chorei chorar lagrimas lagrima tears cry crying");
        words("Tristeza","triste tristeza saudade saudades solidao sozinho sozinha dor sad lonely");
        words("Alegria","feliz felicidade alegria sorriso sorrir sorri risada smile happy");
        words("Romance","amor amar amo amei amando coracao paixao love heart");
        words("Beijo","beijo beijar beijos boca labios kiss");
        words("Abraço","abraco abracar abracos bracos hug");
        words("Raiva","raiva odio furia angry hate");
        words("Medo","medo terror fear afraid");
        words("Céu","ceu sol nuvem nuvens aurora amanhecer sky sun clouds");
        words("Noite","lua luar estrelas estrela noite noites madrugada escuridao moon night stars");
        words("Água","agua mar oceano rio ondas lago sea ocean water");
        words("Praia / piscina","praia piscina areia beach");
        words("Chuva","chuva chover chove tempestade rain storm");
        words("Neve","neve gelo frio snow");
        words("Natureza","flor flores jardim campo floresta arvore montanha vento flowers forest");
        words("Cidade","cidade rua ruas predios city street");
        words("Interior","casa quarto home");
        words("Olhos","olho olhos olhar eyes");
        words("Personagem","rosto face");
        words("Dança","danca dancar dancando dance dancing");
        words("Música","musica cantar canto cancao som voz piano music song sing");
        words("Caminhando","andar caminho caminhar andando passos walk");
        words("Correndo","correndo correr corre fugir run running");
        words("Veículos","carro trem aviao moto car train");
        words("Fogo","fogo chama chamas queimar arder fire flames");
        words("Explosão","explosao explodir explosion");
        words("Ação","luta lutar batalha guerra fight battle");
        words("Morte","morte morrer morreu death");
        words("Sangue","sangue blood");
        words("Sono","sono dormir sonho sonhos sonhar sleep dream");
        words("Comida","comida comer fome food");
    }
    static Set<String> themes(String text){
        String normalized=Normalizer.normalize(text.toLowerCase(Locale.ROOT),Normalizer.Form.NFD)
            .replaceAll("\\p{M}+","");
        Set<String> result=new LinkedHashSet<>();
        for(String token:normalized.split("[^a-z]+")){
            String label=labels.get(token);
            if(label!=null)result.add(label);
        }
        return result;
    }

    static List<Shot> plan(List<Scene> library,long duration,RenderTimeline timeline,boolean fast){
        if(library.isEmpty()||duration<=0)return Collections.emptyList();
        // Keep verse boundaries, then split the longest intervals to fit the collection.
        long minimum=fast?34:1000;
        TreeSet<Long> cuts=new TreeSet<>();
        cuts.add(0L);cuts.add(duration);
        long last=0;
        for(long time:timeline.startsMs()){
            if(time-last>=minimum && duration-time>=minimum){cuts.add(time);last=time;}
        }
        int target=(int)Math.min(Math.max(1,duration/minimum),Math.max(library.size(),(duration+4999)/5000));
        if(cuts.size()-1<target){
            // Even spacing avoids losing slots when closely spaced verses are present.
            cuts.clear();cuts.add(0L);
            for(int i=1;i<target;i++){
                long ideal=duration*i/target;
                long near=timeline.nearestMs(ideal);
                long boundary=near>=cuts.last()+minimum && duration-near>=(target-i)*minimum
                    && Math.abs(near-ideal)<=duration/target/4?near:ideal;
                cuts.add(Math.max(cuts.last()+minimum,boundary));
            }
            cuts.add(duration);
        }
        List<Shot> shots=new ArrayList<>();
        last=0;
        for(long end:cuts){
            if(end>last)shots.add(new Shot(last,end,timeline.at((last+(end-last)/2)*1000)));
            last=end;
        }
        Map<String,List<Scene>> groups=new LinkedHashMap<>();
        for(Scene scene:library)groups.computeIfAbsent(scene.archive,k->new ArrayList<>()).add(scene);
        List<Scene> order=new ArrayList<>();
        ArrayDeque<List<Scene>> queue=new ArrayDeque<>(groups.values());
        for(List<Scene> group:queue)Collections.shuffle(group);
        while(!queue.isEmpty()){
            List<Scene> group=queue.remove();
            order.add(group.remove(group.size()-1));
            if(!group.isEmpty())queue.add(group);
        }
        // Reserve matching scenes before unrelated instrumental sections consume them.
        for(int base=0;base<shots.size();base+=order.size()){
            int end=Math.min(shots.size(),base+order.size());
            Set<Scene> used=new HashSet<>();
            for(int i=base;i<end;i++){
                Shot shot=shots.get(i);
                if(shot.themes.isEmpty())continue;
                int best=0;
                for(Scene scene:order){
                    if(used.contains(scene))continue;
                    int score=0;long focus=-1;
                    for(String theme:shot.themes)if(scene.tags.containsKey(theme)){
                        if(score++==0)focus=scene.tags.get(theme);
                    }
                    if(score>best){best=score;shot.scene=scene;shot.focus=focus;}
                    if(best==shot.themes.size())break;
                }
                if(shot.scene!=null)used.add(shot.scene);
            }
            Iterator<Scene> free=order.iterator();
            for(int i=base;i<end;i++){
                Shot shot=shots.get(i);
                if(shot.scene!=null)continue;
                do{shot.scene=free.next();}while(used.contains(shot.scene));
            }
        }
        return shots;
    }
}
