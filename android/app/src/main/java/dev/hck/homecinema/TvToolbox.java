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
        "printf 'NODE01_DISK\\n'; df -kP /data 2>/dev/null || df -k /data 2>/dev/null; "+
        "printf 'NODE01_DISK_STAT\\n'; stat -f -c '%S %b %a' /data 2>/dev/null; "+
        "printf 'NODE01_USER\\n'; pm list packages -3 --user 0 && printf 'NODE01_USER_OK\\n'; "+
        "printf 'NODE01_SYSTEM\\n'; pm list packages -s --user 0 && printf 'NODE01_SYSTEM_OK\\n'; "+
        "printf 'NODE01_DEVICE\\n'; getprop ro.product.device; "+
        "printf 'NODE01_BUILD\\n'; getprop ro.build.display.id; "+
        "printf 'NODE01_CURRENT\\n'; am get-current-user; "+
        "printf 'NODE01_FINGERPRINT\\n'; getprop ro.build.fingerprint; "+
        "printf 'NODE01_DREAM\\n'; settings --user 0 get secure screensaver_components; "+
        "printf 'NODE01_DEFAULT_DREAM\\n'; settings --user 0 get secure screensaver_default_component; "+
        "printf 'NODE01_ENABLED\\n'; pm list packages -e -s --user 0 && printf 'NODE01_ENABLED_OK\\n'; "+
        "printf 'NODE01_HOME\\n'; cmd package query-activities --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME && printf 'NODE01_HOME_OK\\n'; "+
        "printf 'NODE01_DEFAULT_HOME\\n'; cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME && printf 'NODE01_DEFAULT_HOME_OK\\n'; "+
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
        Set<String> accepted=new HashSet<>(Arrays.asList("BRAND","MODEL","ANDROID","SDK","ABI","SIZE","DENSITY","DEVICE","BUILD"));
        Map<String,String> data=new LinkedHashMap<>();String section="";
        for(String line:raw.split("\\R")){
            line=line.trim();
            if(line.startsWith("NODE01_")){section=line.substring(7);continue;}
            if(accepted.contains(section)&&!line.isEmpty()&&!data.containsKey(section.toLowerCase(Locale.ROOT)))
                data.put(section.toLowerCase(Locale.ROOT),clean(line));
        }
        return data;
    }
    /** Raw firmware is never put into the UI/report/cache. The digest is local
     * evidence for comparing two measurements, not a device credential. */
    private static List<String> section(String raw,String marker){
        List<String> lines=new ArrayList<>();boolean seen=false,in=false;
        for(String origin:raw.split("\\R")){
            String line=origin.trim();
            if(line.startsWith("NODE01_")){
                in=line.equals(marker);if(in){if(seen)return null;seen=true;}continue;
            }
            if(in&&!line.isEmpty())lines.add(line);
        }
        return seen?lines:null;
    }
    private static String one(String raw,String marker){
        List<String> lines=section(raw,marker);return lines!=null&&lines.size()==1?lines.get(0):"";
    }
    private static boolean marker(String raw,String label){
        List<String> lines=section(raw,label);return lines!=null&&lines.isEmpty();
    }
    private static boolean word(String s){return s!=null&&s.matches("[A-Za-z0-9_.-]{1,128}");}
    private static boolean xiaomi(String s){return "mi".equalsIgnoreCase(s)||"xiaomi".equalsIgnoreCase(s);}
    static String firmwareId(String raw){
        String fingerprint=one(raw,"NODE01_FINGERPRINT"),brand=one(raw,"NODE01_BRAND"),
            device=one(raw,"NODE01_DEVICE"),release=one(raw,"NODE01_ANDROID");
        if(!word(brand)||!word(device)||!word(release)||fingerprint.length()>256)return "";
        String[] halves=fingerprint.split(":",2);if(halves.length!=2)return "";
        String[] prefix=halves[0].split("/",-1),rest=halves[1].split("/",-1);
        if(prefix.length!=3||rest.length!=4||!word(prefix[0])||!word(prefix[1])||!word(prefix[2])||
            !(brand.equalsIgnoreCase(prefix[0])||xiaomi(brand)&&xiaomi(prefix[0]))||
            !device.equalsIgnoreCase(prefix[2])||!release.equals(rest[0])||!word(rest[1])||!"release-keys".equals(rest[3]))return "";
        String[] build=rest[2].split(":",-1);
        if(build.length!=2||!word(build[0])||!"user".equals(build[1]))return "";
        try{
            byte[] hash=java.security.MessageDigest.getInstance("SHA-256").digest(fingerprint.getBytes(StandardCharsets.UTF_8));
            StringBuilder out=new StringBuilder(64);for(byte n:hash)out.append(String.format(Locale.ROOT,"%02x",n&255));return out.toString();
        }catch(java.security.NoSuchAlgorithmException impossible){return "";}
    }
    private static String componentPackage(String component){
        String[] pair=component.split("/",-1);
        return pair.length==2&&packageName(pair[0])&&pair[1].matches("[A-Za-z0-9_.$]{1,256}")?pair[0]:null;
    }
    private static Set<String> homePackages(String raw,String label){
        List<String> rows=section(raw,label);
        if(rows==null||!marker(raw,label+"_OK"))return null;
        Set<String> packages=new HashSet<>();
        for(String row:rows){
            String p=componentPackage(row);if(p!=null){packages.add(p);if(packages.size()>512)return null;}
            else if(row.contains("/"))return null;
        }
        return packages;
    }
    private static boolean validSaver(String value,String candidate){
        if("null".equals(value))return true;
        if(value.isEmpty())return false;
        for(String part:value.split(",",-1)){
            String p=componentPackage(part.trim());if(p==null||p.equals(candidate))return false;
        }
        return true;
    }
    static boolean pilotProfile(String profile){
        return Arrays.asList("tcl_beyondtv4_30","xiaomi_machuca_30","xiaomi_nino_28").contains(profile);
    }
    /** Adds restrictions to a NEW manual pilot. The separate Rust change gate
     * still checks installed state, permissions and the full dumpsys response. */
    static boolean newPilotBoard(String raw,String candidate){
        String brand=one(raw,"NODE01_BRAND").toLowerCase(Locale.ROOT),device=one(raw,"NODE01_DEVICE").toLowerCase(Locale.ROOT),sdk=one(raw,"NODE01_SDK");
        boolean known=brand.equals("tcl")&&device.equals("beyondtv4")&&sdk.equals("30")||
            xiaomi(brand)&&(device.equals("machuca")&&sdk.equals("30")||device.equals("nino")&&sdk.equals("28"));
        String release=one(raw,"NODE01_ANDROID"),major=release.split("\\.",2)[0];
        if(!known||!(sdk.equals("30")&&major.equals("11")||sdk.equals("28")&&major.equals("9"))||firmwareId(raw).isEmpty()||!"0".equals(one(raw,"NODE01_CURRENT")))return false;
        Set<String> homes=homePackages(raw,"NODE01_HOME"),effective=homePackages(raw,"NODE01_DEFAULT_HOME");
        if(homes==null||effective==null||effective.size()!=1||!homes.containsAll(effective)||homes.contains("com.mitv.tvhome")||homes.contains(candidate))return false;
        if(!effective.contains("com.google.android.tvlauncher")&&!effective.contains("com.google.android.apps.tv.launcherx"))return false;
        List<String> core=section(raw,"NODE01_CORE_ENABLED");
        if(core==null||!marker(raw,"NODE01_CORE_ENABLED_OK")||!core.contains("package:com.android.vending")||!core.contains("package:com.google.android.gms"))return false;
        return validSaver(one(raw,"NODE01_DREAM"),candidate)&&validSaver(one(raw,"NODE01_DEFAULT_DREAM"),candidate);
    }
    private static long[] dfRow(String[] fields){
        // The filesystem column can wrap onto the previous line. Match the
        // POSIX numeric tail, not the number of preceding columns.
        int n=fields.length;
        if(n<5||!fields[n-2].matches("[0-9]+%"))return null;
        long total=numeric(fields[n-5]),used=numeric(fields[n-4]),free=numeric(fields[n-3]);
        return total>0&&used>=0&&used<=total&&free>=0&&free<=total?new long[]{total,free}:null;
    }
    private static long[] statRow(String[] fields){
        if(fields.length!=3)return null;
        long size=numeric(fields[0]),blocks=numeric(fields[1]),available=numeric(fields[2]);
        if(size<1||size>1048576||blocks<=0||available<0||available>blocks)return null;
        try{
            long total=Math.multiplyExact(size,blocks)/1024,free=Math.multiplyExact(size,available)/1024;
            return total>0?new long[]{total,free}:null;
        }catch(ArithmeticException overflow){return null;}
    }
    static String parseJava(String raw){
        TreeSet<String> user=new TreeSet<>(),system=new TreeSet<>();
        boolean userOk=false,systemOk=false,truncated=false;
        long ram=-1,available=-1,disk=-1,diskAvailable=-1;
        String section="";
        long[] dataRow=null,rootRow=null,stat=null;
        int validRows=0;boolean ambiguousData=false;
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
            }else if(section.equals("NODE01_DISK")){
                long[] row=dfRow(fields);
                if(row!=null){
                    validRows++;
                    String mount=fields[fields.length-1];
                    if("/data".equals(mount)){
                        if(dataRow!=null&&!Arrays.equals(dataRow,row))ambiguousData=true;
                        dataRow=row;
                    }else if("/".equals(mount))rootRow=row;
                }
            }else if(section.equals("NODE01_DISK_STAT")){
                long[] row=statRow(fields);if(row!=null)stat=row;
            }else if((section.equals("NODE01_USER")||section.equals("NODE01_SYSTEM"))&&line.startsWith("package:")){
                String name=line.substring(8);if(!packageName(name))continue;
                Set<String> set=section.equals("NODE01_USER")?user:system;
                if(set.size()<LIMIT||set.contains(name))set.add(name);else truncated=true;
            }
        }
        long[] selected=!ambiguousData&&dataRow!=null?dataRow:stat!=null?stat:validRows==1?rootRow:null;
        if(selected!=null){disk=selected[0];diskAvailable=selected[1];}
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
        // The advisory is intentionally unavailable on Java fallback; it never guesses.
        String profile="unavailable", evidence="native_unavailable";
        List<Map<String,String>> recommendations=new ArrayList<>();
        Set<String> profiles=new HashSet<>(Arrays.asList("unavailable","protected_firmware","generic",
            "tcl_beyondtv4_30","xiaomi_machuca_30","xiaomi_nino_28","sony_vh22_31","philips_ta_34","hisense_u8h_30"));
        Set<String> evidenceCodes=new HashSet<>(Arrays.asList("board","generic","inventory","owner","firmware","google","home","screensaver","native_unavailable"));
        Set<String> reasons=new HashSet<>(Arrays.asList("feedback","telemetry","acr","promo","unused_app",
            "inputs","home","updates","standby","system","screensaver","cast","voice"));
        for(int i=7;i<rows.length;i++){
            String row=rows[i];
            if(packageName(row)&&apps.size()<LIMIT){apps.add(row);continue;}
            String[] parts=row.split("\\t",-1);
            if(parts.length==2&&parts[0].equals("OPT")&&profiles.contains(parts[1]))profile=parts[1];
            if(parts.length==2&&parts[0].equals("OPT_REASON")&&evidenceCodes.contains(parts[1]))evidence=parts[1];
            if(parts.length==3&&(parts[0].equals("REVIEW")||parts[0].equals("KEEP"))&&packageName(parts[1])
                &&reasons.contains(parts[2])&&recommendations.size()<64){
                Map<String,String> entry=new LinkedHashMap<>();
                entry.put("package",parts[1]);entry.put("reason",parts[2]);entry.put("action",parts[0]);
                recommendations.add(entry);
            }
        }
        boolean confirmed=evidence.equals("board")&&!profile.equals("generic")||evidence.equals("generic")&&profile.equals("generic");
        if(!confirmed||profile.equals("unavailable")||profile.equals("protected_firmware"))recommendations.clear();
        if(!confirmed&&!profile.equals("protected_firmware"))profile="unavailable";
        result.put("optimizationProfile",profile);result.put("optimizationEvidence",evidence);
        result.put("optimizationPilot",confirmed&&pilotProfile(profile));
        String firmware=firmwareId(raw);if(!firmware.isEmpty())result.put("firmwareId",firmware);result.put("optimization",recommendations);
        result.put("apps",apps);result.put("backend",backend);
        return result;
    }
}
