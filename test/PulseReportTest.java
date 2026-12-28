package dev.hck.homecinema;
import java.util.*;
public final class PulseReportTest {
    private static void reviewSearchCodes(boolean nativeAvailable){
        String[] ordinary={"Подключение восстановлено; поиск не запускался","Подключение требует восстановления",
            "Локальный API: отказ в доступе","Локальный API: некорректный ответ"};
        String[] scoped={"Статус паузы неизвестен","Локальный API: ошибка авторизации","Локальный API: доступ запрещён",
            "Локальный API: ограничение частоты","Локальный API: сервис недоступен","Локальный API: запрос отклонён"};
        StringBuilder rows=new StringBuilder("PULSE1\t11000\t10000\t10\t3\t7\t0\t0\n");
        StringBuilder input=new StringBuilder("PHONE\n");
        int seq=0;
        for(int i=0;i<ordinary.length;i++){
            int at=10000+seq,code=10+i;seq++;
            rows.append(at).append("\t0\t5\t2\t2\t").append(code).append("\t-1\t15\n");
            input.append(at).append('\t').append(seq).append("\tphone.search_result\t").append(code).append("\t-1\t15\n");
        }
        for(int i=0;i<scoped.length;i++){
            int at=10000+seq,code=14+i;seq++;
            rows.append(at).append("\t0\t27\t2\t2\t").append(code).append("\t-1\t15\n");
            input.append(at).append('\t').append(seq).append("\tphone.scoped_search\t").append(code).append("\t-1\t15\n");
        }
        Set<String> expected=new HashSet<>(Arrays.asList(ordinary));expected.addAll(Arrays.asList(scoped));
        checkTitles(PulseReport.decode(rows.toString()),expected);
        if(nativeAvailable)checkTitles(PulseReport.analyze(input.toString(),11000,true),expected);
        // Reject unknown future numeric codes rather than assigning a false label.
        Map<String,Object> bad=PulseReport.decode("PULSE1\t11000\t10000\t2\t0\t2\t0\t0\n10000\t0\t5\t2\t2\t14\t-1\t15\n10001\t0\t27\t2\t2\t20\t-1\t15\n");
        assert ((List<?>)bad.get("events")).isEmpty();
    }
    private static void checkTitles(Map<String,Object> result,Set<String> expected){
        assert result.get("available").equals(true):result;
        List<?> events=(List<?>)result.get("events");
        Set<String> titles=new HashSet<>();
        for(Object event:events)titles.add(((Map<?,?>)event).get("title").toString());
        assert events.size()==10&&titles.equals(expected):result;
        assert !result.toString().contains("SECRET");
    }
    public static void main(String[] args){
        reviewSearchCodes(args.length>0);
        String input="PHONE\n10000\t1\tphone.search_result\t2\t-1\t10\n10001\t2\tphone.online_request\t6\t2000\t504\nTV\n1\t10002\t9000\t3\ttv.buffer\t2\t3000\t2\n1\t10003\t9000\t3\ttv.buffer\t2\t3000\t2\n1\t10004\t9000\t4\ttv.playquality\t1920\t1080\t0\n1\t10005\t9000\t5\ttv.quality_requested\t2160\t0\t0\n1\t10006\t9000\t6\ttv.player_phase\t5\t0\t0\nSECRET_query\n";
        assert PulseReport.analyze(input,11000,false).get("available").equals(false);
        assert PulseReport.decode("garbage").get("available").equals(false);
        String fixture="PULSE1\t11000\t10000\t4\t1\t3\t0\t0\n"+
            "10000\t1\t4\t2\t2\t1\t100\t502\n"+
            "10001\t1\t4\t3\t2\t7\t100\t502\n"+
            "10002\t1\t21\t4\t2\t408\t1\t0\n"+
            "10003\t1\t4\t2\t1\t1\t100\t206\n";
        List<?> decoded=(List<?>)PulseReport.decode(fixture).get("events");
        assert decoded.size()==4;
        assert ((Map<?,?>)decoded.get(0)).get("detail").toString().contains("поискового API");
        assert !((Map<?,?>)decoded.get(1)).get("detail").toString().contains("поискового API");
        assert ((Map<?,?>)decoded.get(2)).get("detail").toString().equals("HTTP 408");
        assert ((Map<?,?>)decoded.get(3)).get("detail").toString().contains("частичный");
        String scoped="PULSE1\t11000\t10000\t3\t1\t2\t0\t0\n"+
            "10000\t0\t27\t2\t1\t3\t-1\t15\n"+
            "10001\t0\t28\t2\t2\t1\t1\t0\n"+
            "10002\t0\t29\t2\t2\t3\t1\t1\n";
        List<?> scopeEvents=(List<?>)PulseReport.decode(scoped).get("events");
        assert scopeEvents.size()==3;
        assert ((Map<?,?>)scopeEvents.get(0)).get("title").equals("Поиск на паузе");
        assert ((Map<?,?>)scopeEvents.get(1)).get("title").toString().contains("DNS");
        assert ((Map<?,?>)scopeEvents.get(2)).get("detail").toString().contains("Локальный поиск не отправлялся");
        Map<String,Object> report=PulseReport.analyze(input,11000,true);
        if(args.length==0){assert report.get("available").equals(false);return;}
        assert report.get("available").equals(true);
        assert report.get("observations").equals(6L)&&report.get("warnings").equals(2L)&&report.get("errors").equals(1L):report;
        assert !report.toString().contains("SECRET");
        List<?> events=(List<?>)report.get("events");
        assert events.size()==6;
        assert ((Map<?,?>)events.get(0)).get("title").equals("Внешний плеер");
        assert ((Map<?,?>)events.get(1)).get("detail").toString().contains("не фактическое");
        assert ((Map<?,?>)events.get(2)).get("detail").toString().contains("1920 × 1080");
        assert ((Map<?,?>)events.get(3)).get("at").equals(10002L);
        assert report.toString().contains("Нет доступных индексеров")&&report.toString().contains("тайм-аут");
        System.out.println("NODE Pulse native report: evidence categories, received time, dedup, quality, unknown external player, redacted");
    }
}
