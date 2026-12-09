package io.github.kurofunways.lyrics;
import java.util.*;
public class ZipScannerTest {
    static ZipScanner.Entry e(String id,String name,boolean dir){return new ZipScanner.Entry(id,name,dir);}
    public static void main(String[] args) throws Exception {
        Map<String,List<ZipScanner.Entry>> tree = new HashMap<>();
        tree.put("root",Arrays.asList(e("a","Z.ZIP",false),e("s","anime",true),e("x","video.mp4",false),e("b","a.zip",false),e("bad","privada",true)));
        tree.put("s",Arrays.asList(e("c","ep.zip",false),e("root","cycle",true),e("d","not.zip",true)));
        tree.put("d",Collections.emptyList());
        ZipScanner.Result result=ZipScanner.scan("root",id->{if(!tree.containsKey(id))throw new SecurityException();return tree.get(id);});
        if(!result.archives.equals(Arrays.asList("a.zip","anime/ep.zip","Z.ZIP")))throw new AssertionError(result.archives);
        if(result.inaccessible!=1)throw new AssertionError("partial failure");
        if(!ZipScanner.scan("empty",id->Collections.emptyList()).archives.isEmpty())throw new AssertionError("empty");
        try { ZipScanner.scan("denied",id->{throw new SecurityException();}); throw new AssertionError("root failure"); } catch(SecurityException expected){}
        Thread.currentThread().interrupt();
        try {ZipScanner.scan("root",id->tree.get(id));throw new AssertionError("cancel");}catch(InterruptedException expected){Thread.interrupted();}
        System.out.println("5 checks passed: recursive ZIP scan, inaccessible subfolder, empty, root denied, cancellation");
    }
}
