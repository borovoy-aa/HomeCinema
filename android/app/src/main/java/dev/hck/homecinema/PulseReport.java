package dev.hck.homecinema;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** One format for phone and private LAN panel. Rust owns the classification;
 * Java translates only fixed numeric kinds into presentation labels. */
final class PulseReport {
    private static final String[] ROUTES={"","Поиск","online.js","Список онлайн-источников","Life events","Внешние ID","Поиск онлайн","VK","Rutube","Rutube (воспроизведение)","Неизвестный маршрут","LAN-тест"};
    private static final String[] CATS={"","network","search","online","playback","resources","tests"};
    private static final String[] HEALTH={"Температура батареи","Тепловое состояние Android","Свободная RAM","Свободный диск","Заряд","CPU NODE01"};
    private static boolean usable;
    static{try{System.loadLibrary("node_metrics");usable=true;}catch(LinkageError|SecurityException e){usable=false;}}
    private static native byte[] analyzeNative(byte[] input,long now);
    static Map<String,Object> unavailable(String reason){
        Map<String,Object> m=new LinkedHashMap<>();m.put("available",false);m.put("reason",reason);return m;
    }
    static Map<String,Object> analyze(String input,long now,boolean enabled){
        if(!enabled)return unavailable("Rust отключён. Полный журнал доступен отдельно.");
        if(!usable||input==null)return unavailable("Движок анализа недоступен. Полный журнал сохранён.");
        try{
            byte[] data=input.getBytes(StandardCharsets.UTF_8);
            if(data.length<1||data.length>132000)return unavailable("Снимок журнала превышает лимит.");
            byte[] out=analyzeNative(data,now);
            if(out==null||out.length>24576)return unavailable("Не удалось разобрать снимок журнала.");
            return decode(new String(out,StandardCharsets.UTF_8));
        }catch(LinkageError|RuntimeException e){return unavailable("Движок анализа недоступен. Полный журнал сохранён.");}
    }
    private static String dispatch(long code){return code==1?"Локальный поиск не отправлялся":code==2?"Локальный поиск вызван; внешний запрос не подтверждён":"Факт локального поиска неизвестен";}
    private static String time(long ms){return ms>=1000?String.format(Locale.ROOT,"%.1f с",ms/1000.0):ms+" мс";}
    private static String route(long a){return a>0&&a<ROUTES.length?ROUTES[(int)a]:"Неизвестный маршрут";}
    private static String http(long c){
        if(c==429)return "занято (429)";
        if(c==504)return "тайм-аут (504)";
        if(c==503)return "сервис недоступен (503)";
        return c>=100&&c<=599?"HTTP "+c:"запрос не завершён";
    }
    // Gateway meanings of synthetic search status codes are confined to the TV
    // search route. Direct media and upstream HTTP replies use generic meanings.
    private static String tvRequestHttp(long route,long status){
        if(route==1){
            if(status==206)return "частичный ответ";
            if(status==408)return "ТВ не получил ответ NODE01 (408)";
            if(status==424)return "источники приостановлены Prowlarr (424)";
            if(status==502)return "ошибка поискового API (502)";
        }
        return http(status);
    }
    private static String health(long warning,long critical){
        List<String> labels=new ArrayList<>();
        for(int i=0;i<HEALTH.length;i++){long bit=1L<<i;if(((warning|critical)&bit)!=0)labels.add(HEALTH[i]+((critical&bit)!=0?" (критично)":""));}
        return labels.isEmpty()?"Нет предупреждений по доступным датчикам":String.join(" · ",labels);
    }
    private static String services(long mask){
        if((mask&1)==0)return "Сервер остановлен";
        List<String> active=new ArrayList<>();String[] names={"HTTPS","TorrServer","Prowlarr","Lampac"};
        for(int i=0;i<4;i++)if((mask&(2L<<i))!=0)active.add(names[i]);
        return active.isEmpty()?"Нет готовых сервисов":"Готовы: "+String.join(", ",active);
    }
    private static Map<String,Object> entry(long[] v){
        long at=v[0],slot=v[1],kind=v[2],cat=v[3],level=v[4],a=v[5],b=v[6],c=v[7];
        if(at<=0||slot<0||slot>128||cat<1||cat>=CATS.length||level<0||level>2)return null;
        String title,detail;
        switch((int)kind){
            case 1:title="Состояние сервера";detail=services(a);break;
            case 2:title=a==1?"Связь ТВ восстановлена":"ТВ потерял связь";detail="Событие получено сервером позднее; это не замер интернета.";break;
            case 3:title="Локальная скорость";detail=String.format(Locale.ROOT,"%.1f Мбит/с · setup %s · тест 8 МиБ",(a*8.0)/(b*1000.0),time(c));break;
            case 4:title="Запрос ТВ · "+route(a);detail=tvRequestHttp(a,c)+" · "+time(b);break;
            case 5:
                String[] labels={"Поиск завершён","Парсер не готов","Нет доступных индексеров","Поиск занят","Поисковый API: тайм-аут всех групп","Ошибка поискового API Prowlarr","Частичный поиск","Локальный API: тайм-аут списка источников","Локальный API: ошибка списка источников","Источники приостановлены Prowlarr","Подключение восстановлено; поиск не запускался","Подключение требует восстановления","Локальный API: отказ в доступе","Локальный API: некорректный ответ"};
                if(a<0||a>=labels.length)return null;
                title=a==0&&b==0?"Поиск пустой":labels[(int)a];
                detail=(a==0||a==6?"Получено "+b+" результатов · ":"")+time(c);break;
            case 6:title="Онлайн · "+route(a);detail=http(c)+" · "+time(b);break;
            case 7:title=a==1?"Запуск видео":a==2?"Буферизация":"Перемотка";
                detail=c==2?"Завершено за "+time(b):c==1?"Началось":"Прервано через "+time(b);
                if(c==2&&level>0)detail+=" · долгий этап, причина не определена";break;
            case 8:title="Фактический размер видео";detail=a+" × "+b+" · сообщено встроенным плеером";break;
            case 9:title="Запрошенное качество";detail=a>0?a+"p · не фактическое разрешение":"Неизвестно";break;
            case 10:
                String[] phases={"","Плеер создан","Плеер стартовал","Плеер готов","Плеер закрыт","Внешний плеер"};
                if(a<1||a>=phases.length)return null;title=phases[(int)a];detail=a==5?"Фактические кадры внешнего плеера не измеряются":"Событие встроенного плеера";break;
            case 11:title="Ошибка воспроизведения";detail="Код media: "+c;break;
            case 12:title=level==2?"Критические ресурсы":level==1?"Ресурсы под нагрузкой":"Состояние ресурсов";detail=health(a,b);break;
            case 13:title=a==1?"Начало теста":"Конец теста";detail="Ручная отметка · свежих ТВ: "+c;break;
            case 14:title="Синтетический видеотест";detail=a+"p · "+http(c)+" · "+time(b);break;
            case 15:title="Пропуски журнала";detail="Потеряно событий: "+a;break;
            case 16:title="Ответы поискового API";detail="Групп "+b+"/"+a+" · тайм-ауты "+c+" · ошибки/занято "+(a-b-c);break;
            case 17:title="Ответ Prowlarr · группа "+a;detail=http(b)+" · "+time(c);break;
            case 18:title="Состояние источников Prowlarr";detail=b<0?"Статус не получен":"Приостановлено "+b+" из "+a;break;
            case 19:
                String[] engines={"","HTML video","HLS.js","HLS parser/native","DASH","MPEG TS","Встроенный"};
                String[] formats={"Не определён","Прямой поток","HLS","DASH"};
                if(a<1||a>=engines.length||b<0||b>=formats.length)return null;
                title="Маршрут воспроизведения";detail=engines[(int)a]+" · "+formats[(int)b]+((c&1)!=0?" · внешний origin":"");break;
            case 20:
                String[] reasons={"Причина не определена","CORS / доступ","TLS / безопасность","Сеть","Кодек / декодирование","Неподдерживаемый формат"};
                if(b<0||b>=reasons.length)return null;
                title="Ошибка HTML video";detail="Код "+a+" · "+reasons[(int)b];break;
            case 21:title="Запрос медиаданных";detail=a<0?"Сетевая ошибка "+a:http(a);break;
            case 22:title="Ошибка WebView при воспроизведении";detail=a==1?"CORS / доступ":a==2?"TLS / безопасность":a==3?"Сеть":"Декодирование / формат";break;
            case 26:
                if(a<1||a>2||b<1||b>6)return null;
                title="DNS через HTTPS · "+(a==1?"Cloudflare":"Google");
                String[] doh={"","A-ответ получен","Нет A-ответа","HTTP ошибка","Сетевая ошибка","Некорректный ответ","Не проверено"};
                detail=doh[(int)b]+(b==2?" · DNS код "+c:b==3?" · HTTP "+c:"");break;
            case 24:
                String[] p2pLabels={"Текущая сеть","Вариант A","Вариант B"};
                String[] p2p={"","Нет активной раздачи","Несколько раздач","Замер завершён","Изменились условия","Нет собственного TorrServer","Ошибка API","Прервано"};
                if(a<0||a>=p2pLabels.length||b<1||b>=p2p.length)return null;
                title="Замер P2P · "+p2pLabels[(int)a];detail=p2p[(int)b]+(b==3?" · "+time(c):"");break;
            case 25:title="Наблюдаемые полезные P2P-данные";detail=a+" КиБ · "+time(b)+" · пиры "+c;break;
            case 23:
                if(a==0){title="Сеть Linux · политика DNS";detail=GuestDnsPlan.blocked((int)b).label();}
                else{
                    String[] stages={"","Android DNS","Android HTTPS","Linux DNS","Linux HTTPS","Linux IPv4 HTTPS","Linux IPv6 HTTPS","Android independent HTTPS","Linux independent HTTPS","Linux direct comparison","Linux local SOCKS5"};
                    if(a<1||a>=stages.length)return null;
                    title="Проверка сети · "+stages[(int)a];detail=new NetworkCheck((int)a,(int)b,(int)c).description();
                }
                break;
            case 27:
                String[] searchLabels={"","Проверка поиска завершена","Пустой ответ","Поиск на паузе","Состояние устарело","Тайм-аут поиска","Ошибка поиска","Сервис недоступен","Источников нет","Источник выключен","Источник удалён","Проверка отклонена","Сеть или сервис изменились","Пауза завершена","Статус паузы неизвестен","Локальный API: ошибка авторизации","Локальный API: доступ запрещён","Локальный API: ограничение частоты","Локальный API: сервис недоступен","Локальный API: запрос отклонён"};
                if(slot!=0||cat!=2||a<1||a>=searchLabels.length||b< -1||b>10000||c<0||c>600000)return null;
                title=searchLabels[(int)a];detail=(a==1&&b>=0?"Получено результатов: "+b+" · ":a==13?"Поиск не запускался · ":"")+time(c);break;
            case 28:
                String[] failureLabels={"Причина не подтверждена","DNS не определил адрес","Ошибка соединения","Тайм-аут","TLS / сертификат","Авторизация","Ограничение частоты","Отказ в доступе","Ошибка внешней службы"};
                if(slot!=0||cat!=2||a<0||a>=failureLabels.length||b<0||b>2||c!=0)return null;
                title="Причина паузы · "+failureLabels[(int)a];detail=dispatch(b);break;
            case 29:
                String[] preflightLabels={"","Защищённое соединение подтверждено","Адрес не получен","Удалённое TCP-соединение не установлено","TLS-соединение не подтверждено","Сертификат не подтверждён","Причина не подтверждена","Условия изменились","Проверка не завершена вовремя"};
                if(slot!=0||cat!=2||a<1||a>=preflightLabels.length||b<0||b>8||c<0||c>2)return null;
                title="Проверка подключения · "+preflightLabels[(int)a];detail="Завершено проб: "+b+" · "+dispatch(c);break;
            default:return null;
        }
        Map<String,Object> e=new LinkedHashMap<>();e.put("at",at);e.put("slot",slot);e.put("category",CATS[(int)cat]);e.put("level",level);e.put("title",title);e.put("detail",detail);return e;
    }
    static Map<String,Object> decode(String raw){
        try{
            String[] rows=raw.split("\\n");String[] header=rows[0].split("\\t",-1);
            if(header.length!=8||!header[0].equals("PULSE1")||rows.length>81)return unavailable("Некорректный результат анализа.");
            long now=Long.parseLong(header[1]),first=Long.parseLong(header[2]),count=Long.parseLong(header[3]),warnings=Long.parseLong(header[4]),errors=Long.parseLong(header[5]);
            if(now<=0||first<0||first>now||count<0||warnings<0||errors<0||warnings+errors>count)return unavailable("Некорректный результат анализа.");
            List<Map<String,Object>> events=new ArrayList<>();
            for(int i=1;i<rows.length;i++){
                String[] cols=rows[i].split("\\t",-1);if(cols.length!=8)continue;
                long[] v=new long[8];for(int j=0;j<8;j++)v[j]=Long.parseLong(cols[j]);
                if(v[0]>now||v[0]<now-3600000)continue;
                Map<String,Object> e=entry(v);if(e!=null)events.add(e);
            }
            Map<String,Object> result=new LinkedHashMap<>();result.put("available",true);result.put("backend","rust");result.put("at",now);result.put("first",first);
            result.put("observations",count);result.put("warnings",warnings);result.put("errors",errors);result.put("sourceCut","1".equals(header[6]));result.put("rowsCut","1".equals(header[7]));
            result.put("events",events);return result;
        }catch(RuntimeException e){return unavailable("Некорректный результат анализа.");}
    }
}
