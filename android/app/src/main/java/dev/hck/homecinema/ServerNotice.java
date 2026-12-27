package dev.hck.homecinema;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Pure, bounded projection of observed supervisor states into the notification.
 * Never displays raw process output, searches, URLs, TV names or credentials. */
final class ServerNotice {
    enum State { READY, STARTING, WAIT_NETWORK, FAILED, OFF, UNKNOWN, DEFERRED, NO_SOURCES, SOURCES_UNKNOWN }
    final String title,collapsed,footer,route;
    final List<String> rows;
    private ServerNotice(String title,String collapsed,String footer,String route,String... rows){
        this.title=title;this.collapsed=collapsed;this.footer=footer;this.route=route;
        this.rows=Collections.unmodifiableList(Arrays.asList(rows));
    }
    static ServerNotice startup(){
        return new ServerNotice("Станция запускается","Проверяем сеть и настройки","","station",
            "Подключение: проверяем домашнюю сеть","Модули: читаем настройки");
    }
    static State gateway(boolean ready,String status){
        if(starts(status,"Не удалось открыть HTTPS","HTTPS: лимит повторов","Ошибка проверки сервера"))return State.FAILED;
        if(ready)return State.READY;
        if("Ожидаем домашнюю сеть".equals(status))return State.WAIT_NETWORK;
        if(starts(status,"Запуск сервера","Подключаемся к домашней сети","Ожидаем завершение"))return State.STARTING;
        return State.UNKNOWN;
    }
    static State torrent(boolean network,boolean ready,boolean running,boolean deferred,String status){
        if(!network)return State.WAIT_NETWORK;
        if(ready)return State.READY;
        if(starts(status,"Ошибка запуска","API недоступен","Мало места"))return State.FAILED;
        if(starts(status,"Ожидаем восстановление"))return State.STARTING;
        if(deferred&&!running)return State.DEFERRED;
        if(running||starts(status,"Процесс запущен","Процесс работает"))return State.STARTING;
        return State.UNKNOWN;
    }
    static State parser(boolean wanted,boolean network,boolean ready,int enabled,boolean busy,boolean pending,boolean deferred,String diagnostic){
        if(!wanted)return State.OFF;
        if(!network)return State.WAIT_NETWORK;
        if(ready)return enabled<0?State.SOURCES_UNKNOWN:enabled==0?State.NO_SOURCES:State.READY;
        if(starts(diagnostic,"API временно не отвечает","Ошибка запуска","Linux не запустился","Prowlarr:","Установка Prowlarr не завершена",
            "Освободите","Порт","Wi-Fi не предоставил DNS","DNS Linux:","Повреждён Alpine","Незавершённая Linux-среда","Неизвестная ошибка среды"))return State.FAILED;
        if(pending&&deferred&&!busy)return State.DEFERRED;
        if(busy||pending)return State.STARTING;
        return State.UNKNOWN;
    }
    static State online(boolean wanted,boolean network,boolean ready,boolean busy,boolean deferred,String status){
        if(!wanted)return State.OFF;
        if(!network)return State.WAIT_NETWORK;
        if(ready)return State.READY;
        if(starts(status,"Нужно не менее","ASP.NET 10:","ASP.NET 10 не установлен","Порт локальной пробы занят",
            "Онлайн:","DNS Linux:","Lampac:","Lampac остановился"))return State.FAILED;
        if(deferred&&!busy)return State.DEFERRED;
        if(busy)return State.STARTING;
        return State.UNKNOWN;
    }
    static State panel(boolean wanted,boolean network,boolean ready,String status){
        if(!wanted)return State.OFF;
        if(!network)return State.WAIT_NETWORK;
        if(ready)return State.READY;
        if(starts(status,"Не удалось","HTTPS работает · продление сертификата не удалось"))return State.FAILED;
        if(starts(status,"Готовим отдельный HTTPS","Продлеваем сертификат HTTPS"))return State.STARTING;
        return State.UNKNOWN;
    }
    private static boolean starts(String value,String... prefixes){
        if(value==null)return false;
        for(String prefix:prefixes)if(value.startsWith(prefix))return true;
        return false;
    }
    private static boolean needsAttention(State state){return state==State.FAILED||state==State.UNKNOWN||state==State.NO_SOURCES||state==State.SOURCES_UNKNOWN;}
    private static String describe(State s){
        switch(s){
            case READY:return "API готов";
            case STARTING:return "подготовка";
            case WAIT_NETWORK:return "ожидание сети";
            case FAILED:return "недоступен";
            case OFF:return "выключен";
            case DEFERRED:return "запуск отложен";
            case SOURCES_UNKNOWN:return "API отвечает, источники не проверены";
            case NO_SOURCES:return "нет включённых источников";
            default:return "не подтверждено";
        }
    }
    static ServerNotice project(State network,State torrent,State parser,int enabledSources,State online,State panel,int tvFresh,int tvLinked,boolean guard){
        int linked=Math.max(0,tvLinked),fresh=Math.min(linked,Math.max(0,tvFresh));
        String tv=linked==0?"Нет привязанных ТВ":"ТВ недавно: "+fresh+"/"+linked;
        State[] modules={torrent,parser,online,panel};
        int expected=0,ready=0;boolean attention=false,starting=false,paused=false;
        for(State module:modules){
            if(module==State.OFF)continue;
            expected++;if(module==State.READY)ready++;
            attention|=needsAttention(module);starting|=module==State.STARTING||module==State.WAIT_NETWORK;
            paused|=module==State.DEFERRED;
        }
        String title;
        if(network==State.WAIT_NETWORK)title="Ожидаем домашнюю сеть";
        else if(network==State.FAILED||network==State.UNKNOWN)title="Нужна проверка связи";
        else if(network==State.STARTING)title="Станция запускается";
        else if(parser==State.NO_SOURCES)title="Поиск без источников";
        else if(parser==State.SOURCES_UNKNOWN)title="Источники не проверены";
        else if(attention)title="Нужна проверка модулей";
        else if(paused)title="Запуски приостановлены";
        else if(starting)title="Модули запускаются";
        else title="Станция доступна";
        String connection=network==State.READY?"Сеть: готова":
            network==State.WAIT_NETWORK?"Сеть: нет связи":network==State.STARTING?"Сеть: подключаемся":"Сеть: не подтверждена";
        String search=describe(parser)+(parser==State.READY&&enabledSources>0?" · источников "+enabledSources:"");
        String panelText=panel==State.READY?"HTTPS готов":describe(panel);
        String summary=tv+" · модули "+ready+"/"+expected;
        if(network==State.READY && parser==State.NO_SOURCES)summary="Кино → Выбрать источники поиска";
        if(network==State.READY && parser==State.SOURCES_UNKNOWN)summary="Откройте «Кино» и проверьте источники";
        String route=network!=State.READY?"station":needsAttention(parser)?"sources":
            needsAttention(torrent)||needsAttention(online)||guard?"station":
            needsAttention(panel)?"browser":linked>fresh?"televisions":"home";
        return new ServerNotice(title,summary,
            guard?"Защита ресурсов: новые запуски отложены":"Воспроизведение проверяется отдельно",route,
            connection+" · "+tv,
            "Торренты: "+describe(torrent),
            "Поиск: "+search,
            "Онлайн: "+describe(online),
            "Веб-панель: "+panelText);
    }
    /** Selected display name is private notification content only. No raw
     * network addresses or credentials are derived from the link. */
    ServerNotice withSelected(String label,long ageMs,String lastTime,boolean allPaused){
        if(label==null||label.trim().isEmpty())return this;
        String name=label.replaceAll("[\\p{Cc}\\p{Cf}]"," ").trim();
        if(name.length()>60)name=name.substring(0,60);
        if(name.isEmpty())return this;
        boolean recent=ageMs>=0&&ageMs<=150000;
        String device=name+(recent?" на связи":lastTime!=null&&!lastTime.isEmpty()?" · ответ в "+lastTime:" · нет ответа");
        String next=route;
        String problem=route.equals("station")?"проверьте сервер":route.equals("sources")?"проверьте поиск":
            route.equals("browser")?"проверьте веб-панель":!recent?"проверьте связь":"";
        if(allPaused&&!route.equals("station")){problem="поиск на паузе";next="sources";}
        else if(!recent&&"home".equals(next))next="televisions";
        return new ServerNotice(title,problem.isEmpty()?device:device+" · "+problem,footer,next,rows.toArray(new String[0]));
    }
    String signature(String publicMetrics){
        return title+"|"+collapsed+"|"+footer+"|"+route+"|"+String.join("|",rows)+"|"+publicMetrics;
    }
}
