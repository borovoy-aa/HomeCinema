package dev.hck.homecinema;

import java.net.*;
import java.util.*;
import javax.net.ssl.SSLException;

/** Fixed result schema shared by Android and Linux; no URLs, DNS/IP values or exceptions. */
final class NetworkCheck {
    static final int OK=1,UNAVAILABLE=2,DNS=3,CONNECT=4,TIMEOUT=5,TLS=6,HTTP=7,OTHER=8,CHANGED=9,BUSY=10,PROXY_ERROR=11;
    // Existing stage IDs 0..6 stay stable for exported alpha.8 journals.
    static final int ANDROID_CONTROL=7,GUEST_CONTROL=8,PROXY_DIRECT=9,PROXY_LOCAL=10;
    static final int NO_FAMILY=7;
    static final int CHECKPOINT_DNS=1,CHECKPOINT_TCP=2,CHECKPOINT_TLS=3,CHECKPOINT_HTTP=4;
    private static final String CHECKPOINTS[]={"","DNS","TCP","TLS","начало HTTP-ответа"};
    static boolean dnsStage(int stage){return stage==1||stage==3;}
    static boolean guestHttps(int stage){return stage==4||stage==5||stage==6||stage==GUEST_CONTROL||stage==PROXY_DIRECT||stage==PROXY_LOCAL;}
    static boolean failed(NetworkCheck r){return r!=null&&(r.result>=DNS&&r.result<=OTHER||r.result==PROXY_ERROR);}
    static boolean success(NetworkCheck r){return r!=null&&r.result==OK;}
    final int stage,result,detail;
    NetworkCheck(int stage,int result,int detail){this.stage=stage;this.result=result;this.detail=detail;}
    static NetworkCheck http(int stage,int code){return new NetworkCheck(stage,code>=200&&code<300?OK:HTTP,code>=100&&code<=599?code:0);}
    static NetworkCheck failure(int stage,Throwable e){
        // Android networking stacks can wrap a platform exception in IOException.
        // Bound the traversal; never include exception messages or URLs.
        for(int i=0;i<8&&e!=null;i++,e=e.getCause()){
            if(e instanceof UnknownHostException)return new NetworkCheck(stage,DNS,0);
            if(e instanceof SocketTimeoutException)return new NetworkCheck(stage,TIMEOUT,0);
            if(e instanceof SSLException)return new NetworkCheck(stage,TLS,0);
            if(e instanceof ConnectException||e instanceof NoRouteToHostException)return new NetworkCheck(stage,CONNECT,0);
        }
        return new NetworkCheck(stage,OTHER,0);
    }
    static final String DNS_FILTER="/^HC_STATUS:[0-9]+$/{status=substr($0,11);next} /^Name:[[:space:]]/{answer=1;next} answer && /^Address(:| [0-9]+:)/{if($NF ~ /^[0-9]+[.][0-9]+[.][0-9]+[.][0-9]+$/)v4=1;else if($NF ~ /^[0-9A-Fa-f:]+$/ && $NF ~ /:/)v6=1} END{print (status==\"\"?255:status) \":\" (v4+2*v6)}";
    static final String CURL_FORMAT="%{http_code} %{time_namelookup} %{time_connect} %{time_appconnect} %{time_starttransfer}";
    private static int checkpoint(String[] fields){
        // Curl times are cumulative seconds. Zero means no proven checkpoint,
        // not necessarily a failed phase. Accept only fixed numeric fields.
        if(fields.length==1)return 0; // old fixture/report format
        if(fields.length!=5)return -1;
        int reached=0;double previous=0;
        for(int i=1;i<fields.length;i++){
            if(!fields[i].matches("[0-9]{1,2}(?:\\.[0-9]{1,6})?"))return -1;
            double t=Double.parseDouble(fields[i]);
            if(t>10||t>0&&t<previous)return -1;
            if(t>0){previous=t;reached=i;}
        }
        return reached;
    }
    static NetworkCheck curl(int stage,int exit,String output){
        int result=stage==PROXY_LOCAL&&exit==97?PROXY_ERROR:exit==6||exit==5?DNS:exit==7?CONNECT:exit==28?TIMEOUT:exit==35||exit==51||exit==58||exit==60||exit==77?TLS:OTHER;
        String[] fields=output.split(" ",-1);
        if(!fields[0].matches("[0-9]{3}"))return new NetworkCheck(stage,result,0);
        int reached=checkpoint(fields);
        if(reached<0)return new NetworkCheck(stage,result,0);
        if(stage==PROXY_LOCAL&&reached==CHECKPOINT_DNS)reached=0; // not remote DNS evidence
        int status=Integer.parseInt(fields[0]);
        if(exit==0&&status>=100&&status<=599)return http(stage,status);
        return new NetworkCheck(stage,result,(result==TIMEOUT||result==OTHER)&&guestHttps(stage)?reached:0);
    }
    static NetworkCheck guestDns(int exit,String output){
        if(exit!=0)return new NetworkCheck(3,OTHER,0);
        // Legacy fixtures: bare family mask. New output includes the nslookup
        // subprocess exit even though the pipeline filters raw addresses.
        if(output.matches("[0-3]"))return new NetworkCheck(3,"0".equals(output)?DNS:OK,Integer.parseInt(output));
        if(!output.matches("[0-9]{1,3}:[0-3]"))return new NetworkCheck(3,OTHER,0);
        String[] parts=output.split(":");
        int status=Integer.parseInt(parts[0]),mask=Integer.parseInt(parts[1]);
        if(status>2)return new NetworkCheck(3,OTHER,0);
        // An observed A or AAAA record still proves that family, even if
        // the other query failed. No answer is not proof of DNS censorship.
        return new NetworkCheck(3,mask==0?DNS:OK,mask);
    }
    static boolean needsControl(NetworkCheck android,NetworkCheck guest){return failed(android)||failed(guest);}
    static String comparison(NetworkCheck android,NetworkCheck guest,NetworkCheck androidControl,NetworkCheck guestControl){
        if(success(android)&&success(guest))return "Android и Linux получили успешный HTTPS-ответ Alpine.";
        if(success(android)&&failed(guest)){
            if(success(guestControl))return "Android видит Alpine; Linux видит независимый контроль, но не Alpine. Возможен отказ конкретного узла/маршрута.";
            return "Android видит Alpine, Linux не получил успешный ответ. Различие сред/доступности требует проверки; причина не установлена.";
        }
        if(failed(android)&&success(guest))return "Linux видит Alpine, Android не получил успешный ответ. Проверьте системную сетевую политику/прокси.";
        if((failed(android)&&success(androidControl))||(failed(guest)&&success(guestControl)))
            return "Независимый контроль ответил там, где Alpine не ответил успешно. Возможен отказ конкретного узла/маршрута.";
        if(failed(android)&&failed(guest)&&failed(androidControl)&&failed(guestControl))
            return "Оба контрольных узла дали ошибки в обеих средах. Это не доказывает блокировку провайдером; сравните стадии.";
        if(success(android))return "Android получил успешный ответ; Linux не проверен.";
        if(success(guest))return "Linux получил успешный ответ; Android не проверен.";
        if(failed(android)||failed(guest))return "Есть ошибка внешнего контроля; смотрите стадии и статусы.";
        return "Доступность внешней сети не подтверждена.";
    }
    static int addressFamilies(InetAddress[] values){
        int mask=0;for(InetAddress value:values){if(value instanceof Inet4Address)mask|=1;if(value instanceof Inet6Address)mask|=2;}
        return mask;
    }
    String description(){
        switch(result){
            case OK:return dnsStage(stage)?"DNS ответил · IPv4 "+((detail&1)!=0?"есть":"нет")+" · IPv6 "+((detail&2)!=0?"есть":"нет"):"HTTPS · HTTP "+detail;
            case UNAVAILABLE:
                String[] unavailable={"среда или политика не подтверждена","нет default network","Linux-среда не установлена или установка не завершена","DNS-политика Linux не подтверждена","DNS-файл Linux не соответствует текущей сети","инструмент не установлен","проверка прервана","DNS не подтвердил адресное семейство Alpine","служба NODE01 не запущена или ещё инициализируется"};
                return "Не проверено: "+unavailable[detail>=0&&detail<unavailable.length?detail:0];
            case DNS:return stage==PROXY_LOCAL?"Ошибка разрешения имени при запросе через SOCKS5":stage==3?"DNS: нет подтверждённых A/AAAA в ответе":"DNS: имя не разрешено";
            case CONNECT:return stage==PROXY_LOCAL?"Не удалось подключиться к локальному SOCKS5":"Не удалось открыть сетевое соединение";
            case PROXY_ERROR:return "SOCKS5 не согласовал подключение";
            case TIMEOUT:return "Истекло время ожидания"+checkpointLabel();
            case TLS:return "Ошибка проверки HTTPS/TLS";
            case HTTP:return "HTTPS ответил HTTP "+detail+" · не успех проверки";
            case CHANGED:return "Сеть изменилась во время проверки";
            case BUSY:return "Проверка занята";
            default:return "Ошибка проверки; причина не определена"+checkpointLabel();
        }
    }
    private String checkpointLabel(){
        if(stage==PROXY_LOCAL){
            if(detail==CHECKPOINT_TCP)return " · завершённый этап: TCP до локального SOCKS5";
            if(detail==CHECKPOINT_DNS)return ""; // no remote DNS assertion
        }
        return guestHttps(stage)&&detail>0&&detail<CHECKPOINTS.length?" · завершённый этап: "+CHECKPOINTS[detail]:"";
    }
    Map<String,Object> row(String name){
        Map<String,Object> m=new LinkedHashMap<>();m.put("name",name);m.put("detail",description());m.put("level",result==OK?"ok":result==UNAVAILABLE||result==CHANGED||result==BUSY?"warn":"error");return m;
    }
}
