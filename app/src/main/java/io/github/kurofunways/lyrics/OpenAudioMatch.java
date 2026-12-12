package io.github.kurofunways.lyrics;
import java.net.URI;
import java.util.Locale;
final class OpenAudioMatch {
    private static boolean cc0(String value){
        try{
            URI u=URI.create(value.trim());
            return ("https".equals(u.getScheme())||"http".equals(u.getScheme()))&&"creativecommons.org".equalsIgnoreCase(u.getHost())&&u.getUserInfo()==null&&u.getPath().matches("/publicdomain/zero/1\\.0/?");
        }catch(Exception e){return false;}
    }
    static boolean item(String wanted,String artist,String title,String creator,String license,String media){
        return "audio".equals(media)&&cc0(license)&&MusicLink.same(wanted,title)&&MusicLink.same(artist,creator);
    }
    static boolean file(String wanted,String name,String title,String source,String restricted,long size){
        if(!"original".equals(source)||"true".equalsIgnoreCase(restricted)||"1".equals(restricted)||size<=0||size>100L*1024*1024)return false;
        if(name.contains("/")||name.contains("\\")||name.contains(".."))return false;
        if(!name.toLowerCase(Locale.ROOT).matches(".+\\.(mp3|m4a|aac|ogg|opus|flac|wav)"))return false;
        String stem=name.substring(0,name.lastIndexOf('.'));
        return MusicLink.same(wanted,title.isEmpty()?stem:title);
    }
}
