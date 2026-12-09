package io.github.kurofunways.lyrics;
import java.util.Arrays;
public class FrameQualityTest{
    public static void main(String[] args){
        int[] pixels=new int[144];
        Arrays.fill(pixels,0xff000000);
        if(FrameQuality.accept(pixels)) throw new AssertionError("black");
        Arrays.fill(pixels,0xff101010);
        if(FrameQuality.accept(pixels)) throw new AssertionError("near black");
        Arrays.fill(pixels,0xffffffff);
        if(FrameQuality.accept(pixels)) throw new AssertionError("flat white");
        Arrays.fill(pixels,0xff101010);
        for(int i=0;i<12;i++) pixels[i]=0xff604020;
        if(!FrameQuality.accept(pixels)) throw new AssertionError("dark scene with visible detail");
        for(int i=0;i<144;i++) pixels[i]=i%2==0?0xff802040:0xfff0a050;
        if(!FrameQuality.accept(pixels)) throw new AssertionError("color scene");
        System.out.println("5 frame quality checks passed");
    }
}
