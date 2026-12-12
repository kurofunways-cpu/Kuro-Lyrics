package io.github.kurofunways.lyrics;
public final class MusicLinkTest {
 public static void main(String[] args){
  MusicLink m=MusicLink.parse("https://www.letras.mus.br/pequeno-cidadao/1470907/","","");
  if(!m.title.equals("O Sol e a Lua")||!MusicLink.same(m.artist,"Pequeno Cidadao"))throw new AssertionError("example");
  if(!MusicLink.parse("https://letras.mus.br/artista/minha-musica/","","").title.equals("minha musica"))throw new AssertionError("slug");
  try{MusicLink.parse("https://letras.mus.br.evil.test/a/b","","");throw new AssertionError("host");}catch(IllegalArgumentException expected){}
  try{MusicLink.parse("https://letras.mus.br/a/123/","","");throw new AssertionError("unknown numeric");}catch(IllegalArgumentException expected){}
  if(!MusicLink.allowedLicense("https://creativecommons.org/licenses/by/4.0/")||MusicLink.allowedLicense("https://creativecommons.org/licenses/by-nd/4.0/"))throw new AssertionError("license");
  System.out.println("5 link import checks passed");
 }
}
