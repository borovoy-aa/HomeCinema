package dev.hck.homecinema;

import dev.hck.diag.Journal;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Public projection: only existing journal enum codes and canonical bounded integers.
 * Ignore every free-text field, including the old report header and diagnostic messages.
 * Time is relative to each report, slot numbers are local aliases, sequence is re-numbered.
 */
final class GithubReport {
    static final int MAX_INPUT=1200*1024, CHUNK_LIMIT=45000, MAX_CHUNKS=30;
    static final String REPO="borovoy-aa/HomeCinema", ISSUE= "https://github.com/"+REPO+"/issues/1";
    static final String API="https://api.github.com/repos/"+REPO;
    final List<String> rows;
    final int omitted, phoneCount, tvCount;
    final String version;
    private GithubReport(List<String> rows,int omitted,int phoneCount,int tvCount,String version){
        this.rows=Collections.unmodifiableList(rows);this.omitted=omitted;this.phoneCount=phoneCount;this.tvCount=tvCount;this.version=version;
    }
    static boolean tokenFormat(String token){return token!=null&&token.matches("github_pat_[A-Za-z0-9_]{40,250}");}
    private static long num(String value){return Long.parseLong(value);}
    private static boolean range(long v,long min,long max){return v>=min&&v<=max;}
    // All named events are already enum-validated by Journal. Per-code ranges cap
    // integers that could otherwise encode raw IPs or arbitrary payloads.
    private static boolean publicValues(String code,long a,long b,long c){
        switch(code){
            case "phone.crash":case "tv.crash":return range(a,1,6)&&range(b,Integer.MIN_VALUE,Integer.MAX_VALUE)&&range(c,-2,100000);
            case "tv.lan_test":return range(a,0,64*1024*1024)&&range(b,0,300000)&&range(c,0,300000);
            case "phone.metrics_io":return range(a,-1,2000000)&&range(b,-1,100000)&&range(c,-1,100000);
            case "phone.metrics":return range(a,-1,131072)&&range(b,-1,10000)&&range(c,-100,200);
            case "phone.torr_load":case "phone.parser_load":case "phone.online_load":
            case "phone.metrics_memory":return range(a,-1,131072)&&range(b,-1,10000)&&range(c,-1,10000);
            case "tv.play_route":return range(a,1,6)&&range(b,0,3)&&range(c,0,63);
            case "tv.media_error":return range(a,0,4)&&range(b,0,5)&&c==0;
            case "tv.media_http":return (range(a,-1000,-1)||range(a,100,599))&&range(b,1,3)&&range(c,0,7);
            case "tv.media_console":return range(a,1,4)&&b==0&&c==0;
            case "tv.hls_error":return range(a,1,11)&&(b==0||range(b,100,599))&&range(c,0,7);
            case "tv.hls_stage":return range(a,1,3)&&(b==0||range(b,100,599))&&range(c,0,6);
            case "tv.media":return range(a,1,12)&&range(b,0,100000)&&range(c,0,4);
            case "tv.playquality":return range(a,0,16384)&&range(b,0,16384)&&c==0;
            case "tv.click":return range(a,0,13)&&range(b,0,1)&&c==0;
            case "tv.screen":return range(a,0,6)&&b==0&&c==0;
            case "tv.buffer":return range(a,1,3)&&range(b,0,100000)&&range(c,1,3);
            case "tv.quality_requested":return range(a,0,4320)&&b==0&&c==0;
            case "tv.player_phase":return range(a,1,5)&&b==0&&c==0;
            case "phone.content_attempt":return range(a,1,999999999)&&range(b,1,6)&&(b==1?c==0:range(c,0,35000));
            case "phone.content_stages":return range(a,1,999999999)&&range(b,0,15)&&range(c,1,2)&&(c==2||(b&7)==0);
            case "phone.content_size":return range(a,1,999999999)&&range(b,1,16384)&&range(c,1,16384);
            case "phone.content_error":return range(a,1,999999999)&&range(b,1,12)&&(c==0||range(c,100,599));
            case "phone.diag_attempt":return range(a,1,999999999)&&range(b,1,6)&&(b==1?c==0:range(c,0,45000));
            case "tv.diag_playback":case "phone.diag_playback":
                return (a==360||a==1080||a==2160)&&range(b,1,5)&&(b<=2?range(c,2,10000):c==0);
            case "tv.diag_media":case "phone.diag_media":
                return (a==360||a==1080||a==2160)&&range(b,0,300000)&&range(c,100,599);
            case "tv.request":case "phone.online_request":
                return range(a,0,32)&&range(b,0,300000)&&range(c,0,599);
            case "phone.search_trace":case "tv.search_trace":return range(a,1,999999999)&&range(b,1,2)&&range(c,0,100000);
            case "phone.search_http":return range(a,1,4)&&(b==0||range(b,100,599))&&range(c,0,100000);
            case "phone.search_projection":return range(a,1,999999999)&&range(b,1,8)&&range(c,0,b==6||b==8?4:4194304);
            case "phone.search_health":return range(a,0,128)&&range(b,-1,a)&&range(c,1,2);
            case "phone.doh_test":return range(a,1,2)&&range(b,1,6)&&(b==2?range(c,0,15):b==3?(c==0||range(c,100,599)&&c!=200):c==0);
            case "phone.p2p_test":return range(a,0,2)&&range(b,1,7)&&(b==3?range(c,2500,10000):c==0);
            case "phone.p2p_transfer":return range(a,0,1073741824L)&&range(b,2500,10000)&&range(c,0,100000);
            case "phone.net_doctor":
                if(a==0)return range(b,1,8)&&range(c,0,127);
                if(!range(a,1,10)||!range(b,1,11))return false;
                if(b==11)return a==10&&c==0;
                boolean dns=a==1||a==3,guestHttps=a==4||a==5||a==6||a==8||a==9||a==10;
                if(b==1)return dns?range(c,1,3):range(c,200,299);
                if(b==2)return range(c,1,6)||((a==5||a==6)&&c==7);
                if(b==7)return !dns&&(c==0||range(c,100,599)&&!range(c,200,299));
                if((b==5||b==8)&&guestHttps)return range(c,0,4)&&(a!=10||c!=1);
                return c==0;
            case "phone.start":case "phone.stop":case "phone.test_mark":case "phone.panel_command":
            case "phone.panel_tls":case "phone.tv_toolbox":case "phone.page":case "phone.action":
            case "phone.method":case "phone.ok":case "phone.error":case "phone.lifecycle":
            case "phone.service":case "phone.parser":case "phone.online":case "phone.torrent":
            case "phone.network":case "phone.adb":case "phone.search":case "phone.search_result":
            case "phone.search_groups":case "phone.export":case "phone.metrics_backend":case "phone.health_guard":
            case "tv.start":case "tv.stop":case "tv.key":case "tv.web_error":case "tv.profile":
            case "tv.link":case "tv.exit":case "tv.sync":case "tv.js_error":case "journal.drop":
                return range(a,-100000,100000)&&range(b,-100000,1000000)&&range(c,-100000,1000000);
            default:return false;
        }
    }
    static GithubReport project(byte[] data,String version)throws IOException{
        if(data.length>MAX_INPUT)throw new IOException("Diagnostic input too large");
        if(version==null||!version.matches("[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}(?:-[A-Za-z]{1,12}(?:\\.[0-9]{1,6})?)?(?:\\+[0-9]{1,8})?"))version="unknown";
        List<String[]> accepted=new ArrayList<>();int omitted=0,phone=0,tv=0,section=0;
        long origin=Long.MAX_VALUE;
        for(String line:new String(data,StandardCharsets.UTF_8).split("\\r?\\n")){
            if(line.equals("[PHONE]")){section=1;continue;}
            if(line.equals("[TV]")){section=2;continue;}
            if(section==0||line.isEmpty()||line.equals("No TV events received yet."))continue;
            String[] fields=line.split("\\t",-1);int offset=section==2?2:0;
            try{
                if(fields.length!=6+offset)throw new IllegalArgumentException();
                String code=fields[offset+2];
                if(!(code.equals("journal.drop")||code.startsWith(section==1?"phone.":"tv.")))throw new IllegalArgumentException();
                if(!Journal.valid(String.join("\t",Arrays.copyOfRange(fields,offset,fields.length))))throw new IllegalArgumentException();
                long t=num(fields[offset]),a=num(fields[offset+3]),b=num(fields[offset+4]),c=num(fields[offset+5]);
                if(!publicValues(code,a,b,c))throw new IllegalArgumentException();
                long received=section==2?num(fields[1]):t,slot=section==2?num(fields[0]):0;
                if(!range(received,1,3999999999999L)||!range(slot,section==2?1:0,128))throw new IllegalArgumentException();
                origin=Math.min(origin,Math.min(t,received));
                accepted.add(new String[]{Long.toString(slot),Long.toString(received),Long.toString(t),code,Long.toString(a),Long.toString(b),Long.toString(c)});
                if(section==1)phone++;else tv++;
            }catch(RuntimeException rejected){omitted++;}
        }
        List<String> rows=new ArrayList<>();int seq=0;
        for(String[] f:accepted)rows.add(f[0]+"\t"+(num(f[1])-origin)+"\t"+(num(f[2])-origin)+"\t"+(++seq)+"\t"+f[3]+"\t"+f[4]+"\t"+f[5]+"\t"+f[6]);
        return new GithubReport(rows,omitted,phone,tv,version);
    }
    String summary(){return "NODE01 "+version+" | phone="+phoneCount+" | TV="+tvCount+" | rejected="+omitted;}
    List<String> chunks(String id)throws IOException{
        if(!id.matches("[a-f0-9-]{36}"))throw new IOException("Invalid report id");
        ArrayList<String> fragments=new ArrayList<>();StringBuilder part=new StringBuilder();
        for(String row:rows){
            if(part.length()+row.length()+1>CHUNK_LIMIT){fragments.add(part.toString());part.setLength(0);}
            part.append(row).append('\n');
        }
        if(part.length()>0||fragments.isEmpty())fragments.add(part.toString());
        if(fragments.size()>MAX_CHUNKS)throw new IOException("Too many parts");
        ArrayList<String> result=new ArrayList<>();int number=0;
        for(String f:fragments)result.add("NODE01 public diagnostics v1 | report "+id+" | part "+(++number)+"/"+fragments.size()+"\n"+
            summary()+"\nOnly fixed event codes, numeric metrics and relative milliseconds. Full private journal stays on device.\n"+
            "Columns: slot (0=phone), received_ms, event_ms, row, event, a, b, c. Times relative, not UTC.\n\n```text\n"+f+"```");
        return result;
    }
}
