package dev.hck.homecinema;

import java.util.LinkedHashMap;
import java.util.Map;

/** Read-only, privacy-safe projection of existing supervisor evidence. Ready
 * means local API health, never Internet, indexer results, or playable video. */
final class RuntimeReadiness {
    private RuntimeReadiness(){}
    static Map<String,Object> row(String status,String detail){
        Map<String,Object> row=new LinkedHashMap<>();row.put("status",status);row.put("detail",detail);return row;
    }
    static String status(Map<String,Object> row){return (String)row.get("status");}
    static Map<String,Object> hub(boolean requested,boolean active,boolean initialized,boolean ready,String detail){
        if(!active)return row("stopped",requested?"Запуск запрошен, но служба NODE01 не работает. Запустите сервер.":"Сервер NODE01 выключен. Запустите его.");
        if(!initialized)return row("starting","Сервер NODE01 готовится к запуску.");
        switch(ServerNotice.gateway(ready,detail)){
            case READY:return row("ready","Локальная служба NODE01 отвечает.");
            case WAIT_NETWORK:return row("wait_network","Нет домашней сети. Подключите телефон к Wi-Fi.");
            case STARTING:return row("starting","Сервер NODE01 запускается.");
            case FAILED:return row("error","Локальный HTTPS-сервер не отвечает.");
            default:return row("starting","Готовность локального сервера ещё не подтверждена.");
        }
    }
    static Map<String,Object> guest(boolean installed,boolean prepared,boolean preparing){
        if(installed&&prepared)return row("ready","Linux-среда установлена и запуск подтверждён.");
        if(preparing)return row("preparing","Linux-среда готовится. Дождитесь завершения.");
        if(!installed)return row("missing","Linux-среда не установлена. Она готовится при запуске поиска или онлайн-модуля.");
        return row("unverified","Linux-среда установлена, но запуск в этой сессии ещё не подтверждён.");
    }
    static Map<String,Object> parser(boolean active,boolean initialized,boolean requested,boolean waitingNetwork,
                                      boolean ready,boolean busy,boolean pending,boolean deferred,String diagnostic){
        if(!active)return row("stopped","Сервер NODE01 выключен.");
        if(!initialized)return row("starting","Читаем настройки поиска.");
        if(!requested)return row("disabled","Поиск выключен в профиле. Включите поиск в разделе «Кино».");
        if(ready)return row("ready","Локальный API поиска Prowlarr отвечает.");
        if(waitingNetwork)return row("wait_network","Поиск ожидает домашнюю сеть.");
        switch(ServerNotice.parser(true,true,false,-1,busy,pending,deferred,diagnostic)){
            case FAILED:return row("error","Поиск не готов: "+diagnostic+".");
            case DEFERRED:return row("deferred","Защита ресурсов отложила запуск поиска.");
            case STARTING:return row("starting",!busy||"Выключен".equals(diagnostic)?"Поиск ожидает запуска.":"Подготовка поиска: "+diagnostic+".");
            default:return row("error","Поиск запрошен, но его запуск не подтверждён. Повторите запуск поиска.");
        }
    }
    static Map<String,Object> torrent(boolean active,boolean initialized,boolean waitingNetwork,
                                       boolean ready,boolean running,boolean deferred,String detail){
        if(!active)return row("stopped","Сервер NODE01 выключен.");
        if(!initialized)return row("starting","TorrServer готовится к запуску.");
        if(waitingNetwork)return row("wait_network","TorrServer ожидает домашнюю сеть.");
        if(ready)return row("ready","Локальный API TorrServer отвечает.");
        if(!running&&(detail.startsWith("Процесс запущен")||detail.startsWith("Процесс работает")))return row("error","Процесс TorrServer завершился; дождитесь проверки или повторите запуск.");
        switch(ServerNotice.torrent(true,false,running,deferred,detail)){
            case FAILED:return row("error",detail.startsWith("API недоступен")?
                "API передачи не отвечает. Процесс сохранён, чтобы не прервать возможное воспроизведение.":
                detail.startsWith("Мало места")?"Недостаточно места для запуска. Освободите место.":"Не удалось запустить TorrServer. Повторите запуск в разделе «Кино».");
            case DEFERRED:return row("deferred","Защита ресурсов отложила запуск TorrServer.");
            case STARTING:return row("starting","Процесс TorrServer запускается; ответ локального API ещё не подтверждён.");
            default:return row("starting","TorrServer ещё не подтвердил запуск.");
        }
    }
    static Map<String,Object> online(boolean active,boolean initialized,boolean requested,boolean waitingNetwork,
                                     boolean ready,boolean busy,boolean deferred,String detail){
        if(!active)return row("stopped","Сервер NODE01 выключен.");
        if(!initialized)return row("starting","Читаем настройки онлайн-модуля.");
        if(!requested)return row("disabled","Онлайн выключен в настройках кинотеатра.");
        if(waitingNetwork)return row("wait_network","Онлайн ожидает домашнюю сеть.");
        switch(ServerNotice.online(true,true,ready,busy,deferred,detail)){
            case READY:return row("ready","Локальный онлайн-модуль отвечает. Источники и запуск видео не проверены.");
            case FAILED:return row("error","Онлайн-модуль не запустился. Откройте настройки кинотеатра.");
            case DEFERRED:return row("deferred","Защита ресурсов отложила запуск онлайн-модуля.");
            case STARTING:return row("starting","Онлайн-модуль запускается.");
            default:return row("unverified","Ответ онлайн-модуля ещё не подтверждён.");
        }
    }
    static Map<String,Object> tv(int fresh,int linked){
        int count=Math.max(0,linked),recent=Math.min(count,Math.max(0,fresh));
        Map<String,Object> result;
        if(count==0)result=row("unverified","Нет привязанных телевизоров.");
        else if(recent==0)result=row("unverified","Ни один привязанный ТВ недавно не ответил. Проверьте связь в разделе «ТВ».");
        else if(recent<count)result=row("partial","Недавно ответили "+recent+" из "+count+" ТВ. Воспроизведение отдельно не проверено.");
        else result=row("recent","Недавно ответили "+recent+" из "+count+" ТВ. Воспроизведение отдельно не проверено.");
        result.put("linked",count);result.put("recent",recent);return result;
    }
    static String torrentReason(Map<String,Object> row){
        switch(status(row)){
            case "stopped":return "server_stopped";
            case "disabled":return "server_disabled";
            case "wait_network":return "wait_network";
            case "starting":return "server_starting";
            case "deferred":return "server_deferred";
            case "ready":return "";
            default:return "server_unhealthy";
        }
    }
}
