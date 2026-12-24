package dev.hck.homecinema;
import java.io.*;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.*;

// CPU and RSS from the same /proc/[pid]/stat read. RSS sums resident pages
// for visible same-UID processes; shared pages can be counted more than once.
final class ProcSample {
    final Map<String,Long> ticks=new HashMap<>();
    private static final class Row {
        final String key;final long tick,rss;final int group;
        Row(String key,long tick,long rss,int group){this.key=key;this.tick=tick;this.rss=rss;this.group=group;}
    }
    private final List<Row> rows=new ArrayList<>();
    private long pages;
    private int rssCount;
    private boolean overflow;
    private void add(String key,long tick,long rss,int group){
        if(ticks.put(key,tick)!=null){overflow=true;return;}
        rows.add(new Row(key,tick,rss,group));
        if(rss>=0){
            try{pages=Math.addExact(pages,rss);rssCount++;}
            catch(ArithmeticException bad){overflow=true;}
        }
    }
    Long rssBytes(long pageSize){
        if(ticks.isEmpty()||overflow||rssCount!=ticks.size()||pageSize<=0)return null;
        try{return Math.multiplyExact(pages,pageSize);}
        catch(ArithmeticException bad){return null;}
    }
    int count(){return ticks.size();}
    // Only already-verified module groups supplied by the process manager are split.
    ProcSample group(int group){
        ProcSample result=new ProcSample();
        if(group>0)for(Row row:rows)if(row.group==group)result.add(row.key,row.tick,row.rss,row.group);
        return result;
    }
    static ProcSample decode(long[] rows){
        if(rows==null||rows.length%5!=0||rows.length>2560)return null;
        ProcSample result=new ProcSample();
        for(int i=0;i<rows.length;i+=5){
            if(rows[i]<=0||rows[i+1]<0||rows[i+2]<0||rows[i+3]<-1||rows[i+4]<0||rows[i+4]>Integer.MAX_VALUE)return null;
            result.add(rows[i]+":"+rows[i+1],rows[i+2],rows[i+3],(int)rows[i+4]);
        }
        return result.overflow?null:result;
    }
    static ProcSample javaSample(File root,int uid){
        ProcSample result=new ProcSample();
        File[] dirs=root.listFiles();if(dirs==null)return result;
        String requested=Integer.toString(uid);
        for(File p:dirs){
            String pid=p.getName();if(!pid.matches("[0-9]+")||"0".equals(pid))continue;
            try{
                String status=new String(Files.readAllBytes(new File(p,"status").toPath()),StandardCharsets.UTF_8);
                String own=null;
                for(String line:status.split("\\R"))if(line.startsWith("Uid:")){own=line.substring(4).trim().split("\\s+")[0];break;}
                if(!requested.equals(own))continue;
                String stat=new String(Files.readAllBytes(new File(p,"stat").toPath()),StandardCharsets.UTF_8);
                int close=stat.lastIndexOf(')');if(close<0)continue;
                String[] f=stat.substring(close+1).trim().split("\\s+");
                if(f.length<=19)continue;
                long user=Long.parseLong(f[11]),system=Long.parseLong(f[12]),start=Long.parseLong(f[19]);
                if(user<0||system<0||start<0)continue;
                long rss=-1;
                if(f.length>21)try{rss=Math.max(-1,Long.parseLong(f[21]));}catch(NumberFormatException ignored){}
                int group=0;
                try{group=Math.max(0,Integer.parseInt(f[2]));}catch(NumberFormatException ignored){}
                result.add(pid+":"+start,Math.addExact(user,system),rss,group);
            }catch(Exception ignored){}
        }
        return result;
    }
}
