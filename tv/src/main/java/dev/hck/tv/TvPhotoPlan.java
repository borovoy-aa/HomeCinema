package dev.hck.tv;

/** Decode to the actual visible UI, not encoded photo dimensions.
 * Preserve the former max pixel budget as a hard ceiling, never upscale. */
final class TvPhotoPlan {
    static final long MAX_PIXELS=2304000L;
    final int width,height,sample;
    private TvPhotoPlan(int w,int h,int sample){width=w;height=h;this.sample=sample;}
    static TvPhotoPlan fit(int sourceW,int sourceH,int viewportW,int viewportH){
        if(sourceW<=0||sourceH<=0||sourceW>32768||sourceH>32768)throw new IllegalArgumentException("Image bounds");
        if(viewportW<=0||viewportH<=0){viewportW=1920;viewportH=1080;}
        double scale=Math.min(1d,Math.min(viewportW/(double)sourceW,viewportH/(double)sourceH));
        scale=Math.min(scale,Math.sqrt(MAX_PIXELS/((double)sourceW*sourceH)));
        int w=Math.max(1,(int)Math.floor(sourceW*scale)),h=Math.max(1,(int)Math.floor(sourceH*scale));
        // BitmapFactory legacy decoder uses powers of two and can round
        // dimensions up. Prefer full UI resolution when within the old cap.
        int sample=1;
        while(sample<65536){
            int dw=ceil(sourceW,sample),dh=ceil(sourceH,sample);
            if((long)dw*dh>MAX_PIXELS){sample*=2;continue;}
            int next=sample*2;
            if(next<=65536&&(ceil(sourceW,next)<dw||ceil(sourceH,next)<dh)&&ceil(sourceW,next)>=w&&ceil(sourceH,next)>=h){sample=next;continue;}
            break;
        }
        return new TvPhotoPlan(w,h,sample);
    }
    private static int ceil(int size,int divisor){return (size+divisor-1)/divisor;}
}
