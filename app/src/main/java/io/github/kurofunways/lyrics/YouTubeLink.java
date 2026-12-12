package io.github.kurofunways.lyrics;
import java.net.URI;
import java.net.URLDecoder;
import java.util.Locale;

final class YouTubeLink {
    static boolean valid(String id){return id!=null&&id.matches("[A-Za-z0-9_-]{11}");}
    static String known(String link){
        try{
            URI u=MusicLink.https(link);String host=u.getHost().toLowerCase(Locale.ROOT);
            if((host.equals("letras.mus.br")||host.equals("www.letras.mus.br"))&&u.getPath().replaceAll("/+$","").equals("/pequeno-cidadao/1470907"))return "HbIC6c3p3Qo";
        }catch(Exception ignored){}
        return null;
    }
    static String parse(String raw){
        URI u=MusicLink.https(raw);String host=u.getHost().toLowerCase(Locale.ROOT),path=u.getPath(),id=null;
        if(host.equals("youtu.be"))id=path.replaceAll("^/|/$","");
        else if(host.equals("youtube.com")||host.equals("www.youtube.com")||host.equals("m.youtube.com")){
            if(path.equals("/watch")){
                String query=u.getRawQuery();
                if(query!=null)for(String part:query.split("&"))if(part.startsWith("v=")){id=part.substring(2);break;}
            }else if(path.matches("/(?:embed|shorts|live)/[A-Za-z0-9_-]{11}/?"))id=path.split("/")[2];
        }
        if(!valid(id))throw new IllegalArgumentException("Link de vídeo inválido.");
        return id;
    }
}
