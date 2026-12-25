package dev.hck.homecinema;

import java.util.*;
import org.json.JSONArray;

/** Read-only package diagnostics. Never infer application labels or user data sizes. */
final class TvAppInfo {
    static boolean containsPackage(String raw,String pkg){
        if(!TvToolbox.packageName(pkg))return false;
        for(String line:raw.split("\\R"))if(line.trim().equals("package:"+pkg))return true;
        return false;
    }
    static Map<String,Object> version(String raw){
        Map<String,Object> info=new LinkedHashMap<>();
        for(String line:raw.split("\\R")){
            line=line.trim();
            if(line.startsWith("versionCode=")){
                String code=line.substring(12).split("\\s+",2)[0];
                try{long n=Long.parseLong(code);if(n>0)info.putIfAbsent("versionCode",n);}catch(RuntimeException ignored){}
            }else if(line.startsWith("versionName=")){
                String name=line.substring(12).replaceAll("[\\p{Cntrl}]"," ").trim();
                if(!name.isEmpty()&&!"null".equals(name)&&name.length()<=100)info.putIfAbsent("versionName",name);
            }
        }
        return info;
    }
    static String launcher(String raw,String pkg){
        if(!TvToolbox.packageName(pkg))return "";
        String chosen="";
        for(String line:raw.split("\\R")){
            String value=line.trim();
            if(!value.startsWith(pkg+"/"))continue;
            String activity=value.substring(pkg.length()+1);
            if(activity.length()<=160&&activity.matches("[A-Za-z0-9_.$]+")&&!activity.equals(".")){
                if(!chosen.isEmpty()&&!chosen.equals(value))return "";
                chosen=value;
            }
        }
        return chosen;
    }
    static List<String> apkPaths(String raw){
        List<String> paths=new ArrayList<>();
        for(String line:raw.split("\\R")){
            line=line.trim();if(line.isEmpty())continue;
            if(!line.startsWith("package:"))return Collections.emptyList();
            String path=line.substring(8);
            if(path.length()>350||!path.matches("/data/app/[A-Za-z0-9_./=+~-]+[.]apk")||
                path.contains("/../")||path.contains("/./")||path.contains("//")||
                paths.contains(path)||paths.size()==16)return Collections.emptyList();
            paths.add(path);
        }
        return paths;
    }
    static long apkBytes(String raw,int expected){
        if(expected<1||expected>16)return -1;
        long sum=0;int rows=0;
        try{
            for(String line:raw.split("\\R")){
                String value=line.trim();if(value.isEmpty())continue;
                if(!value.matches("[0-9]+"))return -1;
                long n=Long.parseLong(value);if(n<=0)return -1;
                sum=Math.addExact(sum,n);rows++;
            }
            return rows==expected?sum:-1;
        }catch(RuntimeException ignored){return -1;}
    }
    // Android's diskstats service may expose cached, possibly old package stats.
    // Accept only an exact unique package and fully aligned numeric arrays.
    static Map<String,Object> cachedStorage(String raw,String pkg){
        Map<String,Object> result=new LinkedHashMap<>();
        Map<String,JSONArray> arrays=new HashMap<>();
        try{
            if(raw.length()>65536)return result;
            for(String line:raw.split("\\R")){
                int colon=line.indexOf(':');if(colon<0)continue;
                String title=line.substring(0,colon).trim();
                if(!Arrays.asList("Package Names","App Data Sizes","Cache Sizes").contains(title))continue;
                if(arrays.containsKey(title))return result;
                arrays.put(title,new JSONArray(line.substring(colon+1).trim()));
            }
            JSONArray names=arrays.get("Package Names"),data=arrays.get("App Data Sizes"),cache=arrays.get("Cache Sizes");
            if(names==null||data==null||cache==null||names.length()>4096||
                data.length()!=names.length()||cache.length()!=names.length())return result;
            int selected=-1;
            for(int i=0;i<names.length();i++){
                if(!(names.get(i) instanceof String))return result;
                if(pkg.equals(names.getString(i))){if(selected!=-1)return result;selected=i;}
            }
            if(selected<0)return result;
            Object d=data.get(selected),c=cache.get(selected);
            if(!(d instanceof Integer||d instanceof Long)||!(c instanceof Integer||c instanceof Long))return result;
            long bytes=((Number)d).longValue(),cached=((Number)c).longValue();
            if(bytes<0||cached<0)return result;
            result.put("dataBytes",bytes);result.put("cacheBytes",cached);result.put("storageSource","cached_diskstats");
        }catch(Exception ignored){result.clear();}
        return result;
    }
    private TvAppInfo(){}
}
