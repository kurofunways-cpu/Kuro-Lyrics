package io.github.kurofunways.lyrics;

import java.util.Locale;
import java.util.zip.ZipEntry;

/** Both platforms use the same file types and per-entry bound. */
final class MediaEntry {
    static final long LIMIT=128L*1024*1024;
    static int kind(ZipEntry e){
        if(e.isDirectory())return 0;
        String s=e.getName().toLowerCase(Locale.ROOT),n=s.substring(s.lastIndexOf('/')+1);
        if(n.startsWith(".") || s.startsWith("__macosx/"))return 0;
        if(n.matches(".*\\.(jpg|jpeg|png|webp)$"))return 1;
        if(n.matches(".*\\.(mp4|m4v|mkv|mov|webm|avi|3gp|ts|mpeg|mpg)$"))return 2;
        return 0;
    }
}
