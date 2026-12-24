package dev.hck.homecinema;

import java.util.Locale;
import java.util.Map;

// Only numerical, coarse device metrics. No IP, sources, queries, titles,
// account identifiers, or credentials are included in the public notification.
final class StatusMetrics {
    static String describe(Map<String,Object> m) {
        return "CPU NODE01: "+number(m,"appCpu",0)+"% · RSS: "+number(m,"appRssMb",0)+" МБ"+
            "\nСвободная RAM: "+number(m,"ramFreeMb",0)+" МБ"+
            "\nПриём "+number(m,"rxMbps",1)+" / передача "+number(m,"txMbps",1)+" Мбит/с";
    }
    private static String number(Map<String,Object> m,String key,int digits) {
        Object raw=m.get(key);
        if(!(raw instanceof Number))return "—";
        double value=((Number)raw).doubleValue();
        if(!Double.isFinite(value)||value<0)return "—";
        return String.format(Locale.ROOT,"%."+digits+"f",value);
    }
}
