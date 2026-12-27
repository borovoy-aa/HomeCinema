package dev.hck.homecinema;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
public final class SearchComparisonTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static Map<String,Object> sample(int input,int returned){
        Map<String,Object> m=new HashMap<>();
        m.put("status","ready");m.put("enabledSources",2);m.put("pausedSources",0);
        m.put("groups",2);m.put("responded",2);m.put("timedOut",0);
        m.put("input",input);m.put("torrentRows",input);m.put("invalid",0);m.put("duplicates",0);
        m.put("conversionFailed",0);m.put("skipped",0);m.put("returned",returned);
        m.put("query","secret fixture");m.put("items",List.of("private fixture URL"));return m;
    }
    public static void main(String[] args){
        AtomicLong clock=new AtomicLong(1000);
        SearchComparison compare=new SearchComparison(clock::get);
        String tv="tv",owner="owner",scope="scope",q="Synthetic public-domain fixture";
        var phone=compare.startPhone(tv,owner,scope,q);
        check(compare.finishPhone(phone,scope,sample(4,4)));
        check(compare.beginTv(tv,scope,q,"search",List.of())==null);
        check(compare.view(tv,"other",scope,true).get("status").equals("stale"));
        check(compare.view(tv,owner,scope,true).get("status").equals("waiting"));
        check(compare.beginTv("wrong",scope,q,"search",List.of())==null);
        check(compare.beginTv(tv,"different",q,"search",List.of())==null);
        check(compare.beginTv(tv,scope,"Wrong query","search",List.of())==null);
        clock.addAndGet(2000);
        var tvAttempt=compare.beginTv(tv,scope,q,"search",List.of());
        check(tvAttempt==phone);
        check(compare.view(tv,owner,scope,false).get("status").equals("pending"));
        check(compare.beginTv(tv,scope,q,"search",List.of())==null);
        compare.finishTv(tvAttempt,scope,sample(4,3));
        clock.addAndGet(1000);
        var result=compare.view(tv,owner,scope,false);
        check(result.get("firstDifference").equals("projection"));
        check(result.get("tvDisplay").equals("unknown"));
        check(((Map<?,?>)result.get("phone")).get("ageSeconds").equals(3L));
        check(((Map<?,?>)result.get("tvGateway")).get("ageSeconds").equals(1L));
        check(!result.toString().contains("secret")&&!result.toString().contains("private")&&!result.toString().contains(q));
        check(compare.view(tv,owner,"changed-network",false).get("status").equals("stale"));
        check(compare.view(tv,owner,scope,false).get("status").equals("stale"));
        compare.cancel(tv,owner);check(compare.view(tv,owner,scope,false).get("status").equals("stale"));
        phone=compare.startPhone(tv,owner,scope,q);compare.finishPhone(phone,scope,sample(4,4));
        compare.view(tv,owner,scope,true);
        tvAttempt=compare.beginTv(tv,scope,q,"tvsearch",List.of("1"));compare.finishTv(tvAttempt,scope,sample(3,3));
        check(compare.view(tv,owner,scope,false).get("status").equals("different_request"));
        clock.addAndGet(SearchComparison.TTL_MS);
        check(compare.view(tv,owner,scope,false).get("status").equals("stale"));
        phone=compare.startPhone(tv,owner,scope,q);
        Map<String,Object> unknown=sample(4,4);unknown.remove("enabledSources");compare.finishPhone(phone,scope,unknown);
        compare.view(tv,owner,scope,true);tvAttempt=compare.beginTv(tv,scope,q,"search",List.of());compare.finishTv(tvAttempt,scope,sample(3,3));
        check(compare.view(tv,owner,scope,false).get("firstDifference").equals("unknown"));
        phone=compare.startPhone(tv,owner,scope,q);compare.finishPhone(phone,scope,sample(4,4));
        compare.view(tv,owner,scope,true);tvAttempt=compare.beginTv(tv,scope,q,"search",List.of());
        compare.cancelTv(tv);compare.finishTv(tvAttempt,scope,sample(4,4));
        check(compare.view(tv,owner,scope,false).get("status").equals("stale"));
        System.out.println("SearchComparison: explicit one-shot pairing, exact scope/query/parameters, age, unknown, privacy and expiry passed");
    }
}
