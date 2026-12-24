package dev.hck.tv;

import org.json.*;
import java.util.Iterator;

/** Compare effective configuration only on revision changes, ignoring top-level rev. */
public final class ProfileContent {
    private ProfileContent(){}
    public static boolean same(JSONObject a,JSONObject b){
        return a!=null&&b!=null&&object(a,b,true);
    }
    private static boolean object(JSONObject a,JSONObject b,boolean ignoreRev){
        for(Iterator<String> keys=a.keys();keys.hasNext();){
            String key=keys.next();
            if(ignoreRev&&"rev".equals(key))continue;
            if(!b.has(key)||!value(a.opt(key),b.opt(key)))return false;
        }
        for(Iterator<String> keys=b.keys();keys.hasNext();){
            String key=keys.next();
            if(ignoreRev&&"rev".equals(key))continue;
            if(!a.has(key))return false;
        }
        return true;
    }
    private static boolean value(Object a,Object b){
        if(a==b)return true;
        if(a instanceof JSONObject&&b instanceof JSONObject)return object((JSONObject)a,(JSONObject)b,false);
        if(a instanceof JSONArray&&b instanceof JSONArray){
            JSONArray x=(JSONArray)a,y=(JSONArray)b;
            if(x.length()!=y.length())return false;
            for(int i=0;i<x.length();i++)if(!value(x.opt(i),y.opt(i)))return false;
            return true;
        }
        return a!=null&&a.equals(b);
    }
}
