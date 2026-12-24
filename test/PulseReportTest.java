package dev.hck.homecinema;
import java.util.*;
public final class PulseReportTest {
    public static void main(String[] args){
        String input="PHONE\n10000\t1\tphone.search_result\t2\t-1\t10\n10001\t2\tphone.online_request\t6\t2000\t504\nTV\n1\t10002\t9000\t3\ttv.buffer\t2\t3000\t2\n1\t10003\t9000\t3\ttv.buffer\t2\t3000\t2\n1\t10004\t9000\t4\ttv.playquality\t1920\t1080\t0\n1\t10005\t9000\t5\ttv.quality_requested\t2160\t0\t0\n1\t10006\t9000\t6\ttv.player_phase\t5\t0\t0\nSECRET_query\n";
        assert PulseReport.analyze(input,11000,false).get("available").equals(false);
        assert PulseReport.decode("garbage").get("available").equals(false);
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
