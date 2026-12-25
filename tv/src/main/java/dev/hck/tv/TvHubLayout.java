package dev.hck.tv;

/** Geometry for a 10-foot UI. All values are logical dp, before user font scaling. */
final class TvHubLayout {
    private final int width,height;
    final float scale;
    TvHubLayout(int widthDp,int heightDp) {
        width=Math.max(320,widthDp);
        height=Math.max(240,heightDp);
        scale=Math.max(.76f,Math.min(1.65f,Math.min(width/960f,height/540f)));
    }
    float unit(float value){return value*scale;}
    int sidePadding() {
        int safe=Math.max(24,Math.round(width*.055f));
        int available=Math.max(1,width-safe*2);
        int column=Math.min(available,Math.round(unit(900)));
        return Math.max(safe,(width-column)/2);
    }
    int verticalPadding(){return Math.max(18,Math.round(Math.min(unit(30),height*.065f)));}
}
