package dev.hck.homecinema;

import org.json.JSONObject;
import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** No redirects, no configurable hosts, bounded responses, no retry of an ambiguous POST. */
final class GithubReportClient {
    private static final int RESPONSE_LIMIT=256*1024;
    interface Transport { JSONObject request(String path,String token,String body)throws Exception; }
    static final class Failure extends IOException{
        private static final long serialVersionUID=1L;
        final int status;
        Failure(int status){super("HTTP "+status);this.status=status;}
    }
    private final Transport transport;
    GithubReportClient(){this(GithubReportClient::request);}
    GithubReportClient(Transport transport){this.transport=transport;}
    void verify(String token)throws Exception{
        if(!GithubReport.tokenFormat(token))throw new IOException();
        JSONObject repo=transport.request("",token,null);
        if(!GithubReport.REPO.equalsIgnoreCase(repo.optString("full_name"))||!repo.has("private")||repo.optBoolean("private",true)||!"public".equals(repo.optString("visibility")))throw new IOException();
        JSONObject issue=transport.request("/issues/1",token,null);
        if(issue.optInt("number")!=1||!GithubReport.ISSUE.equals(issue.optString("html_url"))||issue.has("pull_request")||issue.optBoolean("locked",true)||!"open".equals(issue.optString("state")))throw new IOException();
    }
    Map<String,Object> upload(String token,GithubReport projection)throws Exception{
        verify(token);
        List<String> chunks=projection.chunks(UUID.randomUUID().toString());
        Map<String,Object> result=new HashMap<>();int sent=0;String last="";
        for(String part:chunks){
            try{
                if(Thread.currentThread().isInterrupted())throw new IOException();
                JSONObject comment=transport.request("/issues/1/comments",token,new JSONObject().put("body",part).toString());
                String url=comment.optString("html_url");
                if(!url.matches(java.util.regex.Pattern.quote(GithubReport.ISSUE)+"#issuecomment-[0-9]+"))throw new IOException();
                sent++;last=url;
            }catch(Exception e){
                result.put("status",e instanceof Failure?"http_"+((Failure)e).status:"uncertain");
                break;
            }
        }
        result.put("sent",sent);result.put("total",chunks.size());result.put("url",last);result.put("issue",GithubReport.ISSUE);
        result.put("summary",projection.summary());if(sent==chunks.size())result.put("status","ok");
        return result;
    }
    private static JSONObject request(String path,String token,String body)throws Exception{
        if(!(path.equals("")&&body==null||path.equals("/issues/1")&&body==null||path.equals("/issues/1/comments")&&body!=null))throw new IOException();
        HttpsURLConnection c=(HttpsURLConnection)new URL(GithubReport.API+path).openConnection();
        try{
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(12000);c.setReadTimeout(20000);
            c.setRequestProperty("Accept","application/vnd.github+json");
            c.setRequestProperty("X-GitHub-Api-Version","2022-11-28");
            c.setRequestProperty("Authorization","Bearer "+token);
            c.setRequestProperty("User-Agent","NODE01-diagnostics");
            if(body!=null){
                byte[] payload=body.getBytes(StandardCharsets.UTF_8);
                if(payload.length>100000)throw new IOException();
                c.setRequestMethod("POST");c.setDoOutput(true);c.setFixedLengthStreamingMode(payload.length);
                c.setRequestProperty("Content-Type","application/json; charset=utf-8");
                try(OutputStream out=c.getOutputStream()){out.write(payload);}
            }
            int status=c.getResponseCode();
            if(status!=(body==null?200:201))throw new Failure(status);
            try(InputStream in=c.getInputStream();ByteArrayOutputStream output=new ByteArrayOutputStream()){
                byte[] buf=new byte[4096];int n;
                while((n=in.read(buf))!=-1){if(output.size()+n>RESPONSE_LIMIT)throw new IOException();output.write(buf,0,n);}
                return new JSONObject(output.toString("UTF-8"));
            }
        }finally{c.disconnect();}
    }
}
