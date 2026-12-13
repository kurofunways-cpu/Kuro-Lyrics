package io.github.kurofunways.lyrics;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.json.*;

/** Browser-hosted official player. Only playback state crosses the loopback connection. */
final class Online implements AutoCloseable {
    private final HttpServer server;
    private final AtomicReference<String> command=new AtomicReference<>("");
    private final String origin,path;
    final String id;
    volatile long position,duration;
    volatile boolean playing;
    volatile int error;
    Online(String id)throws Exception{
        if(!YouTubeLink.valid(id))throw new IOException("Link do YouTube inválido.");
        this.id=id;
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        origin="http://127.0.0.1:"+server.getAddress().getPort();
        path="/"+UUID.randomUUID();
        server.createContext(path,this::serve);
        server.start();
    }
    URI url(){return URI.create(origin+path);}
    void toggle(){command.set(playing?"pause":"play");}
    void seek(long ms){command.set(Long.toString(Math.min(duration,Math.max(0,ms))));}
    private void serve(HttpExchange e)throws IOException{
        try(e){
            if(!url().getAuthority().equals(e.getRequestHeaders().getFirst("Host"))||!path.equals(e.getRequestURI().getPath())){
                e.sendResponseHeaders(404,-1);return;
            }
            byte[] body;
            if("GET".equals(e.getRequestMethod())){
                body=("""
                    <!doctype html><html lang="pt-BR"><meta charset="utf-8"><title>Kuro Lyrics · Player</title>
                    <meta name="referrer" content="strict-origin-when-cross-origin">
                    <style>body{background:#100d12;color:#fff;font:16px system-ui;margin:4vw}#player{width:100%;height:68vh}b{color:#ff5268}</style>
                    <h2>Kuro <b>Lyrics</b></h2><div id="player"></div><p id="msg">Inicie o vídeo e volte ao Kuro Lyrics para marcar os versos. Deixe esta aba aberta.</p>
                    <script>
                    let player,err=0;
                    function onYouTubeIframeAPIReady(){
                      player=new YT.Player('player',{videoId:'VIDEO_ID',playerVars:{origin:location.origin,controls:1},
                      events:{onReady:()=>tick(),onError:e=>{err=e.data;document.querySelector('#msg').textContent='O vídeo não permitiu reprodução. Use uma gravação local.';}}});
                    }
                    async function tick(){
                      try{
                        const response=await fetch(location.href,{method:'POST',headers:{'Content-Type':'application/json'},
                          body:JSON.stringify([player.getCurrentTime()||0,player.getDuration()||0,player.getPlayerState(),err])});
                        if(!response.ok)return;
                        const cmd=await response.text();
                        if(cmd==='play')player.playVideo();else if(cmd==='pause')player.pauseVideo();else if(cmd)player.seekTo(Number(cmd)/1000,true);
                        setTimeout(tick,120);
                      }catch{document.querySelector('#msg').textContent='Sessão encerrada. Pode fechar esta aba.';}
                    }
                    </script><script src="https://www.youtube.com/iframe_api"></script></html>
                    """).replace("VIDEO_ID",id).getBytes(StandardCharsets.UTF_8);
                e.getResponseHeaders().set("Content-Type","text/html; charset=UTF-8");
            }else if("POST".equals(e.getRequestMethod())&&origin.equals(e.getRequestHeaders().getFirst("Origin"))){
                try{
                    JSONArray a=new JSONArray(new String(e.getRequestBody().readNBytes(256),StandardCharsets.UTF_8));
                    long value=Math.round(a.getDouble(1)*1000);
                    if(value>0&&value<=Integer.MAX_VALUE){
                        duration=value;position=Math.max(0,Math.min(value,Math.round(a.getDouble(0)*1000)));playing=a.optInt(2)==1;
                    }
                    error=a.optInt(3);
                }catch(Exception ex){e.sendResponseHeaders(400,-1);return;}
                body=command.getAndSet("").getBytes(StandardCharsets.UTF_8);
            }else{e.sendResponseHeaders(403,-1);return;}
            e.getResponseHeaders().set("Cache-Control","no-store");
            e.sendResponseHeaders(200,body.length);e.getResponseBody().write(body);
        }
    }
    public void close(){server.stop(0);}
}
