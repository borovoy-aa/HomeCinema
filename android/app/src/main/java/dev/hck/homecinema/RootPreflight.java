package dev.hck.homecinema;

import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Explicit user-consented, one-shot read-only root probe. Does not change rules or launch a module. */
final class RootPreflight {
    private static final String[] SU={"/system/bin/su","/system/xbin/su","/sbin/su"};
    // Fixed command, no arguments or input from the UI; prints only normalized markers.
    private static final String COMMAND=
        "echo NODE01_BEGIN; " +
        "if [ \"$(id -u 2>/dev/null)\" != 0 ]; then echo root=no; echo NODE01_END; exit 0; fi; " +
        "echo root=yes; " +
        "while IFS=: read -r k v; do if [ \"$k\" = CapEff ]; then echo \"cap=$v\"; fi; done </proc/self/status; " +
        "if [ -r /proc/net/netfilter/nfnetlink_queue ]; then echo queue=yes; else echo queue=unknown; fi; " +
        "if [ -x /system/bin/iptables ]; then echo iptables=yes; else echo iptables=unknown; fi; " +
        "if [ -x /system/bin/ip6tables ]; then echo ip6tables=yes; else echo ip6tables=unknown; fi; " +
        "if [ -r /proc/config.gz ] && command -v zcat >/dev/null 2>&1; then " +
        "if zcat /proc/config.gz 2>/dev/null | grep -q '^CONFIG_NETFILTER_XT_TARGET_NFQUEUE=y$'; then echo nfqueue=yes; else echo nfqueue=unknown; fi; " +
        "if zcat /proc/config.gz 2>/dev/null | grep -q '^CONFIG_NETFILTER_XT_MATCH_OWNER=y$'; then echo owner=yes; else echo owner=unknown; fi; fi; " +
        "echo NODE01_END";
    private static final int LIMIT=4096;
    static Map<String,Object> unavailable(String status){
        Map<String,Object> o=new LinkedHashMap<>();
        o.put("status",status);
        for(String k:new String[]{"root","netAdmin","queue","iptables","ip6tables","nfqueue","owner"})o.put(k,"unknown");
        o.put("activation","not_available");
        return o;
    }
    static Map<String,Object> parse(String output){
        Map<String,Object> o=unavailable("invalid");
        if(output==null||output.length()>LIMIT)return o;
        boolean started=false,ended=false;
        Set<String> seen=new HashSet<>();
        for(String raw:output.split("\\r?\\n")){
            String line=raw.trim();
            if(line.equals("NODE01_BEGIN")){if(started||ended)return unavailable("invalid");started=true;continue;}
            if(line.equals("NODE01_END")){if(!started||ended)return unavailable("invalid");ended=true;continue;}
            if(!started||ended)continue;
            int sep=line.indexOf('=');if(sep<=0)return unavailable("invalid");
            String k=line.substring(0,sep),v=line.substring(sep+1).trim();
            if(!seen.add(k))return unavailable("invalid");
            if(k.equals("cap")){
                if(!v.matches("[0-9a-fA-F]{1,16}"))return unavailable("invalid");
                o.put("netAdmin",new java.math.BigInteger(v,16).testBit(12)?"yes":"no");
            }else if(o.containsKey(k)&&!k.equals("status")&&!k.equals("activation")&&!k.equals("netAdmin")
                &&v.matches("yes|no|unknown"))o.put(k,v);
            else return unavailable("invalid");
        }
        if(!started||!ended||!seen.contains("root"))return unavailable("invalid");
        if(!"yes".equals(o.get("root"))){
            Map<String,Object> denied=unavailable("denied");denied.put("root","no");return denied;
        }
        o.put("status","checked");
        return o;
    }
    static Map<String,Object> check(){
        Process p=null;
        try{
            // No PATH lookup for the executable: only established absolute Android su locations.
            String su=null;
            for(String path:SU)if(new File(path).canExecute()){su=path;break;}
            if(su==null)return unavailable("not_visible");
            p=new ProcessBuilder(su,"-c",COMMAND).redirectError(ProcessBuilder.Redirect.to(new File("/dev/null"))).start();
            p.getOutputStream().close();
            if(!p.waitFor(15,TimeUnit.SECONDS))return unavailable("timeout");
            if(p.exitValue()!=0)return unavailable("denied");
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            InputStream in=p.getInputStream();
            byte[] buf=new byte[256];
            while(in.available()>0){
                int n=in.read(buf,0,Math.min(buf.length,in.available()));
                if(n<=0)break;
                if(out.size()+n>LIMIT)return unavailable("invalid");
                out.write(buf,0,n);
            }
            return parse(out.toString("UTF-8"));
        }catch(InterruptedException e){Thread.currentThread().interrupt();return unavailable("cancelled");}
        catch(IOException|RuntimeException e){return unavailable("unavailable");}
        finally{if(p!=null){p.destroyForcibly();try{p.getInputStream().close();}catch(IOException ignored){}}}
    }
}
