package io.github.seancheung.airplayer.service;

/** GPL-3.0-or-later. Narrow versioned local companion contract. No receiver data, URLs, PINs or peer IDs. */
public final class ControlProtocol {
    public static final String TV_PACKAGE="dev.hck.tv";
    public static final String PACKAGE="dev.hck.airplay";
    public static final String PERMISSION="dev.hck.airplay.permission.CONTROL";
    public static final String AUTHORITY="dev.hck.airplay.control.v1";
    public static final String OPEN="dev.hck.airplay.action.OPEN";
    public static final String OWNER_SHA256="283e593b81c7411c881c38ef08f328adb341f2d603dc5e9bf56d9863aa731537";
    public static final int VERSION=1;
    public static final int STOPPED=0, STARTING=1, LISTENING=2, PIN=3, MEDIA=4, ERROR=5, STOPPING=6;
    public static final int ACK_NONE=0, ACK_ALREADY_STOPPED=1, ACK_ACCEPTED=2, ACK_UNAVAILABLE=3;
    private ControlProtocol(){}
    public static boolean validRequest(String method,String arg,boolean hasExtras){
        return !hasExtras&&"1".equals(arg)&&("status".equals(method)||"stop".equals(method));
    }
    public static boolean validOpen(String action,boolean otherData){
        return OPEN.equals(action)&&!otherData;
    }
    public static boolean callerAllowed(String caller,int uid,int expectedUid,String[] uidPackages,String ownDigest,String callerDigest){
        return TV_PACKAGE.equals(caller)&&uid>=0&&uid==expectedUid&&uidPackages!=null&&uidPackages.length==1&&
            TV_PACKAGE.equals(uidPackages[0])&&OWNER_SHA256.equals(ownDigest)&&OWNER_SHA256.equals(callerDigest);
    }
    public static int state(int phase,boolean pin,boolean recentMedia){
        if(phase==LISTENING){if(pin)return PIN;if(recentMedia)return MEDIA;}
        if(phase==STOPPED||phase==STARTING||phase==LISTENING||phase==ERROR||phase==STOPPING)return phase;
        return ERROR;
    }
    public static int discovery(int state,int mask){
        return (state==LISTENING||state==PIN||state==MEDIA)&&(mask>=0&&mask<=3)?mask:0;
    }
    /** A queued stop may act only on the same service and generation. */
    public static boolean sameStop(Object captured,Object current,long generation,long currentGeneration){
        return captured!=null&&captured==current&&generation==currentGeneration;
    }
}
