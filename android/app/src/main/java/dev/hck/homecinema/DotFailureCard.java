package dev.hck.homecinema;

import dev.hck.diag.Journal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** A one-event projection, not a log export. No input string is copied to output.
 * Only a fixed vocabulary and coarse age class cross the sharing boundary.
 */
final class DotFailureCard {
    static final long HISTORY_MS=24*60*60*1000L;
    static final long PREVIEW_MS=15*60*1000L;
    static final int MAX_INPUT=130*1024, MAX_OUTPUT=1024;
    private final long at;
    private final String origin, code, meaning;
    private DotFailureCard(long at,String origin,String code,String meaning){
        this.at=at;this.origin=origin;this.code=code;this.meaning=meaning;
    }
    // Stable wire numbers, append only. Only explicit user operations are
    // recorded; empty searches, cancelled/stale visits and status polls are not failures.
    private static final String[] OPERATIONS={"","torrentOwnerSearch","torrentOwnerMore","torrentOwnerMetadata","torrentOwnerPrepare","onlineOwnerSearch","onlineOwnerPrepare","onlinePlaybackOffer"};
    private static final String[] STATUSES={"","tv_unready","tv_upgrade","parser_unready","route_pending","no_sources","sources_disabled","source_backoff","busy","parser_auth","parser_malformed","timeout","search_error","unavailable","torrent_unready","metadata_error","media_unavailable","online_unready","unsupported_source","partial"};
    private static final String[] ACTION_CODES={"","TORRENT_SEARCH","TORRENT_MORE","TORRENT_METADATA","TORRENT_PREPARE","ONLINE_SEARCH","ONLINE_PREPARE","ONLINE_OFFER"};
    private static final String[] STATUS_CODES={"","TV_UNREADY","TV_UPGRADE","PARSER_UNREADY","ROUTE_PENDING","NO_SOURCES","SOURCES_DISABLED","SOURCE_BACKOFF","BUSY","PARSER_AUTH","PARSER_MALFORMED","TIMEOUT","SEARCH_ERROR","UNAVAILABLE","TORRENT_UNREADY","METADATA_ERROR","MEDIA_UNAVAILABLE","ONLINE_UNREADY","UNSUPPORTED_SOURCE","PARTIAL"};
    private static final String[] STATUS_MEANINGS={"","Телевизор не готов","Требуется обновить ТВ","Служба поиска не готова","Подключение не подтверждено","Нет источников","Источники выключены","Источник на временной паузе","Операция занята","Локальная служба отклонила доступ","Некорректный ответ службы поиска","Превышено время ожидания","Ошибка поиска","Операция недоступна","Служба передачи не готова","Ошибка метаданных","Медиаматериал недоступен","Онлайн-служба не готова","Источник не поддерживается","Получен неполный результат"};
    static int[] ownerFailure(String method,Object rawStatus){
        if(!(rawStatus instanceof String))return null;
        int op=Arrays.asList(OPERATIONS).indexOf(method), reason=Arrays.asList(STATUSES).indexOf(rawStatus);
        return op>0&&reason>0?new int[]{op,reason}:null;
    }
    private static DotFailureCard event(long at,String origin,String name,long a,long b,long c){
        String code,meaning;
        switch(name){
            case "phone.cinema_failure":
                if(a<=0||a>=ACTION_CODES.length||b<=0||b>=STATUS_CODES.length||c!=0)return null;
                code=ACTION_CODES[(int)a]+"_"+STATUS_CODES[(int)b];meaning=STATUS_MEANINGS[(int)b];break;
            case "phone.search_result":
                switch((int)a){
                    case 1:code="SEARCH_UNAVAILABLE";meaning="Служба поиска недоступна";break;
                    case 2:code="SEARCH_NO_SOURCES";meaning="Нет источников";break;
                    case 3:code="SEARCH_BUSY";meaning="Поиск занят";break;
                    case 4:code="SEARCH_UPSTREAM_TIMEOUT";meaning="Источники не ответили вовремя";break;
                    case 5:code="SEARCH_API_ERROR";meaning="Сбой API поиска";break;
                    case 6:code="SEARCH_PARTIAL";meaning="Получен неполный результат";break;
                    case 7:code="SEARCH_LIST_TIMEOUT";meaning="Список источников не ответил вовремя";break;
                    case 8:code="SEARCH_LIST_ERROR";meaning="Ошибка списка источников";break;
                    case 9:code="SEARCH_BACKOFF";meaning="Источник на временной паузе";break;
                    case 10:code="SEARCH_ROUTE_RESTORED";meaning="Подключение восстановлено, результат поиска не подтверждён";break;
                    case 11:code="SEARCH_ROUTE_PENDING";meaning="Подключение ещё не подтверждено";break;
                    case 12:code="SEARCH_ACCESS_DENIED";meaning="Локальная служба отклонила доступ";break;
                    case 13:code="SEARCH_MALFORMED";meaning="Некорректный ответ службы поиска";break;
                    default:return null;
                }
                if(a<1||a>13||b< -1||b>1000000||c<0||c>300000)return null;
                break;
            case "phone.scoped_search":
                if(a<3||a==13||a>19||b< -1||b>1000000||c<0||c>300000)return null;
                switch((int)a){
                    case 3:code="SOURCE_BACKOFF";meaning="Источник временно на паузе";break;
                    case 4:code="SOURCE_STALE";meaning="Проверка устарела";break;
                    case 5:code="SOURCE_TIMEOUT";meaning="Истекло ожидание локального сервиса поиска";break;
                    case 6:code="SOURCE_ERROR";meaning="Не удалось проверить источник";break;
                    case 7:code="SOURCE_UNAVAILABLE";meaning="Источник недоступен";break;
                    case 8:code="SOURCE_NONE";meaning="Нет источников";break;
                    case 9:code="SOURCE_DISABLED";meaning="Источник выключен";break;
                    case 10:code="SOURCE_REMOVED";meaning="Источник удалён";break;
                    case 11:code="SOURCE_REFUSED";meaning="Проверка отклонена";break;
                    case 14:code="SOURCE_PAUSE_UNKNOWN";meaning="Статус паузы не подтверждён";break;
                    case 15:code="SOURCE_LOCAL_AUTH";meaning="Локальный API поиска отклонил авторизацию";break;
                    case 16:code="SOURCE_LOCAL_DENIED";meaning="Локальный API поиска отклонил доступ";break;
                    case 17:code="SOURCE_LOCAL_RATE_LIMIT";meaning="Локальный API поиска ограничил запросы";break;
                    case 18:code="SOURCE_LOCAL_SERVICE";meaning="Локальный API поиска сообщил об ошибке сервиса";break;
                    case 19:code="SOURCE_LOCAL_REJECTED";meaning="Локальный API поиска не подтвердил запрос";break;
                    default:code="SOURCE_CONTEXT_CHANGED";meaning="Изменилась сеть или состояние службы";break;
                }
                break;
            case "phone.online_request":
                if(a<2||a>10||b<0||b>300000||!(c==429||c==503||c==504))return null;
                code=c==429?"ONLINE_BUSY":c==504?"ONLINE_TIMEOUT":"ONLINE_UNAVAILABLE";
                meaning=c==429?"Служба онлайн занята":c==504?"Служба онлайн не ответила вовремя":"Служба онлайн недоступна";
                break;
            case "phone.content_attempt":
            case "phone.diag_attempt":
                if(a<1||a>999999999||c<0||c>45000||!(b==4||b==5))return null;
                code=name.equals("phone.diag_attempt")?(b==4?"SAMPLE_FAILED":"SAMPLE_UNVERIFIED"):(b==4?"ONLINE_PLAY_FAILED":"ONLINE_PLAY_UNVERIFIED");
                meaning=b==4?"Воспроизведение завершилось ошибкой":"Воспроизведение не подтверждено";
                break;
            case "phone.content_error":
                if(a<1||a>999999999||b<1||b>12||!(c==0||c>=100&&c<=599))return null;
                code="ONLINE_CONTENT_ERROR";meaning="Встроенный плеер сообщил ошибку";break;
            case "tv.media_error":
                if(a<0||a>4||b<0||b>5||c!=0||(a==0&&b==0))return null;
                switch((int)b){
                    case 1:code="TV_MEDIA_ACCESS";meaning="Плеер сообщил об ограничении доступа";break;
                    case 2:code="TV_MEDIA_TLS";meaning="Ошибка защищённого соединения плеера";break;
                    case 3:code="TV_MEDIA_NETWORK";meaning="Сетевая ошибка плеера";break;
                    case 4:code="TV_MEDIA_CODEC";meaning="Ошибка декодирования плеера";break;
                    case 5:code="TV_MEDIA_FORMAT";meaning="Формат не поддерживается плеером";break;
                    default:code="TV_MEDIA_ERROR";meaning="Плеер сообщил ошибку";break;
                }
                break;
            case "tv.request":
                if(a!=1||b<0||b>300000||!(c==408||c==424||c==502||c==504))return null;
                code=c==408?"TV_SEARCH_TIMEOUT":c==424?"TV_SEARCH_BACKOFF":c==502?"TV_SEARCH_API":"TV_SEARCH_UPSTREAM";
                meaning="ТВ не подтвердил успешный поиск";break;
            case "phone.crash":case "tv.crash":
                if(a<1||a>6)return null;
                code=a==1?"CRASH_MEMORY":"CRASH_OTHER";
                meaning=a==1?"Приложение сообщило о нехватке памяти":"Аварийное завершение приложения";break;
            default:return null;
        }
        return new DotFailureCard(at,origin,code,meaning);
    }
    static DotFailureCard latest(String snapshot,long now,long clearedThrough){
        if(snapshot==null||snapshot.length()>MAX_INPUT||snapshot.getBytes(StandardCharsets.UTF_8).length>MAX_INPUT||now<=0)return null;
        int section=0;DotFailureCard best=null;
        for(String row:snapshot.split("\n",-1)){
            if(row.equals("PHONE")||row.equals("PHONE_CUT")){section=1;continue;}
            if(row.equals("TV")||row.equals("TV_CUT")){section=2;continue;}
            if(section==0||row.length()>220)continue;
            int offset=section==2?2:0;
            String[] fields=row.split("\t",-1);
            if(fields.length!=6+offset)continue;
            if(!Journal.valid(String.join("\t",Arrays.copyOfRange(fields,offset,fields.length))))continue;
            String name=fields[offset+2];
            if(!name.startsWith(section==1?"phone.":"tv."))continue;
            try{
                long at=Long.parseLong(fields[offset]);
                if(section==2){
                    long slot=Long.parseLong(fields[0]),receipt=Long.parseLong(fields[1]);
                    // Both clocks must be within the local window. A late-sync
                    // event cannot resurrect a card the owner already cleared.
                    if(slot<1||slot>128||receipt<at||receipt>now||receipt<=clearedThrough)continue;
                }
                if(at>now||at<=clearedThrough||now-at>HISTORY_MS)continue;
                DotFailureCard candidate=event(at,section==1?"Телефон":"ТВ (ранее полученный журнал)",name,
                    Long.parseLong(fields[offset+3]),Long.parseLong(fields[offset+4]),Long.parseLong(fields[offset+5]));
                if(candidate!=null&&(best==null||candidate.at>=best.at))best=candidate;
            }catch(NumberFormatException ignored){}
        }
        return best;
    }
    long remaining(long now){return now<at?0:Math.max(0,HISTORY_MS-(now-at));}
    String text(long now,int build){
        if(now<at||now-at>HISTORY_MS)return "";
        long age=now-at;
        String bucket=age<5*60000L?"Менее 5 минут":age<60*60000L?"Менее часа":"От часа до суток";
        String text="NODE01 · карточка последней ошибки\nСхема: 1\nСборка телефона: "+(build>=1&&build<=1000000?Integer.toString(build):"Неизвестна")+
            "\nИсточник: "+origin+"\nДавность: "+bucket+"\nКод: "+code+"\nНаблюдение: "+meaning+
            "\nЭто последний распознанный сбой, а не подтверждение его текущего состояния или причины.\n";
        return text.getBytes(StandardCharsets.UTF_8).length<=MAX_OUTPUT?text:"";
    }
    /** One preview is held only in memory and may be consumed once. */
    static final class Preview {
        private String text="";
        private long start, expires;
        private String id="";
        synchronized String set(String value,long elapsed,long remaining,String token){
            clear();
            if(value.isEmpty()||remaining<=0)return "";
            text=value;start=elapsed;expires=Math.min(PREVIEW_MS,remaining);id=token;return id;
        }
        synchronized String take(String token,long elapsed){
            if(id.isEmpty()||!id.equals(token))return "";
            String result=elapsed>=start&&elapsed-start<=expires?text:"";
            clear();return result;
        }
        synchronized void discard(String token){if(id.equals(token))clear();}
        synchronized void clear(){text="";start=0;expires=0;id="";}
    }
}
