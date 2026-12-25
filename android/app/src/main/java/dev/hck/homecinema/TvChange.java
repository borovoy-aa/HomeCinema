package dev.hck.homecinema;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Consumer;

/** One explicitly confirmed, reversible change at a time for a linked TV.
 * Rust is the mandatory live gate. Java owns ADB sequencing and durable storage.
 * No raw shell input or data removal. No automatic retry after interrupted mutation.
 */
final class TvChange {
    private static final long PERMIT_MS=180_000;
    private static final Set<String> ALLOWED=new HashSet<>(Arrays.asList("com.google.android.youtube.tvmusic","com.google.android.play.games",
        "com.google.android.videos","com.xiaomi.mimusic2"));
    private static final Set<String> PHASES=new HashSet<>(Arrays.asList("planned","disabled","restore_pending","restored"));
    static final String PREPARE="tvChangePrepare",APPLY="tvChangeApply",RESTORE="tvChangeRestore";
    static boolean method(String s){return PREPARE.equals(s)||APPLY.equals(s)||RESTORE.equals(s);}
    static boolean allowed(String s){return s!=null&&ALLOWED.contains(s);}
    private static boolean nativeUsable;
    static{try{System.loadLibrary("node_metrics");nativeUsable=true;}catch(LinkageError|SecurityException e){nativeUsable=false;}}
    private static native int checkNative(byte[] input);
    static int check(String raw,boolean nativeEnabled){
        if(!nativeEnabled||!nativeUsable||raw==null)return -1;
        byte[] b=raw.getBytes(StandardCharsets.UTF_8);if(b.length==0||b.length>65536)return -1;
        try{return checkNative(b);}catch(LinkageError|RuntimeException e){return -1;}
    }
    interface Link {String shell(String command)throws Exception;}
    interface Store {String read();void write(String value)throws Exception;}
    static String script(String pkg){
        if(!allowed(pkg))throw new IllegalArgumentException("Этот пакет не входит в ручной пилот");
        return "printf 'NODE01_PACKAGE\\n'; printf '%s\\n' "+pkg+"; "+
            "printf 'NODE01_CURRENT\\n'; am get-current-user; "+
            "printf 'NODE01_BRAND\\n'; getprop ro.product.brand; "+
            "printf 'NODE01_DEVICE\\n'; getprop ro.product.device; "+
            "printf 'NODE01_SDK\\n'; getprop ro.build.version.sdk; "+
            "printf 'NODE01_ANDROID\\n'; getprop ro.build.version.release; "+
            "printf 'NODE01_SERIAL\\n'; getprop ro.serialno; "+
            "printf 'NODE01_FINGERPRINT\\n'; getprop ro.build.fingerprint; "+
            "printf 'NODE01_DREAM\\n'; settings --user 0 get secure screensaver_components; "+
            "printf 'NODE01_DEFAULT_DREAM\\n'; settings --user 0 get secure screensaver_default_component; "+
            "printf 'NODE01_CORE\\n'; pm list packages -s --user 0 com.android.vending; pm list packages -s --user 0 com.google.android.gms; "+
            "printf 'NODE01_CORE_ENABLED\\n'; pm list packages -s -e --user 0 com.android.vending && pm list packages -s -e --user 0 com.google.android.gms && printf 'NODE01_CORE_ENABLED_OK\\n'; "+
            "printf 'NODE01_SYSTEM\\n'; pm list packages -s --user 0 "+pkg+"; "+
            "printf 'NODE01_ENABLED\\n'; pm list packages -s -e --user 0 "+pkg+" && printf 'NODE01_LIST_OK\\n'; "+
            "printf 'NODE01_HOME\\n'; cmd package query-activities --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME && printf 'NODE01_HOME_OK\\n'; "+
            "printf 'NODE01_DEFAULT_HOME\\n'; cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME && printf 'NODE01_DEFAULT_HOME_OK\\n'; "+
            "printf 'NODE01_DUMP\\n'; dumpsys package "+pkg+" && printf 'NODE01_DUMP_OK\\n'; printf 'NODE01_END\\n'";
    }
    static String disableCommand(String pkg){if(!allowed(pkg))throw new IllegalArgumentException();return "pm disable-user --user 0 "+pkg;}
    static String restoreCommand(String pkg,int original){
        if(!allowed(pkg)||(original!=0&&original!=1))throw new IllegalArgumentException();
        return "pm "+(original==0?"default-state":"enable")+" --user 0 "+pkg;
    }
    private static String hash(String text)throws Exception{
        byte[] bytes=MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder out=new StringBuilder(64);for(byte b:bytes)out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();
    }
    private static String value(String raw,String section){
        String previous="";
        for(String line:raw.split("\\R")){
            line=line.trim();
            if(previous.equals(section)&&!line.startsWith("NODE01_"))return line;
            previous=line;
        }
        return "";
    }
    private static String identity(String raw)throws Exception{
        String serial=value(raw,"NODE01_SERIAL"),firmware=value(raw,"NODE01_FINGERPRINT"),device=value(raw,"NODE01_DEVICE");
        if(!serial.matches("[a-zA-Z0-9_-]{6,80}")||serial.matches("(.)\\1{5,}")||
            Arrays.asList("unknown","android","0123456789abcdef","1234567890","0123456789").contains(serial.toLowerCase(Locale.ROOT))||
            !firmware.matches("[!-~]{15,256}")||!device.matches("[A-Za-z0-9_.-]{2,100}"))
            throw new IOException("ТВ не сообщает однозначный идентификатор и прошивку. Изменения запрещены");
        return hash(serial+"\n"+firmware+"\n"+device);
    }
    static final class Snapshot{
        final String identity;final int state;
        Snapshot(String identity,int state){this.identity=identity;this.state=state;}
    }
    private static Snapshot snapshot(Link link,String pkg,boolean nativeEnabled,boolean newPilot)throws Exception{
        String raw=link.shell(script(pkg));
        int state=check(raw,nativeEnabled);
        if(state<0)throw new IOException("Проверка безопасности не пройдена: пакет, права, HOME или состояние не подтверждены");
        if(newPilot&&!TvToolbox.newPilotBoard(raw,pkg))throw new IOException("Для этой платы, прошивки, домашнего экрана или заставки ручное отключение недоступно. Только просмотр сведений");
        return new Snapshot(identity(raw),state);
    }
    static final class Record{
        final String pkg,binding,identity,phase;final int original;
        Record(String pkg,String binding,String identity,int original,String phase){
            this.pkg=pkg;this.binding=binding;this.identity=identity;this.original=original;this.phase=phase;
        }
        String encode(){return String.join("|",pkg,binding,identity,Integer.toString(original),phase);}
        Record phase(String next){return new Record(pkg,binding,identity,original,next);}
        boolean active(){return !phase.equals("restored");}
        static Record parse(String raw)throws IOException{
            if(raw==null||raw.isEmpty())return null;
            if(raw.length()>512)throw new IOException("Журнал повреждён. Изменения запрещены");
            String[] p=raw.split("\\|",-1);
            if(p.length!=5||!allowed(p[0])||!p[1].matches("[0-9a-f]{64}")||!p[2].matches("[0-9a-f]{64}")||
                !Arrays.asList("0","1").contains(p[3])||!PHASES.contains(p[4]))throw new IOException("Журнал повреждён. Изменения запрещены");
            return new Record(p[0],p[1],p[2],Integer.parseInt(p[3]),p[4]);
        }
        Map<String,Object> publicState(){Map<String,Object> out=new LinkedHashMap<>();out.put("package",pkg);out.put("phase",phase);out.put("active",active());return out;}
    }
    static Map<String,Object> history(Store store)throws IOException{
        Record r=Record.parse(store.read());return r==null?Collections.emptyMap():r.publicState();
    }
    private static String proof(String key,String pkg,Snapshot snap,long time)throws Exception{
        return time+"."+hash(key+"|"+pkg+"|"+snap.identity+"|"+snap.state+"|"+time);
    }
    private static boolean validProof(String permit,String key,String pkg,Snapshot snap,long now)throws Exception{
        if(permit==null||!permit.matches("[0-9]{1,16}\\.[0-9a-f]{64}"))return false;
        long time=Long.parseLong(permit.substring(0,permit.indexOf('.')));
        return time<=now&&now-time<=PERMIT_MS&&MessageDigest.isEqual(permit.getBytes(StandardCharsets.UTF_8),
            proof(key,pkg,snap,time).getBytes(StandardCharsets.UTF_8));
    }

