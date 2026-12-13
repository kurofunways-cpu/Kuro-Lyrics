package io.github.kurofunways.lyrics;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

final class MusicImport {
    private static final long MAX_AUDIO=100L*1024*1024;
    static final class Result{
        final String page,name,words,message;final File file;final AutoTiming timing;final String videoId;
        Result(String page,String name,String words,String message,File file,AutoTiming timing){this(page,name,words,message,file,timing,null);}
        Result(String page,String name,String words,String message,File file,AutoTiming timing,String videoId){this.page=page;this.name=name;this.words=words;this.message=message;this.file=file;this.timing=timing;this.videoId=videoId;}
    }
    private static String enc(String s)throws Exception{return URLEncoder.encode(s,"UTF-8");}
    private static HttpURLConnection connect(String address)throws Exception{
        URL url=MusicLink.https(address).toURL();
        for(int i=0;i<5;i++){
            HttpURLConnection c=(HttpURLConnection)url.openConnection();
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(12000);c.setReadTimeout(18000);
            c.setRequestProperty("User-Agent","KuroLyrics (local music import)");
            int code=c.getResponseCode();
            if(code>=300&&code<400){String next=c.getHeaderField("Location");c.disconnect();if(next==null)throw new IOException("Redirecionamento inválido.");url=MusicLink.https(new URL(url,next).toString()).toURL();continue;}
            if(code!=200){c.disconnect();throw new IOException("Servidor retornou HTTP "+code);}
            return c;
        }throw new IOException("Redirecionamentos demais.");
    }
    private static String json(String url)throws Exception{
        HttpURLConnection c=connect(url);
        try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            ClipCopy.copy(in,out,4*1024*1024);return out.toString("UTF-8");
        }finally{c.disconnect();}
    }
    private static LyricChoice words(MusicLink m,AutoTiming timing)throws Exception{
        JSONArray list=new JSONArray(json("https://lrclib.net/api/search?track_name="+enc(m.title)+"&artist_name="+enc(m.artist)));
        LyricChoice candidate=new LyricChoice();
        for(int i=0;i<list.length();i++){
            JSONObject row=list.getJSONObject(i);
            if(!MusicLink.same(row.optString("trackName"),m.title)||!MusicLink.same(row.optString("artistName"),m.artist)||row.optBoolean("instrumental")||row.isNull("plainLyrics"))continue;
            String value=row.optString("plainLyrics","").trim();
            if(value.isEmpty()||value.length()>90000)continue;
            String synced=row.isNull("syncedLyrics")?"":row.optString("syncedLyrics","");
            candidate.add(value,!synced.trim().isEmpty());
            timing.add(value,synced,row.optDouble("duration",0));
        }return candidate;
    }
    private static JSONObject audio(MusicLink m,String key)throws Exception{
        JSONObject response=new JSONObject(json("https://api.jamendo.com/v3.0/tracks/?client_id="+enc(key)+"&format=json&limit=50&namesearch="+enc(m.title)+"&audioformat=mp32"));
        JSONObject headers=response.optJSONObject("headers");
        if(headers==null||!"success".equals(headers.optString("status")))throw new IOException("Jamendo não autorizou a busca.");
        JSONArray list=response.getJSONArray("results");JSONObject found=null;
        for(int i=0;i<list.length();i++){
            JSONObject r=list.getJSONObject(i);
            if(!MusicLink.same(r.optString("name"),m.title)||!MusicLink.same(r.optString("artist_name"),m.artist)||!r.optBoolean("audiodownload_allowed")||!MusicLink.allowedLicense(r.optString("license_ccurl"))||r.optString("audiodownload").isEmpty())continue;
            if(found!=null)throw new IOException("Mais de uma gravação compatível; use um link direto autorizado.");
            found=r;
        }return found;
    }
    /** Keyless discovery. Import only an unambiguous original recording with declared CC0. */
    private static String archive(MusicLink m)throws Exception{
        String q="mediatype:audio AND title:\""+m.title.replace("\""," ")+"\" AND creator:\""+m.artist.replace("\""," ")+"\"";
        JSONObject search=new JSONObject(json("https://archive.org/advancedsearch.php?q="+enc(q)+"&fl%5B%5D=identifier&rows=10&page=1&output=json"));
        JSONObject response=search.getJSONObject("response");JSONArray docs=response.getJSONArray("docs");
        if(response.optInt("numFound",docs.length())>10)throw new IOException("Resultados demais; gravação não identificada.");
        String match=null;
        for(int i=0;i<docs.length();i++){
            String id=docs.getJSONObject(i).optString("identifier");
            if(!id.matches("[A-Za-z0-9._-]{1,160}"))continue;
            JSONObject item=new JSONObject(json("https://archive.org/metadata/"+id));
            JSONObject meta=item.optJSONObject("metadata");if(meta==null)continue;
            if(!OpenAudioMatch.item(m.title,m.artist,meta.optString("title"),meta.optString("creator"),meta.optString("licenseurl"),meta.optString("mediatype")))continue;
            if(meta.has("access-restricted-item")||meta.has("noindex"))continue;
            JSONArray files=item.optJSONArray("files");if(files==null)continue;
            String selected=null;
            for(int j=0;j<files.length();j++){
                JSONObject file=files.getJSONObject(j);String filename=file.optString("name");
                if(!OpenAudioMatch.file(m.title,filename,file.optString("title"),file.optString("source"),file.optString("private"),file.optLong("size",-1)))continue;
                if(selected!=null){selected=null;break;}
                selected=filename;
            }
            if(selected==null)continue;
            if(match!=null)throw new IOException("Mais de uma gravação CC0 exata encontrada.");
            match="https://archive.org/download/"+id+"/"+enc(selected).replace("+","%20");
        }
        return match;
    }
    private static File download(File dir,String address,String name)throws Exception{
        if(!dir.mkdirs()&&!dir.isDirectory())throw new IOException("Armazenamento indisponível.");
        if(dir.getUsableSpace()<MAX_AUDIO+16L*1024*1024)throw new IOException("Espaço insuficiente.");
        HttpURLConnection c=connect(address);File tmp=null;
        try{
            String type=c.getContentType();type=type==null?"":type.split(";")[0].trim().toLowerCase(java.util.Locale.ROOT);
            if(!type.startsWith("audio/")&&!type.equals("application/octet-stream")&&!type.equals("video/mp4"))throw new IOException("O link não retornou um arquivo de áudio.");
            long expected=c.getContentLengthLong();if(expected>MAX_AUDIO)throw new IOException("Áudio acima de 100 MB.");
            String ext=type.contains("wav")?".wav":type.contains("flac")?".flac":type.contains("ogg")?".ogg":type.contains("mp4")?".m4a":".mp3";
            String base=name.replaceAll("[^\\p{L}\\p{N} _-]","").trim();if(base.length()>60)base=base.substring(0,60);if(base.length()<3)base="musica";
            tmp=File.createTempFile(base+"-",ext,dir);
            try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(tmp)){
                long n=ClipCopy.copy(in,out,MAX_AUDIO);
                if(n==0||(expected>=0&&expected!=n))throw new IOException("Áudio incompleto.");
            }
            File done=tmp;tmp=null;return done;
        }finally{c.disconnect();if(tmp!=null)tmp.delete();}
    }
    interface Download { File audio(File dir,String id)throws Exception; }
    static String message(Throwable t){
        String s=t.getMessage();
        if(s==null)return t.getClass().getSimpleName();
        s=s.replaceAll("https?://\\S+","[URL]").replaceAll("[\r\n]+"," ");
        return s.length()>240?s.substring(0,240):s;
    }
    static Result fetch(File dir,String link,String title,String artist,String direct,String key,String videoId,Download download)throws Exception{
        MusicLink m=MusicLink.parse(link,title,artist);String name=m.title+" — "+m.artist;
        String lyrics=null,lyricStatus;AutoTiming timing=new AutoTiming();
        try{LyricChoice choice=words(m,timing);lyrics=choice.best();lyricStatus=lyrics==null?"Letra não encontrada na LRCLIB.":choice.variants()>1?"Letra encontrada: selecionada automaticamente entre "+choice.variants()+" versões. Confira antes de marcar.":"Letra encontrada na LRCLIB.";}catch(Exception e){lyricStatus="Busca da letra indisponível: "+e.getMessage();}
        String address=direct.trim(),audioStatus="",license="";
        if(address.isEmpty()&&!key.trim().isEmpty()){
            try{JSONObject track=audio(m,key.trim());if(track!=null){address=track.getString("audiodownload");license=" Licença: "+track.optString("license_ccurl")+".";}else audioStatus="Nenhuma gravação exata com download permitido e licença compatível na Jamendo.";}
            catch(Exception e){audioStatus="Busca de áudio indisponível: "+e.getMessage();}
        }
        if(address.isEmpty()&&YouTubeLink.valid(videoId)){
            try{File local=download.audio(dir,videoId);return new Result(m.page,name,lyrics,"Áudio importado. "+lyricStatus,local,timing,videoId);}catch(InterruptedException ex){throw ex;}catch(Exception|LinkageError e){audioStatus+=" Download indisponível: "+message(e);}
        }
        if(address.isEmpty()){
            try{address=archive(m);if(address==null){address="";audioStatus+=" Nenhuma gravação CC0 exata encontrada no Internet Archive.";}else license=" Fonte: Internet Archive, CC0.";}catch(Exception e){address="";audioStatus+=" Busca no Internet Archive indisponível: "+e.getMessage();}
        }
        if(address.isEmpty())audioStatus+=" Não foi possível obter um arquivo de áudio. A sincronização online continua disponível.";
        if(address.isEmpty())return new Result(m.page,name,lyrics,lyricStatus+"\n"+audioStatus,null,timing);
        try{File file=download(dir,address,name);return new Result(m.page,name,lyrics,"Áudio importado. "+lyricStatus+license,file,timing);}
        catch(Exception e){return new Result(m.page,name,lyrics,lyricStatus+"\nÁudio não importado: "+e.getMessage(),null,timing);}
    }
}
