package dev.hck.homecinema;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Strictly bounded diagnostics and allow-listed input keys. No raw remote shell input. */
final class TvToolbox {
    private static final int MAX=65536,LIMIT=256;
    private static volatile boolean nativeUsable;
    static {
        try{System.loadLibrary("node_metrics");nativeUsable=true;}
        catch(LinkageError|SecurityException ignored){nativeUsable=false;}
    }
    private static native byte[] parseNative(byte[] input);
    private static native int keyNative(int index);
    private static final String SCRIPT=
        "printf 'NODE01_BRAND\\n'; getprop ro.product.brand; "+
        "printf 'NODE01_MODEL\\n'; getprop ro.product.model; "+
        "printf 'NODE01_ANDROID\\n'; getprop ro.build.version.release; "+
        "printf 'NODE01_SDK\\n'; getprop ro.build.version.sdk; "+
        "printf 'NODE01_ABI\\n'; getprop ro.product.cpu.abilist; "+
        "printf 'NODE01_SIZE\\n'; wm size; printf 'NODE01_DENSITY\\n'; wm density; "+
        "printf 'NODE01_RAM\\n'; cat /proc/meminfo; "+
        "printf 'NODE01_DISK\\n'; df -k /data; "+
        "printf 'NODE01_USER\\n'; pm list packages -3 && printf 'NODE01_USER_OK\\n'; "+
        "printf 'NODE01_SYSTEM\\n'; pm list packages -s && printf 'NODE01_SYSTEM_OK\\n'; "+
        "printf 'NODE01_END\\n'";
    enum Key {
        UP(19),DOWN(20),LEFT(21),RIGHT(22),OK(23),BACK(4),HOME(3),VOLUME_UP(24),VOLUME_DOWN(25),MUTE(164),PLAY_PAUSE(85);
        final int key;Key(int key){this.key=key;}
    }
    static String script(){return SCRIPT;}
    static String command(Key key,boolean nativeEnabled){
        if(key==null)throw new IllegalArgumentException("Кнопка недоступна");
        int code=key.key;
        if(nativeEnabled&&nativeUsable)try{
            int nativeCode=keyNative(key.ordinal());if(nativeCode!=code)throw new IllegalStateException("Несовместимая таблица пульта");code=nativeCode;
        }catch(LinkageError e){nativeUsable=false;}
        return "input keyevent "+code;
    }
    static Key key(String action){
        try{return Key.valueOf(action);}catch(IllegalArgumentException|NullPointerException bad){return null;}
    }
    enum Settings { APPS, STORAGE, APP }
    static Settings setting(String action){
        try{return Settings.valueOf(action);}catch(IllegalArgumentException|NullPointerException bad){return null;}
    }
    static String settingsCommand(Settings setting,String pkg){
        if(setting==null)throw new IllegalArgumentException("Действие недоступно");
        switch(setting){
            case APPS:return "am start -a android.settings.APPLICATION_SETTINGS";
            case STORAGE:return "am start -a android.settings.INTERNAL_STORAGE_SETTINGS";
            case APP:
                if(!packageName(pkg))throw new IllegalArgumentException("Некорректное приложение");
                return "am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:"+pkg;
            default:throw new IllegalArgumentException("Действие недоступно");
        }
    }
    static boolean packageName(String s){
        return s!=null&&s.length()<=160&&(s.equals("android")||s.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"));
    }
    private static long numeric(String s){
        try{long n=Long.parseLong(s);return n>=0?n:-1;}catch(Exception ignored){return -1;}
    }
    private static String clean(String raw){
        String value=raw.replaceAll("[\\p{Cntrl}]"," ").trim();
        return value.length()>100?value.substring(0,100):value;
    }
    private static Map<String,String> metadata(String raw){
        Set<String> accepted=new HashSet<>(Arrays.asList("BRAND","MODEL","ANDROID","SDK","ABI","SIZE","DENSITY"));
        Map<String,String> data=new LinkedHashMap<>();String section="";
        for(String line:raw.split("\\R")){
            line=line.trim();
            if(line.startsWith("NODE01_")){section=line.substring(7);continue;}
            if(accepted.contains(section)&&!line.isEmpty()&&!data.containsKey(section.toLowerCase(Locale.ROOT)))
                data.put(section.toLowerCase(Locale.ROOT),clean(line));
        }
        return data;
    }
    static String parseJava(String raw){
        TreeSet<String> user=new TreeSet<>(),system=new TreeSet<>();
        boolean userOk=false,systemOk=false,truncated=false;
        long ram=-1,available=-1,disk=-1,diskAvailable=-1;
        String section="";
        for(String line:raw.split("\\R")){
            line=line.trim();
            if(line.startsWith("NODE01_")){
                if(line.equals("NODE01_USER_OK"))userOk=true;if(line.equals("NODE01_SYSTEM_OK"))systemOk=true;
                section=line;continue;
            }
            String[] fields=line.split("\\s+");
            if(section.equals("NODE01_RAM")&&fields.length>=3&&fields[2].equals("kB")){
                if(fields[0].equals("MemTotal:"))ram=numeric(fields[1]);
                if(fields[0].equals("MemAvailable:"))available=numeric(fields[1]);
            }else if(section.equals("NODE01_DISK")&&fields.length>=6&&fields[fields.length-1].equals("/data")){
                disk=numeric(fields[1]);diskAvailable=numeric(fields[3]);
            }else if((section.equals("NODE01_USER")||section.equals("NODE01_SYSTEM"))&&line.startsWith("package:")){
                String name=line.substring(8);if(!packageName(name))continue;
                Set<String> set=section.equals("NODE01_USER")?user:system;
                if(set.size()<LIMIT||set.contains(name))set.add(name);else truncated=true;
            }
        }
        if(ram<0||available>ram)available=-1;if(disk<0||diskAvailable>disk)diskAvailable=-1;
        StringBuilder out=new StringBuilder().append(ram).append('\n').append(available).append('\n')
            .append(disk).append('\n').append(diskAvailable).append('\n').append(userOk?user.size():-1).append('\n')
            .append(systemOk?system.size():-1).append('\n').append(truncated?1:0).append('\n');
        if(userOk)for(String app:user)out.append(app).append('\n');return out.toString();
    }
    static Map<String,Object> parse(String raw,boolean nativeEnabled){
        byte[] input=raw.getBytes(StandardCharsets.UTF_8);
        if(input.length<1||input.length>MAX||!raw.contains("\nNODE01_END"))throw new IllegalArgumentException("Неполная диагностика ТВ");
        String parsed=null;String backend="java";
        if(nativeEnabled&&nativeUsable)try{
            byte[] b=parseNative(input);
            if(b!=null&&b.length>0&&b.length<=MAX){parsed=new String(b,StandardCharsets.UTF_8);backend="rust";}
        }catch(LinkageError e){nativeUsable=false;}catch(RuntimeException ignored){}
        if(parsed==null)parsed=parseJava(raw);
        String[] rows=parsed.split("\\n");if(rows.length<7)throw new IllegalArgumentException("Некорректные данные ТВ");
        Map<String,Object> result=new LinkedHashMap<>();result.putAll(metadata(raw));
        String[] keys={"ramTotalKb","ramAvailableKb","diskTotalKb","diskAvailableKb","userCount","systemCount"};
        for(int i=0;i<keys.length;i++)result.put(keys[i],numeric(rows[i]));
        result.put("truncated",rows[6].equals("1"));
        List<String> apps=new ArrayList<>();
        for(int i=7;i<rows.length&&apps.size()<LIMIT;i++)if(packageName(rows[i]))apps.add(rows[i]);
        result.put("apps",apps);result.put("backend",backend);
        return result;
    }
}
