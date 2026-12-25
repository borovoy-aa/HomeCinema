package io.github.seancheung.airplayer.service;

import android.app.Activity;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import java.security.MessageDigest;
import java.util.Locale;

/** GPL-3.0-or-later. Cross-process management only. Does not bind/start the receiver or launch UI. */
public final class CompanionControl extends ContentProvider {
    @Override public boolean onCreate(){return true;}
    @SuppressWarnings("deprecation")
    private static String signer(PackageManager pm,String pkg)throws Exception{
        PackageInfo info=pm.getPackageInfo(pkg,Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES);
        Signature[] signatures=Build.VERSION.SDK_INT>=28?(info.signingInfo==null?null:info.signingInfo.getApkContentsSigners()):info.signatures;
        if(signatures==null||signatures.length!=1)return "";
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray());
        StringBuilder hex=new StringBuilder(64);
        for(byte b:digest)hex.append(String.format(Locale.ROOT,"%02x",b&255));
        return hex.toString();
    }
    private static boolean verified(Context c,String caller,int uid){
        try{
            if(c==null||!ControlProtocol.PACKAGE.equals(c.getPackageName())||!ControlProtocol.TV_PACKAGE.equals(caller))return false;
            PackageManager pm=c.getPackageManager();
            int expected=pm.getApplicationInfo(ControlProtocol.TV_PACKAGE,0).uid;
            return ControlProtocol.callerAllowed(caller,uid,expected,pm.getPackagesForUid(uid),
                signer(pm,c.getPackageName()),signer(pm,ControlProtocol.TV_PACKAGE));
        }catch(Exception denied){return false;}
    }
    /** Android supplies the verified startActivityForResult caller; no implicit or self-launch. */
    public static boolean allowOpen(Activity activity){
        try{
            Intent i=activity.getIntent();
            int grants=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
            if(i==null||!ControlProtocol.validOpen(i.getAction(),i.getData()!=null||i.getClipData()!=null||
                i.getSelector()!=null||i.getExtras()!=null||(i.getFlags()&grants)!=0||i.getCategories()!=null))return false;
            String caller=activity.getCallingPackage();
            if(!ControlProtocol.TV_PACKAGE.equals(caller))return false;
            return verified(activity,caller,activity.getPackageManager().getApplicationInfo(caller,0).uid);
        }catch(Exception denied){return false;}
    }
    @Override public Bundle call(String method,String arg,Bundle extras){
        Context context=getContext();
        if(context==null)throw new SecurityException("Companion unavailable");
        // Provider.call is not a row read/write: explicitly enforce the signature permission
        // and exact current owner certificate on BOTH ends, independently of manifest rules.
        context.enforceCallingPermission(ControlProtocol.PERMISSION,"Companion control");
        if(!verified(context,getCallingPackage(),Binder.getCallingUid()))throw new SecurityException("Companion caller");
        if(!ControlProtocol.validRequest(method,arg,extras!=null))throw new IllegalArgumentException("Companion request");
        int ack="stop".equals(method)?AirPlayService.managementStop():ControlProtocol.ACK_NONE;
        int[] snapshot=AirPlayService.managementSnapshot();
        Bundle result=new Bundle();
        result.putInt("v",ControlProtocol.VERSION);
        result.putInt("state",snapshot[0]);
        result.putInt("discovery",snapshot[1]);
        result.putInt("ack",ack);
        return result;
    }
    @Override public Cursor query(Uri uri,String[] p,String s,String[] a,String order){throw new UnsupportedOperationException();}
    @Override public String getType(Uri uri){return null;}
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues values,String s,String[] a){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String s,String[] a){throw new UnsupportedOperationException();}
}
