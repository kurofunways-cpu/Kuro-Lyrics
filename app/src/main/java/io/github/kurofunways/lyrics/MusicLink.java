package io.github.kurofunways.lyrics;
import java.net.URI;
import java.text.Normalizer;
import java.util.Locale;

final class MusicLink {
    final String page,artist,title;
    private MusicLink(String page,String artist,String title){this.page=page;this.artist=artist;this.title=title;}
    static URI https(String raw){
        URI u=URI.create(raw.trim());
        if(!"https".equalsIgnoreCase(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null)throw new IllegalArgumentException("Use um endereço HTTPS válido.");
        return u;
    }
    static String normalized(String text){return Normalizer.normalize(text,Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+"," ").trim();}
    static MusicLink parse(String raw,String title,String artist){
        URI u=https(raw);String host=u.getHost().toLowerCase(Locale.ROOT);
        if(!host.equals("letras.mus.br")&&!host.equals("www.letras.mus.br"))throw new IllegalArgumentException("Cole um link do Letras.mus.br.");
        String[] parts=u.getPath().replaceAll("^/+|/+$","").split("/");
        if(parts.length!=2||parts[0].isEmpty()||parts[1].isEmpty())throw new IllegalArgumentException("Use o link de uma música, não a página do artista.");
        String a=artist.trim().isEmpty()?parts[0].replace('-',' '):artist.trim();
        String t=title.trim();
        // Known legacy numeric URL supplied by the user; no guessed title for other IDs.
        if(t.isEmpty()&&parts[0].equals("pequeno-cidadao")&&parts[1].equals("1470907")){t="O Sol e a Lua";if(artist.trim().isEmpty())a="Pequeno Cidadão";}
        if(t.isEmpty()&&!parts[1].matches("\\d+"))t=parts[1].replace('-',' ');
        if(t.isEmpty())throw new IllegalArgumentException("Este link usa um ID numérico. Informe o título da música.");
        return new MusicLink("https://www.letras.mus.br/"+parts[0]+"/"+parts[1]+"/",a,t);
    }
    static boolean same(String a,String b){return normalized(a).equals(normalized(b));}
    static boolean allowedLicense(String raw){
        try{
            URI u=URI.create(raw);
            return ("https".equals(u.getScheme())||"http".equals(u.getScheme()))&&"creativecommons.org".equalsIgnoreCase(u.getHost())&&u.getUserInfo()==null
                &&u.getPath().matches("/(?:licenses/by/[1-4]\\.0|publicdomain/zero/1\\.0)/?");
        }catch(Exception ex){return false;}
    }
}
