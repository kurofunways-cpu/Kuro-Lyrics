package io.github.kurofunways.lyrics;
public final class YouTubeLinkTest {
 public static void main(String[] args){
  if(!"HbIC6c3p3Qo".equals(YouTubeLink.known("https://www.letras.mus.br/pequeno-cidadao/1470907/")))throw new AssertionError("example");
  for(String link:new String[]{"https://youtu.be/HbIC6c3p3Qo","https://www.youtube.com/watch?v=HbIC6c3p3Qo&feature=share","https://m.youtube.com/embed/HbIC6c3p3Qo"})
    if(!"HbIC6c3p3Qo".equals(YouTubeLink.parse(link)))throw new AssertionError(link);
  for(String link:new String[]{"https://youtube.com.evil.test/watch?v=HbIC6c3p3Qo","https://youtu.be/bad","http://youtu.be/HbIC6c3p3Qo"})
    try{YouTubeLink.parse(link);throw new AssertionError(link);}catch(IllegalArgumentException expected){}
  System.out.println("7 YouTube link checks passed");
 }
}
