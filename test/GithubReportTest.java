package dev.hck.homecinema;

import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.*;

public final class GithubReportTest {
    static GithubReport projection(String raw)throws Exception{
        return GithubReport.project(raw.getBytes(StandardCharsets.UTF_8),"0.2.0-alpha.7+14");
    }
    static final String TOKEN="github_pat_"+String.join("",Collections.nCopies(60,"Z"));
    static JSONObject repo(){return new JSONObject().put("full_name",GithubReport.REPO).put("private",false).put("visibility","public");}
    static JSONObject issue(){return new JSONObject().put("number",1).put("html_url",GithubReport.ISSUE).put("locked",false).put("state","open");}
    public static void main(String[] args)throws Exception{
        String raw="header key=secret https://private.url\n[PHONE]\n"+
            "1700000000000\t100\tphone.search_result\t4\t-1\t4000\n"+
            "1700000000010\t101\tphone.fake\t0\t0\t0\n"+
            "1700000000020\t102\tphone.search\t1\t192.168.1.2\t0\n"+
            "1700000000030\t103\tphone.search\t3232235777\t0\t0\n"+
            "1700000000040\t104\ttv.request\t1\t1\t200\n"+
            "[TV]\n1\t1700000000200\t1700000000100\t200\ttv.hls_error\t3\t404\t6\n"+
            "192.168.1.2\t1700000000200\t1700000000100\t201\ttv.request\t2\t10\t200\n"+
            "1\t1700000000200\t1700000000100\t202\ttv.request\t1\t99999999999\t200\n"+
            "https://test.example/?query=SECRET\n";
        GithubReport report=projection(raw);
        assert report.phoneCount==1 && report.tvCount==1 && report.omitted==7:report.summary();
        String body=String.join("\n",report.chunks("12345678-1234-1234-1234-123456789012"));
        assert body.contains("phone.search_result") && body.contains("tv.hls_error");
        assert body.contains("1\t200\t100") && !body.contains("1700000000") && !body.contains("192.168") && !body.contains("https://") && !body.contains("SECRET") && !body.contains("secret");
        assert !GithubReport.tokenFormat("ghp_fake") && GithubReport.tokenFormat(TOKEN);
        GithubReport media=projection("[PHONE]\n1700000000000\t1\tphone.diag_media\t1080\t100\t200\n"+
            "[TV]\n1\t1700000000010\t1700000000001\t1\ttv.diag_media\t2160\t200\t200\n"+
            "1\t1700000000020\t1700000000002\t2\ttv.diag_media\t1234\t200\t200\n");
        assert media.phoneCount==1&&media.tvCount==1&&media.omitted==1:media.summary();
        // Network doctor schemas are matched to policy, DNS, HTTPS and failure
        // semantics, not generic arbitrary integer columns.
        StringBuilder network=new StringBuilder("[PHONE]\n");int seq=1;
        long[][] acceptedNet={{0,1,127},{1,1,3},{3,1,1},{2,1,204},{4,7,503},{5,2,6},{6,5,0},{2,7,0},{7,1,204},{8,5,2},{4,8,4},{6,2,7},{9,1,204},{10,5,2},{10,11,0}};
        long[][] rejectedNet={{0,9,127},{0,1,128},{1,1,200},{3,7,503},{2,1,404},{4,7,204},{5,2,100},{6,5,123456},{11,1,200},{2,5,2},{1,8,4},{7,2,7},{8,5,5},{9,11,0},{10,5,1},{10,11,2}};
        for(long[][] group:new long[][][]{acceptedNet,rejectedNet})for(long[] v:group)network.append("1700000000000\t").append(seq++).append("\tphone.net_doctor\t").append(v[0]).append('\t').append(v[1]).append('\t').append(v[2]).append('\n');
        GithubReport net=projection(network.toString());
        assert net.phoneCount==acceptedNet.length&&net.omitted==rejectedNet.length:net.summary();
        GithubReport p2p=projection("[PHONE]\n1700000000000\t1\tphone.p2p_test\t1\t3\t3000\n1700000000100\t2\tphone.p2p_transfer\t100\t3000\t2\n1700000000200\t3\tphone.p2p_test\t1\t1\t3000\n1700000000300\t4\tphone.p2p_transfer\t100\t1\t2\n");
        assert p2p.phoneCount==2&&p2p.omitted==2:p2p.summary();
        GithubReport doh=projection("[PHONE]\n1700000000000\t1\tphone.doh_test\t1\t1\t0\n1700000000100\t2\tphone.doh_test\t2\t2\t3\n1700000000200\t3\tphone.doh_test\t1\t1\t9\n1700000000300\t4\tphone.doh_test\t3\t2\t3\n");
        assert doh.phoneCount==2&&doh.omitted==2:doh.summary();
        GithubReport projectionCounts=projection("[PHONE]\n1700000000000\t1\tphone.search_projection\t17\t1\t10\n"+
            "1700000000100\t2\tphone.search_projection\t17\t7\t2\n"+
            "1700000000200\t3\tphone.search_projection\t17\t8\t5\n"+
            "1700000000300\t4\tphone.search_projection\t17\t9\t1\n"+
            "1700000000400\t5\tphone.search_projection\tsecret\t1\t10\n");
        assert projectionCounts.phoneCount==2&&projectionCounts.omitted==3:projectionCounts.summary();
        GithubReport sample=projection("[PHONE]\n1700000000000\t1\tphone.diag_attempt\t17\t1\t0\n"+
            "1700000000100\t2\tphone.diag_attempt\t17\t2\t999\n"+
            "1700000000200\t3\tphone.diag_attempt\t17\t1\t50\n"+
            "1700000000300\t4\tphone.diag_attempt\t17\t2\t45001\n");
        assert sample.phoneCount==2&&sample.omitted==2:sample.summary();
        StringBuilder large=new StringBuilder("[PHONE]\n");
        for(int i=0;i<3000;i++)large.append("1700000000000\t").append(i+1).append("\tphone.search_result\t4\t-1\t4000\n");
        GithubReport big=projection(large.toString());
        final List<String> sent=new ArrayList<>();
        GithubReportClient success=new GithubReportClient((path, token, json)->{
            assert token.equals(TOKEN);
            if(path.isEmpty())return repo();
            if(path.equals("/issues/1"))return issue();
            assert path.equals("/issues/1/comments");
            String comment=new JSONObject(json).getString("body");
            assert comment.length()<50000&&!comment.contains(TOKEN);
            sent.add(comment);
            return new JSONObject().put("html_url",GithubReport.ISSUE+"#issuecomment-"+sent.size());
        });
        Map<String,Object> output=success.upload(TOKEN,big);
        assert output.get("status").equals("ok");
        assert sent.size()>1 && output.get("total").equals(sent.size());
        int rows=0;for(String part:sent)for(String line:part.split("\n"))if(line.contains("\tphone.search_result\t"))rows++;
        assert rows==3000:rows;
        final int[] posts={0};
        GithubReportClient partial=new GithubReportClient((path, token, json)->{
            if(path.isEmpty())return repo();
            if(path.equals("/issues/1"))return issue();
            if(++posts[0]==2)throw new IOException("private");
            return new JSONObject().put("html_url",GithubReport.ISSUE+"#issuecomment-1");
        });
        output=partial.upload(TOKEN,big);
        assert output.get("status").equals("uncertain") && output.get("sent").equals(1) && posts[0]==2;
        final int[] calls={0};
        GithubReportClient unsafe=new GithubReportClient((path, token, json)->{calls[0]++;return repo().put("private",true);});
        try{unsafe.upload(TOKEN,big);throw new AssertionError();}catch(IOException expected){assert calls[0]==1;}
        System.out.println("GithubReportTest passed");
    }
}
