package dev.hck.homecinema;

import java.net.*;
import java.util.*;
import javax.net.ssl.SSLException;

/** Fixed result schema shared by Android and Linux; no URLs, DNS/IP values or exceptions. */
final class NetworkCheck {
    static final int OK=1,UNAVAILABLE=2,DNS=3,CONNECT=4,TIMEOUT=5,TLS=6,HTTP=7,OTHER=8,CHANGED=9,BUSY=10;
    final int stage,result,detail;
    NetworkCheck(int stage,int result,int detail){this.stage=stage;this.result=result;this.detail=detail;}
    static NetworkCheck http(int stage,int code){return new NetworkCheck(stage,code>=200&&code<300?OK:HTTP,code>=100&&code<=599?code:0);}
    static NetworkCheck failure(int stage,Throwable e){
        return new NetworkCheck(stage,e instanceof UnknownHostException?DNS:e instanceof SocketTimeoutException?TIMEOUT:e instanceof SSLException?TLS:
            e instanceof ConnectException||e instanceof NoRouteToHostException?CONNECT:OTHER,0);
    }
    static NetworkCheck curl(int stage,int exit,String status){
        if(exit==0&&status.matches("[1-5][0-9][0-9]"))return http(stage,Integer.parseInt(status));
        int result=exit==6||exit==5?DNS:exit==7?CONNECT:exit==28?TIMEOUT:exit==35||exit==51||exit==58||exit==60||exit==77?TLS:OTHER;
        return new NetworkCheck(stage,result,0);
    }
    static NetworkCheck guestDns(int exit,String mask){
        if(exit==0&&mask.matches("[1-3]"))return new NetworkCheck(3,OK,Integer.parseInt(mask));
        return new NetworkCheck(3,exit==0&&"0".equals(mask)?DNS:OTHER,0);
    }
    static int addressFamilies(InetAddress[] values){
        int mask=0;for(InetAddress value:values){if(value instanceof Inet4Address)mask|=1;if(value instanceof Inet6Address)mask|=2;}
        return mask;
    }
    String description(){
        switch(result){
            case OK:return stage==1||stage==3?"DNS ответил · IPv4 "+((detail&1)!=0?"есть":"нет")+" · IPv6 "+((detail&2)!=0?"есть":"нет"):"HTTPS · HTTP "+detail;
            case UNAVAILABLE:
                String[] unavailable={"среда или политика не подтверждена","нет default network","Linux-среда не готова","DNS-политика Linux не подтверждена","DNS-файл Linux не соответствует текущей сети","инструмент не установлен","проверка прервана"};
                return "Не проверено: "+unavailable[detail>=0&&detail<unavailable.length?detail:0];
            case DNS:return stage==3?"DNS: нет подтверждённых A/AAAA в ответе":"DNS: имя не разрешено";
            case CONNECT:return "Не удалось открыть сетевое соединение";
            case TIMEOUT:return "Истекло время ожидания";
            case TLS:return "Ошибка проверки HTTPS/TLS";
            case HTTP:return "HTTPS ответил HTTP "+detail+" · не успех проверки";
            case CHANGED:return "Сеть изменилась во время проверки";
            case BUSY:return "Проверка занята";
            default:return "Ошибка проверки; причина не определена";
        }
    }
    Map<String,Object> row(String name){
        Map<String,Object> m=new LinkedHashMap<>();m.put("name",name);m.put("detail",description());m.put("level",result==OK?"ok":result==UNAVAILABLE||result==CHANGED||result==BUSY?"warn":"error");return m;
    }
}
