package io.github.kurofunways.lyrics;

import java.util.ArrayList;

/** Immutable timestamp lookup shared by the rendered overlay and unit tests. */
final class RenderTimeline {
    private final long[] timesUs;
    private final String[] words;
    RenderTimeline(String text,long durationMs){
        String validated=LyricTiming.export(text,durationMs);
        ArrayList<Long> starts=new ArrayList<>();ArrayList<String> verses=new ArrayList<>();
        long previous=-1;
        for(String row:validated.split("\n",-1)){
            if(row.isEmpty())continue;
            long time=LyricTiming.time(row)*1000;
            if(time<=previous)throw new IllegalArgumentException("Marcações coincidentes.");
            starts.add(time);verses.add(LyricTiming.lyric(row));previous=time;
        }
        timesUs=new long[starts.size()];words=verses.toArray(new String[0]);
        for(int i=0;i<timesUs.length;i++)timesUs[i]=starts.get(i);
    }
    long[] startsMs(){
        long[] result=new long[timesUs.length];
        for(int i=0;i<result.length;i++)result[i]=timesUs[i]/1000;
        return result;
    }
    long nearestMs(long ms){
        int i=java.util.Arrays.binarySearch(timesUs,ms*1000);
        if(i>=0)return ms;
        i=-i-1;
        if(i==0)return timesUs[0]/1000;
        if(i==timesUs.length||ms*1000-timesUs[i-1]<timesUs[i]-ms*1000)i--;
        return timesUs[i]/1000;
    }
    String at(long presentationTimeUs){
        int lo=0,hi=timesUs.length;
        while(lo<hi){int mid=(lo+hi)>>>1;if(timesUs[mid]<=presentationTimeUs)lo=mid+1;else hi=mid;}
        return lo==0?"":words[lo-1];
    }
}
