package dev.hck.tv;

public final class TvPhotoPlanTest {
    private static void expected(int sw,int sh,int vw,int vh,int w,int h,int sample){
        TvPhotoPlan p=TvPhotoPlan.fit(sw,sh,vw,vh);
        assert p.width==w&&p.height==h&&p.sample==sample:sw+"x"+sh+" -> "+p.width+"x"+p.height+" sample "+p.sample;
        assert (long)p.width*p.height<=TvPhotoPlan.MAX_PIXELS;
    }
    public static void main(String[] args){
        expected(3840,2160,1280,720,1280,720,2);
        expected(3840,2160,1920,1080,1920,1080,2);
        expected(2160,3840,1280,720,405,720,4);
        expected(16,16,1920,1080,16,16,1);
        expected(1,1,1920,1080,1,1,1);
        expected(3840,2160,0,0,1920,1080,2);
        TvPhotoPlan high=TvPhotoPlan.fit(3840,2160,3840,2160);
        assert high.width>=1920&&high.height>=1080&&(long)high.width*high.height<=TvPhotoPlan.MAX_PIXELS;
        for(int w:new int[]{1,15,3839,7681,32768})for(int h:new int[]{1,15,2159,4096,32768}){
            TvPhotoPlan plan=TvPhotoPlan.fit(w,h,1280,720);
            assert plan.width>=1&&plan.height>=1&&plan.width<=w&&plan.height<=h;
            assert plan.width<=1280&&plan.height<=720;
            assert (long)((w+plan.sample-1)/plan.sample)*((h+plan.sample-1)/plan.sample)<=TvPhotoPlan.MAX_PIXELS;
        }
        try{TvPhotoPlan.fit(32769,4,1,1);throw new AssertionError();}catch(IllegalArgumentException expected){}
        long old=1920L*1080*4,now=1280L*720*4;
        System.out.printf(java.util.Locale.ROOT,"TV photo plan 4K source→720p: %.2f vs %.2f MiB standard ARGB8888 pixels (%.1f%% less); actual decoder allocation tested separately%n",old/1048576d,now/1048576d,(1-now/(double)old)*100);
    }
}
