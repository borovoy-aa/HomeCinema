package dev.hck.diag;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ordered ADB broadcast results. Only PINNED/REFRESHED mean a reverse
 * TCP connection, pinned TLS and short-lived ticket were verified. */
public final class EnrollProbe {
    public static final int STORED=42,PINNED=43,REFRESHED=44,TCP_FAILED=45,
        TLS_FAILED=46,TICKET_FAILED=47,UNKNOWN=48;
    public static int parse(String output)throws IOException{
        Matcher m=Pattern.compile("(?m)^Broadcast completed: result=([0-9]+)(?:,.*)?$").matcher(output);
        if(!m.find())throw new IOException("ТВ не подтвердил получение привязки");
        int result;
        try{result=Integer.parseInt(m.group(1));}catch(NumberFormatException bad){throw new IOException("Неверный результат привязки");}
        if(result<STORED||result>UNKNOWN)throw new IOException("ТВ отклонил получение привязки");
        return result;
    }
    public static String state(int code){
        switch(code){
            case PINNED:case REFRESHED:return "tls_ready";
            case TCP_FAILED:return "tcp_failed";
            case TLS_FAILED:return "tls_failed";
            case TICKET_FAILED:return "ticket_failed";
            default:return "unknown";
        }
    }
    public static boolean launch(int code){return code==STORED||code==PINNED;}
    private EnrollProbe(){}
}
