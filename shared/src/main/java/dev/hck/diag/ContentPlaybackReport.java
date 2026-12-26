package dev.hck.diag;

/** Fixed, numeric evidence from the instrumented built-in player. It is not
 * independent proof of a provider's video or a physical display. */
public final class ContentPlaybackReport {
    private ContentPlaybackReport(){}
    public static boolean route(int engine,int format){return engine==1&&format==1||engine==2&&format==2;}
    public static boolean result(int format,int outcome,int mask,int frames,int width,int height,int failure,int http,int elapsed){
        if(format<1||format>2||outcome<1||outcome>5||mask<0||mask>15||elapsed<0||elapsed>35000)return false;
        if(format==1&&(mask&7)!=0)return false;
        if(outcome<=2)return (mask&8)!=0&&(format==1||(mask&4)!=0)&&frames>=2&&frames<=10000&&
            width>0&&width<=16384&&height>0&&height<=16384&&failure==0&&http==0;
        if(frames!=0||width!=0||height!=0)return false;
        if(outcome==3)return failure>=1&&failure<=12&&(http==0||http>=100&&http<=599);
        return failure==0&&http==0;
    }
}
