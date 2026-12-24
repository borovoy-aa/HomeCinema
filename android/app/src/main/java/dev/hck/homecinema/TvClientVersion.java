package dev.hck.homecinema;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One verified package-manager observation; zero denotes confirmed absence, not a transport error. */
final class TvClientVersion {
    static final String PACKAGE="dev.hck.tv";
    final long current, target;
    TvClientVersion(long current,long target)throws IOException{
        if(current<0||target<=0)throw new IOException("Не удалось определить версию клиента");
        this.current=current;this.target=target;
    }
    static boolean installed(String packages)throws IOException{
        // This comes from a successful, framed pm command, not an EOF/socket probe.
        boolean found=false;
        for(String raw:packages.split("\\R")){
            String line=raw.trim();if(line.isEmpty())continue;
            if(!line.matches("package:[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*"))throw new IOException("Не удалось проверить наличие клиента");
            if(line.equals("package:"+PACKAGE))found=true;
        }
        return found;
    }
    static long code(String dump)throws IOException{
        Matcher m=Pattern.compile("(?m)^\\s*versionCode=([0-9]+)(?:[ \\t]|$)").matcher(dump);
        long version=-1;
        while(m.find()){
            long value;
            try{value=Long.parseLong(m.group(1));}catch(NumberFormatException e){throw new IOException("Некорректная версия клиента");}
            if(value<=0||version!=-1&&version!=value)throw new IOException("Неоднозначная версия клиента");
            version=value;
        }
        if(version<=0)throw new IOException("Версия установленного клиента неизвестна");
        return version;
    }
    String status(){return current==0?"absent":current<target?"outdated":current==target?"current":"newer";}
    boolean permits(String mode){
        return "install".equals(mode)&&current==0
            || "update".equals(mode)&&current>0&&current<target
            || "link".equals(mode)&&current==target;
    }
    Map<String,Object> report(String result){
        Map<String,Object> map=new HashMap<>();
        map.put("status",status());map.put("current",current);map.put("target",target);map.put("result",result);
        return map;
    }
}
