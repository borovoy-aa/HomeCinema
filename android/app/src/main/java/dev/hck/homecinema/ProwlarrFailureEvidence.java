package dev.hck.homecinema;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redacts pinned Prowlarr 3.1.0.5799 warning records in memory. IndexerStatus
 * carries timestamps, not reasons; LogResource carries no source ID.
 * Correlate the latest failure timestamp to a uniquely identified source,
 * using only known terminal HttpIndexerBase message shapes. No raw log,
 * provider name, URI, exception or search string leaves this class.
 */
final class ProwlarrFailureEvidence {
    static final String PATH="/api/v1/log?page=1&pageSize=32&sortKey=time&sortDirection=descending&level=warn";
    static final int MAX_BYTES=512*1024;
    private static final int MAX_ROWS=32, MAX_MESSAGE=16384;
    private static final long MATCH_MS=2000, MAX_AGE_MS=24*60*60*1000L;
    enum Category {
        UNKNOWN("unknown","Причина не подтверждена. Проверьте журнал ошибок источника в Prowlarr; дождитесь окончания паузы."),
        DNS("dns","В журнале Prowlarr отмечена ошибка DNS при проверке источника. Точный адресат не подтверждён; дождитесь окончания паузы."),
        CONNECT("connect","В журнале Prowlarr отмечена ошибка соединения при проверке источника. Точный адресат не подтверждён; дождитесь окончания паузы."),
        TIMEOUT("timeout","Запрос к источнику истёк или был прерван. Проверьте стабильность соединения; дождитесь окончания паузы."),
        TLS("tls","Не прошло защищённое соединение с источником. Проверьте дату/время и сертификаты; не отключайте их проверку. Дождитесь окончания паузы."),
        AUTH("auth","Источник отклонил авторизацию. Проверьте учётные данные в Prowlarr и дождитесь окончания паузы."),
        RATE_LIMIT("rate_limit","Источник ограничил число запросов. Дождитесь окончания паузы; не повторяйте запросы до её завершения."),
        ACCESS_DENIED("access_denied","Источник отклонил доступ. Проверьте разрешения и правила источника; дождитесь окончания паузы."),
        UPSTREAM("upstream","Сервер источника сообщил об ошибке. Дождитесь окончания паузы и проверьте доступность позднее.");
        final String wire,action;
        Category(String wire,String action){this.wire=wire;this.action=action;}
        static int diagnosticCode(Object wire){
            for(Category c:values())if(c.wire.equals(wire))return c.ordinal();
            return 0;
        }
        void put(Map<String,Object> result){
            result.put("failureCategory",wire);
            result.put("failureEvidence",this==UNKNOWN?"unknown":"local_log");
            result.put("failureAction",action);
            // The matching terminal record attributes the operation, not
            // necessarily its actual socket endpoint (redirect or proxy).
            result.put("failureRole","unknown");
        }
    }
    /** An absent timestamp is intentionally not guessed from log recency. */
    static Instant instant(Object value){
        try{return value instanceof String?Instant.parse((String)value):null;}
        catch(Exception malformed){return null;}
    }
    static boolean fresh(Instant failure,Instant now){
        try{
            if(failure==null)return false;
            long age=Duration.between(failure,now).toMillis();
            return age>=-MATCH_MS&&age<=MAX_AGE_MS;
        }catch(Exception malformed){return false;}
    }
    /** Raw name/host are short-lived and never persisted or emitted. They are
     * optionally null if attribution cannot be made uniquely. */
    static final class Subject {
        final String name,host;
        Subject(String name,String host){
            this.name=name;this.host=host;
        }
        boolean available(){return name!=null||host!=null;}
    }
    private static boolean matchHost(String uri,String host){
        if(host==null||uri.length()>2048)return false;
        try{
            URI u=new URI(uri);
            return u.getRawUserInfo()==null&&("https".equalsIgnoreCase(u.getScheme())||"http".equalsIgnoreCase(u.getScheme()))
                &&host.equalsIgnoreCase(u.getHost());
        }catch(Exception malformed){return false;}
    }
    /** A generic DNS/SSL troubleshooting hint is deliberately NOT evidence.
     * The known terminal log templates bind name or the unique configured host. */
    private static boolean owns(JSONObject row,Subject subject){
        String m=row.optString("message","");
        if(m.length()>MAX_MESSAGE)return false;
        String n=subject.name;
        if(n!=null){
            if(m.startsWith("Request Limit reached for "+n+". Disabled for ")||
               m.startsWith("Invalid Credentials for "+n+" [")||
               m.startsWith("Cloudflare protection detected for ["+n+"],")||
               m.startsWith("Unable to connect to "+n+" at [")||
               m.startsWith(n+" HTTP request failed: [")||
               m.startsWith(n+" https://")||m.startsWith(n+" http://")||
               m.startsWith(n+" server is currently unavailable. https://")||
               m.startsWith(n+" server is currently unavailable. http://"))return true;
        }
        if(subject.host==null)return false;
        for(String prefix:Arrays.asList("Unable to connect to indexer [",
                "Unable to connect to indexer, possibly due to a timeout. [",
                "An error occurred while processing indexer feed. [")){
            if(!m.startsWith(prefix))continue;
            int end=m.indexOf(']',prefix.length());
            return end>prefix.length()&&matchHost(m.substring(prefix.length(),end),subject.host);
        }
        return false;
    }
    // HttpException's ToString appends response CONTENT. Inspect only bounded
    // exception-header lines, never arbitrary response text or help prose.
    private static final Pattern TYPED=Pattern.compile("^(?:\\s*--->\\s*)?([A-Za-z][A-Za-z0-9_.]{1,128})(?: \\([^\\r\\n)]{1,80}\\))?: (.{0,1024})$");
    private static final Pattern HTTP=Pattern.compile("^HTTP request failed: \\[([1-5][0-9]{2}):[A-Za-z][A-Za-z0-9]*\\] \\[");
    private static Category code(int code){
        if(code==429)return Category.RATE_LIMIT;
        if(code==401)return Category.AUTH;
        if(code==403||code==451)return Category.ACCESS_DENIED;
        if(code==408)return Category.TIMEOUT;
        if(code>=500&&code<=599)return Category.UPSTREAM;
        return Category.UNKNOWN;
    }
    private static Category typed(String type,String message){
        switch(type){
            case "NzbDrone.Common.Http.TooManyRequestsException":
            case "NzbDrone.Core.Indexers.Exceptions.RequestLimitReachedException": return Category.RATE_LIMIT;
            case "NzbDrone.Core.Indexers.Exceptions.IndexerAuthException": return Category.AUTH;
            case "NzbDrone.Core.Http.CloudFlare.CloudFlareProtectionException": return Category.ACCESS_DENIED;
            case "System.Security.Authentication.AuthenticationException": return Category.TLS;
            case "System.TimeoutException":
            case "System.Threading.Tasks.TaskCanceledException": return Category.TIMEOUT;
            case "NzbDrone.Common.Http.HttpException":{
                Matcher status=HTTP.matcher(message);
                return status.find()?code(Integer.parseInt(status.group(1))):Category.UNKNOWN;
            }
            case "System.Net.Sockets.SocketException":
            case "System.Net.WebException":
            case "System.Net.Http.HttpRequestException":{
                // Match only typed exception messages. Generic DNS/SSL hint
                // and arbitrary URL/body are not classified.
                String s=message.toLowerCase(Locale.ROOT);
                if(startsReason(s,"name or service not known","no such host is known",
                    "temporary failure in name resolution","no address associated with hostname",
                    "nodename nor servname provided"))return Category.DNS;
                if(startsReason(s,"connection refused","network is unreachable","no route to host",
                    "host is unreachable","connection reset by peer","a connection attempt failed"))return Category.CONNECT;
                if(startsReason(s,"connection timed out","operation timed out","the operation has timed out"))return Category.TIMEOUT;
                return Category.UNKNOWN;
            }
            default:return Category.UNKNOWN;
        }
    }
    private static boolean startsReason(String value,String... reasons){
        for(String reason:reasons)if(value.equals(reason)||value.startsWith(reason+" (")||value.startsWith(reason+"."))
            return true;
        return false;
    }
    private static Category category(JSONObject row){
        String type=row.optString("exceptionType","");
        Category direct=typed(type,"");
        if(direct!=Category.UNKNOWN)return direct;
        if(!Arrays.asList("System.Net.Http.HttpRequestException","System.Net.Sockets.SocketException",
            "System.Net.WebException","NzbDrone.Common.Http.HttpException").contains(type))return Category.UNKNOWN;
        String raw=row.optString("exception","");
        if("NzbDrone.Common.Http.HttpException".equals(type)){
            // The pinned HttpException overrides ToString() to append the
            // remote response verbatim. Only its outer first header is safe
            // evidence; never parse an apparent inner type from that content.
            String firstLine=raw.substring(0,Math.min(raw.length(),2048)).split("\\r?\\n",2)[0];
            Matcher header=TYPED.matcher(firstLine);
            return header.matches()&&type.equals(header.group(1))?typed(type,header.group(2)):Category.UNKNOWN;
        }
        // Never scan response content. Only first contiguous outer/inner
        // exception header(s) whose types are structurally present.
        int limit=Math.min(raw.length(),4096);
        String[] lines=raw.substring(0,limit).split("\\r?\\n",20);
        Category found=Category.UNKNOWN;
        boolean first=true,socketAgain=false,dnsFrame=false,headers=true;
        for(int i=0;i<lines.length&&i<19;i++){
            String line=lines[i];
            if(headers&&!line.trim().startsWith("at ")){
                // .NET can emit outer and inner exception headers on one
                // physical line, separated by " ---> ".
                for(String part:line.split("(?= ---> )")){
                    Matcher header=TYPED.matcher(part);
                    if(!header.matches()||(first&&!type.equals(header.group(1)))||
                        (!first&&!part.trim().startsWith("---> ")))return found;
                    first=false;
                    String parsedType=header.group(1),message=header.group(2);
                    Category candidate=typed(parsedType,message);
                    if(candidate!=Category.UNKNOWN){
                        if(found!=Category.UNKNOWN&&found!=candidate)return Category.UNKNOWN;
                        found=candidate;
                    }
                    // Physical Mi 8 produced EAGAIN from the DNS resolver. The
                    // message alone is ambiguous: only type + errno + DNS
                    // stack in this same exception identifies name resolution.
                    if("System.Net.Sockets.SocketException".equals(parsedType)&&
                        part.contains(" (00000001, 11): ")&&
                        startsReason(message.toLowerCase(Locale.ROOT),"resource temporarily unavailable"))
                        socketAgain=true;
                }
            }else{
                headers=false;
                if(!line.trim().startsWith("at "))break;
                if(line.trim().startsWith("at System.Net.Dns.GetHostEntryOrAddressesCore("))dnsFrame=true;
            }
        }
        if(socketAgain&&dnsFrame&&"System.Net.Http.HttpRequestException".equals(type))
            return found==Category.UNKNOWN||found==Category.DNS?Category.DNS:Category.UNKNOWN;
        return found;
    }
    static Category classify(String page,Subject subject,Instant mostRecentFailure,Instant now){
        try{
            if(subject==null||!subject.available()||!fresh(mostRecentFailure,now)||page==null||page.length()>MAX_BYTES)
                return Category.UNKNOWN;
            JSONArray rows=new JSONObject(page).optJSONArray("records");
            if(rows==null||rows.length()>MAX_ROWS)return Category.UNKNOWN;
            Category found=null;
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);
                if(!Arrays.asList("warn","error","fatal").contains(row.optString("level")))continue;
                Instant when=instant(row.opt("time"));
                if(when==null||Math.abs(Duration.between(mostRecentFailure,when).toMillis())>MATCH_MS||
                    !owns(row,subject))continue;
                Category candidate=category(row);
                // Ambiguous matches or conflicting categories fail closed.
                if(candidate==Category.UNKNOWN||found!=null&&found!=candidate)return Category.UNKNOWN;
                found=candidate;
            }
            return found==null?Category.UNKNOWN:found;
        }catch(Exception malformed){return Category.UNKNOWN;}
    }
}
