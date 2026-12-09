package io.github.kurofunways.lyrics;
import android.net.Uri;
import java.util.*;
/** Main-thread-only handoff. No large list in Intent extras. */
final class PlaybackSession {
    interface Owner { void delete(String entry); Uri document(); }
    private static final Map<String,PlaybackSession> sessions=new HashMap<>();
    final ClipSequence sequence;
    final Owner owner;
    private PlaybackSession(List<String> entries,String current,Owner owner){sequence=new ClipSequence(entries,current);this.owner=owner;}
    static String open(List<String> entries,String current,Owner owner){
        String id=UUID.randomUUID().toString();sessions.put(id,new PlaybackSession(entries,current,owner));return id;
    }
    static PlaybackSession get(String id){return sessions.get(id);}
    static void close(String id){if(id!=null)sessions.remove(id);}
}
