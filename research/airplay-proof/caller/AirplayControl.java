package dev.hck.tv;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;

/** SPDX-License-Identifier: GPL-2.0-only. Independent TV-side narrow IPC adapter. No receiver startup, install, discovery or networking. */
public final class AirplayControl {
    static final String TV="dev.hck.tv", PACKAGE="dev.hck.airplay", PERMISSION="dev.hck.airplay.permission.CONTROL",
        AUTHORITY="dev.hck.airplay.control.v1", ACTION="dev.hck.airplay.action.OPEN",
        OWNER_SHA256="283e593b81c7411c881c38ef08f328adb341f2d603dc5e9bf56d9863aa731537";
    private static final ComponentName OPEN=new ComponentName(PACKAGE,"io.github.seancheung.airplayer.MainActivity");
    private static final Uri URI=Uri.parse("content://"+AUTHORITY);
    public static final int STOPPED=0,STARTING=1,LISTENING=2,PIN=3,MEDIA=4,ERROR=5,STOPPING=6;
    public enum Availability { READY, MISSING, UNTRUSTED, UNAVAILABLE, INVALID }
    public static final class Result {
        public final Availability availability;
        public final int state,discovery,ack;
        private Result(Availability a,int state,int discovery,int ack) {
            this.availability=a;this.state=state;this.discovery=discovery;this.ack=ack;
        }
    }
    private AirplayControl(){}
    private static Result failure(Availability a){return new Result(a,-1,0,0);}
    @SuppressWarnings("deprecation")
    private static boolean owner(PackageManager pm,String pkg)throws Exception{
        PackageInfo p=pm.getPackageInfo(pkg,Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES);
        Signature[] s=Build.VERSION.SDK_INT>=28?(p.signingInfo==null?null:p.signingInfo.getApkContentsSigners()):p.signatures;
        if(s==null||s.length!=1)return false;
        byte[] d=MessageDigest.getInstance("SHA-256").digest(s[0].toByteArray());
        StringBuilder hex=new StringBuilder(64);
        for(byte b:d)hex.append(String.format(Locale.ROOT,"%02x",b&255));
        return OWNER_SHA256.equals(hex.toString());
    }
    public static Availability check(Context context) {
        try {
            if(context==null||!TV.equals(context.getPackageName()))return Availability.UNTRUSTED;
            PackageManager pm=context.getPackageManager();
            String[] packages=pm.getPackagesForUid(android.os.Process.myUid());
            if(packages==null||packages.length!=1||!TV.equals(packages[0])||!owner(pm,TV))return Availability.UNTRUSTED;
            // Distinguish not installed from incompatible metadata.
            try {pm.getApplicationInfo(PACKAGE,0);}catch(PackageManager.NameNotFoundException missing){return Availability.MISSING;}
            if(!owner(pm,PACKAGE))return Availability.UNTRUSTED;
            PermissionInfo perm=pm.getPermissionInfo(PERMISSION,0);
            if(!PACKAGE.equals(perm.packageName)||(perm.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE)!=PermissionInfo.PROTECTION_SIGNATURE
                ||pm.checkPermission(PERMISSION,TV)!=PackageManager.PERMISSION_GRANTED)return Availability.UNTRUSTED;
            ProviderInfo p=pm.resolveContentProvider(AUTHORITY,0);
            ActivityInfo a=pm.getActivityInfo(OPEN,0);
            if(p==null||!PACKAGE.equals(p.packageName)||!AUTHORITY.equals(p.authority)||!p.exported||!p.enabled
                ||!PERMISSION.equals(p.readPermission)||!PERMISSION.equals(p.writePermission)
                ||!PACKAGE.equals(a.packageName)||!a.exported||!a.enabled||!PERMISSION.equals(a.permission))
                return Availability.INVALID;
            return Availability.READY;
        }catch(Exception denied){return Availability.UNAVAILABLE;}
    }
    /** Call from worker, never the UI thread; do not poll or queue delayed stop retries. */
    public static Result status(Context context){return call(context,false);}
    public static Result stop(Context context){return call(context,true);}
    private static Result call(Context context,boolean stop) {
        if(Looper.myLooper()==Looper.getMainLooper())return failure(Availability.UNAVAILABLE);
        Availability verified=check(context);
        if(verified!=Availability.READY)return failure(verified);
        try {
            // A stable provider scoped by the authority; separately verified owner+permission.
            // Recheck after acquiring before IPC; provider also verifies both packages on each request.
            try(android.content.ContentProviderClient client=context.getContentResolver().acquireUnstableContentProviderClient(URI)){
                if(client==null||check(context)!=Availability.READY)return failure(Availability.UNAVAILABLE);
                return decode(client.call(stop?"stop":"status","1",null),stop);
            }
        }catch(Exception denied){return failure(Availability.UNAVAILABLE);}
    }
    @SuppressWarnings("deprecation")
    static Result decode(Bundle b,boolean stop){
        if(b==null)return failure(Availability.INVALID);
        try {
            if(!b.keySet().equals(new HashSet<>(Arrays.asList("v","state","discovery","ack"))))return failure(Availability.INVALID);
            for(String k:b.keySet())if(!(b.get(k) instanceof Integer))return failure(Availability.INVALID);
            int state=b.getInt("state"),discovery=b.getInt("discovery"),ack=b.getInt("ack");
            if(b.getInt("v")!=1||state<0||state>6||discovery<0||discovery>3||ack<0||ack>3||
                ((state!=LISTENING&&state!=PIN&&state!=MEDIA)&&discovery!=0)||
                (!stop&&ack!=0)||(stop&&ack==0))return failure(Availability.INVALID);
            return new Result(Availability.READY,state,discovery,ack);
        }catch(RuntimeException malformed){return failure(Availability.INVALID);}
    }
    /** Visible UI action only; Activity result means returned, not successful AirPlay or rendered media. */
    public static Availability open(Activity activity,int requestCode){
        if(activity==null||activity.isFinishing()||activity.isDestroyed()||Looper.myLooper()!=Looper.getMainLooper())
            return Availability.UNAVAILABLE;
        Availability a=check(activity);
        if(a!=Availability.READY)return a;
        try {
            activity.startActivityForResult(new Intent(ACTION).setComponent(OPEN),requestCode);
            return Availability.READY;
        }catch(RuntimeException denied){return Availability.UNAVAILABLE;}
    }
}
