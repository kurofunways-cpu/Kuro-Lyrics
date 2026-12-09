package io.github.kurofunways.lyrics;

/** Reject blank/near-black and flat frames without rejecting all dark scenes. */
final class FrameQuality {
    static boolean accept(int[] pixels){
        if(pixels.length==0) return false;
        int bright=0, min=255,max=0;
        for(int p:pixels){
            int a=p>>>24;
            int v=Math.max((p>>16)&255,Math.max((p>>8)&255,p&255))*a/255;
            if(v>=32) bright++;
            min=Math.min(min,v); max=Math.max(max,v);
        }
        return bright*100>=pixels.length*5 && max-min>=12;
    }
}
