package dev.hck.homecinema;

import java.io.IOException;
import java.util.*;

/** Offline, no Android Wi-Fi data or external requests. */
public final class RouteMemoryTest {
    static final long NOW=1800000000000L;
    static final byte[] KEY=new byte[32];
    static final String SSID="Fixture home",BSSID="aa:bb:cc:dd:ee:01";
    static final class Memory implements RouteMemory.Store{
        String value="";int writes;
        public String read(){return value;}
        public void write(String raw){writes++;value=raw;}
    }
    static Map<String,Object> result(int id,int profile,int count,int inline,String status){
        Map<String,Object> r=new LinkedHashMap<>();
        r.put("sourceId",id);r.put("mode",profile==-1?"direct":"embedded");
        if(profile>=0)r.put("profile",profile);
        r.put("count",count);r.put("inlineCount",inline);r.put("status",status);
        r.put("query","DO NOT STORE PRIVATE QUERY");return r;
    }
    static String token(int id){return String.format("%064x",id);}
    static RouteMemory.Scope scope(String network,int source,int config){return RouteMemory.scope(KEY,network,token(source),token(config));}
    public static void main(String[] args)throws Exception{
        String network=RouteMemory.wifiScope(KEY,true,SSID,BSSID,1);
        assert network.matches("[a-f0-9]{64}");
        assert network.equals(RouteMemory.wifiScope(KEY,true,SSID,BSSID.toUpperCase(Locale.ROOT),1));
        assert !network.equals(RouteMemory.wifiScope(KEY,true,SSID,"aa:bb:cc:dd:ee:02",1));
        assert !network.equals(RouteMemory.wifiScope(KEY,true,SSID,BSSID,2));
        assert !network.equals(RouteMemory.wifiScope(KEY,true,"Other",BSSID,1));
        byte[] different=KEY.clone();different[0]=1;
        assert !network.equals(RouteMemory.wifiScope(different,true,SSID,BSSID,1));
        for(String invalid:Arrays.asList(null,"<unknown ssid>","\"<unknown ssid>\"",""))
            assert RouteMemory.wifiScope(KEY,true,invalid,BSSID,1)==null;
        for(String invalid:Arrays.asList(null,"02:00:00:00:00:00","00:00:00:00:00:00","ff:ff:ff:ff:ff:ff","redacted"))
            assert RouteMemory.wifiScope(KEY,true,SSID,invalid,1)==null;
        assert RouteMemory.wifiScope(KEY,false,SSID,BSSID,1)==null;
        assert RouteMemory.wifiScope(KEY,true,SSID,BSSID,-1)==null;
        assert RouteMemory.wifiScope(new byte[0],true,SSID,BSSID,1)==null;
        assert scope(null,1,1)==null;
        RouteMemory.Scope home=scope(network,1,1),changed=scope(network,1,2);
        RouteMemory.Scope otherSource=scope(network,2,1),otherNetwork=scope(RouteMemory.wifiScope(KEY,true,SSID,BSSID,2),1,1);
        Memory m=new Memory();RouteMemory history=new RouteMemory(m);
        assert history.recommend(home,NOW)==null;
        assert history.observe(null,1,-1,result(1,-1,12,3,"ok"),NOW)==null&&m.writes==0;
        assert history.observe(home,1,-1,result(1,-1,12,0,"ok"),NOW)==null&&m.writes==0;
        assert history.observe(home,1,-1,result(2,-1,12,3,"ok"),NOW)==null&&m.writes==0;
        assert history.observe(home,1,3,result(1,2,12,3,"ok"),NOW)==null&&m.writes==0;
        RouteMemory.Entry first=history.observe(home,1,-1,result(1,-1,12,3,"ok"),NOW);
        assert first!=null&&!first.remembered&&first.profile==-1&&m.writes==1;
        assert !m.value.contains(SSID)&&!m.value.contains(BSSID)&&!m.value.contains("PRIVATE")&&!m.value.contains(token(1));
        assert history.recommend(changed,NOW)==null&&history.recommend(otherSource,NOW)==null&&history.recommend(otherNetwork,NOW)==null;
        assert history.recommend(home,NOW-1)==null;
        assert history.recommend(home,NOW+RouteMemory.TTL_MS-1)!=null&&history.recommend(home,NOW+RouteMemory.TTL_MS)==null;
        String prior=m.value;
        for(String status:Arrays.asList("empty","timeout","backoff","error","stale"))
            assert history.observe(home,1,-1,result(1,-1,0,0,status),NOW+1000)==null;
        assert prior.equals(m.value)&&m.writes==1;
        assert !history.remember(home,1,NOW,true,NOW+1000);
        assert !history.remember(changed,-1,NOW,true,NOW+1000);
        assert history.remember(home,-1,NOW,true,NOW+1000)&&history.recommend(home,NOW+1000).remembered;
        assert history.observe(home,1,-1,result(1,-1,5,2,"ok"),NOW+2000).remembered;
        assert !history.remember(home,-1,NOW,false,NOW+2000); // stale consent
        RouteMemory.Entry second=history.observe(home,1,3,result(1,3,5,4,"ok"),NOW+3000);
        assert second.profile==3&&!second.remembered;
        assert history.remember(home,3,NOW+3000,true,NOW+4000);
        assert !history.observe(changed,1,3,result(1,3,12,4,"ok"),NOW+5000).remembered;
        assert history.recommend(home,NOW+5000)==null&&history.recommend(changed,NOW+5000)!=null;
        assert new RouteMemory(m).recommend(changed,NOW+5000).summary(NOW+5000).keySet().equals(Set.of("profile","ageSeconds","remembered","remainingSeconds"));
        assert history.forget(changed)&&history.recommend(changed,NOW+5000)==null;
        for(int i=1;i<=RouteMemory.MAX+3;i++)assert history.observe(scope(network,i,1),i,-1,result(i,-1,3,2,"ok"),NOW+i)!=null;
        assert history.recommend(scope(network,1,1),NOW+100)==null;
        assert history.recommend(scope(network,RouteMemory.MAX+3,1),NOW+100)!=null;
        assert m.value.length()<=RouteMemory.MAX_TEXT;
        prior=m.value;assert history.observe(scope(network,RouteMemory.MAX+3,1),RouteMemory.MAX+3,-1,result(RouteMemory.MAX+3,-1,3,2,"ok"),NOW)==null;
        assert prior.equals(m.value);
        m.value="{broken";try{history.observe(home,1,-1,result(1,-1,12,3,"ok"),NOW);throw new AssertionError("Corruption overwritten");}catch(IOException expected){}
        assert m.value.equals("{broken");
        System.out.println("Route memory: private network/source/config scope, 7-day expiry, exact success, no empty overwrite, consent revocation, bounded and corrupt store PASS");
    }
}
