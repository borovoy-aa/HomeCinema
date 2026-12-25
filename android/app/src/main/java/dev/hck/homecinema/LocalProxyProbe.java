package dev.hck.homecinema;

import java.util.*;

/** One-shot neutral HTTPS comparison; no stored proxy, credentials, or arbitrary destinations. */
final class LocalProxyProbe {
    static final String CONTROL_HOST="dl-cdn.alpinelinux.org";
    static final String CONTROL_URL="https://"+CONTROL_HOST+"/alpine/v3.25/main/aarch64/APKINDEX.tar.gz";
    private LocalProxyProbe(){}
    static boolean stage(int stage){return stage==NetworkCheck.PROXY_DIRECT||stage==NetworkCheck.PROXY_LOCAL;}
    static int port(Object input){
        if(!(input instanceof Number))return 0;
        Number n=(Number)input;long value=n.longValue();
        return n.doubleValue()==value&&value>=1&&value<=65535?(int)value:0;
    }
    static List<String> command(int stage,int port){
        if(!stage(stage)||port(port)==0)throw new IllegalArgumentException("Invalid local proxy probe");
        // No config file, redirects, credentials, arbitrary host, or TLS overrides.
        // Explicitly clear bypass list; direct test is also explicit on a confirmed
        // plain default network. No automatic retry across routes on failure.
        List<String> args=new ArrayList<>(Arrays.asList("/usr/bin/curl","--disable","--head","--silent",
            "--output","/dev/null","--write-out",NetworkCheck.CURL_FORMAT,
            "--connect-timeout","2","--max-time","4","--proto","=https","--proxy",
            stage==NetworkCheck.PROXY_LOCAL?"socks5h://127.0.0.1:"+port:"",
            "--noproxy","",CONTROL_URL));
        return Collections.unmodifiableList(args);
    }
    static String compare(NetworkCheck direct,NetworkCheck local){
        if(NetworkCheck.success(direct)&&NetworkCheck.success(local))
            return "Alpine ответил напрямую и через SOCKS5. Необходимость прокси не подтверждена.";
        if(NetworkCheck.failed(direct)&&NetworkCheck.success(local))
            return "Alpine ответил через SOCKS5, прямой запрос дал ошибку. Подтверждён только этот маршрут к контрольному узлу.";
        if(NetworkCheck.success(direct)&&NetworkCheck.failed(local))
            return "Прямой запрос успешен; SOCKS5 не подтвердил доступ. Не подключайте прокси к источникам по этому результату.";
        if(NetworkCheck.failed(direct)&&NetworkCheck.failed(local))
            return "Оба запроса дали ошибки. Работоспособность SOCKS5 не подтверждена.";
        return "Сравнение маршрутов не завершено. Смотрите причины ниже.";
    }
}