    static Map<String,Object> execute(Link link,Store store,String key,String method,String pkg,String permit,
            boolean nativeEnabled,long now,Consumer<String> stage)throws Exception{
        if(!method(method)||key==null||!key.matches("[0-9a-f]{64}")||!nativeEnabled)
            throw new IOException("Ручной пилот недоступен без Rust и подтверждённой привязки");
        Record saved=Record.parse(store.read());
        String binding=hash(key);
        if(RESTORE.equals(method)){
            if(saved==null||!saved.active()||!saved.binding.equals(binding))
                throw new IOException("Нет незавершённого изменения для этой привязки");
            stage.accept("Проверяем ТВ и сохранённое состояние");
            Snapshot before=snapshot(link,saved.pkg,nativeEnabled,false);
            if(!saved.identity.equals(before.identity))throw new IOException("ТВ или прошивка изменились. Восстановление требует ручной проверки");
            if(before.state==saved.original){
                Record done=saved.phase("restored");store.write(done.encode());return done.publicState();
            }
            if(before.state!=3)throw new IOException("Состояние изменено вне NODE01. Проверьте приложение вручную");
            Record pending=saved.phase("restore_pending");store.write(pending.encode());
            stage.accept("Возвращаем исходное состояние пакета");
            link.shell(restoreCommand(saved.pkg,saved.original));
            stage.accept("Проверяем результат восстановления");
            Snapshot after=snapshot(link,saved.pkg,nativeEnabled,false);
            if(!after.identity.equals(saved.identity)||after.state!=saved.original)throw new IOException("Восстановление не подтверждено. История сохранена");
            Record done=saved.phase("restored");store.write(done.encode());return done.publicState();
        }
        if(!allowed(pkg))throw new IOException("Этот пакет доступен только для ручного анализа");
        if(saved!=null&&saved.active())throw new IOException("Сначала восстановите предыдущее изменение");
        stage.accept("Проверяем права, HOME и состояние пакета");
        Snapshot before=snapshot(link,pkg,nativeEnabled,true);
        if(before.state!=0&&before.state!=1)throw new IOException("Пакет не включён или состояние не подтверждено");
        if(PREPARE.equals(method)){
            Map<String,Object> out=new LinkedHashMap<>();out.put("package",pkg);out.put("permit",proof(key,pkg,before,now));out.put("original",before.state);return out;
        }
        if(!validProof(permit,key,pkg,before,now))throw new IOException("Предварительная проверка устарела. Повторите её");
        Record planned=new Record(pkg,binding,before.identity,before.state,"planned");
        store.write(planned.encode()); // durable BEFORE the shell; failure blocks the mutation.
        stage.accept("Отключаем выбранное приложение без удаления данных");
        link.shell(disableCommand(pkg));
        stage.accept("Проверяем результат отключения");
        Snapshot after=snapshot(link,pkg,nativeEnabled,false);
        if(!before.identity.equals(after.identity)||after.state!=3)throw new IOException("Отключение не подтверждено. История сохранена");
        Record done=planned.phase("disabled");store.write(done.encode());return done.publicState();
    }
}
