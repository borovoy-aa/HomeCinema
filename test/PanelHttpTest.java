package dev.hck.homecinema;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;
import org.bouncycastle.x509.X509V3CertificateGenerator;
import org.bouncycastle.asn1.x509.*;
import org.json.JSONObject;
import dev.hck.diag.LanProbe;

/** Real HTTPS on loopback with an explicit fixture trust store; no disabled verification. */
public final class PanelHttpTest {
    static final class Answer {
        final int status;final String body,cookie,csp;
        Answer(int status,String body,String cookie,String csp){this.status=status;this.body=body;this.cookie=cookie;this.csp=csp;}
    }
    static Answer call(SSLSocketFactory client,String origin,String path,String method,String body,String cookie,String csrf,String requestOrigin)throws Exception{
        HttpsURLConnection c=(HttpsURLConnection)new URL(origin+path).openConnection(Proxy.NO_PROXY);
        c.setSSLSocketFactory(client);c.setConnectTimeout(2000);c.setReadTimeout(2000);c.setRequestMethod(method);
        c.setInstanceFollowRedirects(false);c.setRequestProperty("Connection","close");
        if(cookie!=null)c.setRequestProperty("Cookie",cookie);
        if(csrf!=null)c.setRequestProperty("X-Node01-CSRF",csrf);
        if(requestOrigin!=null)c.setRequestProperty("Origin",requestOrigin);
        try{
            if(body!=null){byte[] data=body.getBytes(java.nio.charset.StandardCharsets.UTF_8);c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");c.setFixedLengthStreamingMode(data.length);try(OutputStream out=c.getOutputStream()){out.write(data);}}
            int status=c.getResponseCode();InputStream stream=status>=400?c.getErrorStream():c.getInputStream();
            String text=stream==null?"":new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            if(stream!=null)stream.close();
            return new Answer(status,text,c.getHeaderField("Set-Cookie"),c.getHeaderField("Content-Security-Policy"));
        }finally{c.disconnect();}
    }
    static Answer prepareDrop(SSLSocketFactory client,String origin,String cookie,String csrf,String requestOrigin,String code,String name,long size)throws Exception{
        HttpsURLConnection c=(HttpsURLConnection)new URL(origin+"/panel/api/drop/prepare").openConnection(Proxy.NO_PROXY);
        c.setSSLSocketFactory(client);c.setConnectTimeout(2000);c.setReadTimeout(5000);c.setRequestMethod("POST");
        c.setRequestProperty("Connection","close");if(cookie!=null)c.setRequestProperty("Cookie",cookie);
        if(csrf!=null)c.setRequestProperty("X-Node01-CSRF",csrf);
        if(requestOrigin!=null)c.setRequestProperty("Origin",requestOrigin);
        c.setRequestProperty("X-Node01-Drop",code);c.setRequestProperty("X-Node01-Name",name);
        c.setRequestProperty("X-Node01-Size",Long.toString(size));
        c.setRequestProperty("Content-Type","application/json");c.setDoOutput(true);c.setFixedLengthStreamingMode(2);
        try{try(OutputStream out=c.getOutputStream()){out.write(new byte[]{'{','}'});}
            int status=c.getResponseCode();InputStream stream=status>=400?c.getErrorStream():c.getInputStream();
            String text=stream==null?"":new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            if(stream!=null)stream.close();return new Answer(status,text,null,null);
        }finally{c.disconnect();}
    }
    static int drop(SSLSocketFactory client,String origin,String cookie,String csrf,String requestOrigin,String ticket,long size,boolean chunked)throws Exception{
        HttpsURLConnection c=(HttpsURLConnection)new URL(origin+"/panel/api/drop").openConnection(Proxy.NO_PROXY);
        c.setSSLSocketFactory(client);c.setConnectTimeout(2000);c.setReadTimeout(15000);c.setRequestMethod("POST");
        c.setRequestProperty("Connection","close");if(cookie!=null)c.setRequestProperty("Cookie",cookie);
        if(csrf!=null)c.setRequestProperty("X-Node01-CSRF",csrf);
        if(requestOrigin!=null)c.setRequestProperty("Origin",requestOrigin);
        c.setRequestProperty("X-Node01-Drop",ticket);c.setRequestProperty("Content-Type","application/octet-stream");c.setDoOutput(true);
        if(chunked)c.setChunkedStreamingMode(1024);else c.setFixedLengthStreamingMode(size);
        byte[] chunk=new byte[16384];
        System.arraycopy(new byte[]{(byte)137,80,78,71,13,10,26,10},0,chunk,0,8);
        try{try(OutputStream out=c.getOutputStream()){for(long left=size;left>0;){int n=(int)Math.min(left,chunk.length);out.write(chunk,0,n);left-=n;}}
            return c.getResponseCode();}finally{c.disconnect();}
    }
    static int queueUpload(SSLSocketFactory client,String origin,String cookie,String csrf,String id,String ticket,byte[] bytes)throws Exception{
        HttpsURLConnection c=(HttpsURLConnection)new URL(origin+"/panel/api/queue-upload").openConnection(Proxy.NO_PROXY);
        c.setSSLSocketFactory(client);c.setConnectTimeout(2000);c.setReadTimeout(5000);c.setRequestMethod("POST");
        c.setRequestProperty("Connection","close");c.setRequestProperty("Cookie",cookie);c.setRequestProperty("X-Node01-CSRF",csrf);
        c.setRequestProperty("Origin",origin);c.setRequestProperty("X-Node01-Queue-Id",id);c.setRequestProperty("X-Node01-Queue-Ticket",ticket);
        c.setRequestProperty("Content-Type","application/octet-stream");c.setDoOutput(true);c.setFixedLengthStreamingMode(bytes.length);
        try{try(OutputStream out=c.getOutputStream()){out.write(bytes);}return c.getResponseCode();}finally{c.disconnect();}
    }
    // No huge allocation or upload: prove the real HTTPS parser accepts a >2 GiB
    // Content-Length and reaches ticket validation (403, not integer parse error).
    static int declaredDrop(SSLSocketFactory client,String origin,String cookie,String csrf,long size)throws Exception{
        URI target=URI.create(origin);
        try(SSLSocket socket=(SSLSocket)client.createSocket(target.getHost(),target.getPort())){
            SSLParameters tls=socket.getSSLParameters();tls.setEndpointIdentificationAlgorithm("HTTPS");socket.setSSLParameters(tls);
            socket.setSoTimeout(5000);socket.startHandshake();
            String request="POST /panel/api/drop HTTP/1.1\r\nHost: "+target.getAuthority()+"\r\nOrigin: "+origin+
                "\r\nCookie: "+cookie+"\r\nX-Node01-CSRF: "+csrf+"\r\nX-Node01-Drop: invalid\r\nContent-Type: application/octet-stream\r\nContent-Length: "+size+"\r\nConnection: close\r\n\r\n";
            socket.getOutputStream().write(request.getBytes(java.nio.charset.StandardCharsets.US_ASCII));socket.getOutputStream().flush();
            String line=new BufferedReader(new InputStreamReader(socket.getInputStream(),java.nio.charset.StandardCharsets.US_ASCII)).readLine();
            return Integer.parseInt(line.split(" ")[1]);
        }
    }
    static String cookie(Answer answer){
        assert answer.status==200&&answer.cookie.contains("Secure")&&answer.cookie.contains("HttpOnly")&&answer.cookie.contains("SameSite=Strict");
        return answer.cookie.split(";",2)[0];
    }
    public static void main(String[] args)throws Exception{
        System.setProperty("sun.net.http.allowRestrictedHeaders","true");
        KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);KeyPair keys=gen.generateKeyPair();
        X509V3CertificateGenerator certGen=new X509V3CertificateGenerator();X500Principal name=new X500Principal("CN=Panel test fixture");
        certGen.setSerialNumber(BigInteger.ONE);certGen.setIssuerDN(name);certGen.setSubjectDN(name);
        certGen.setNotBefore(new Date(System.currentTimeMillis()-60000));certGen.setNotAfter(new Date(System.currentTimeMillis()+3600000));
        certGen.setPublicKey(keys.getPublic());certGen.setSignatureAlgorithm("SHA256withRSA");
        certGen.addExtension(Extension.subjectAlternativeName,false,new GeneralNames(new GeneralName(GeneralName.iPAddress,"127.0.0.1")));
        X509Certificate cert=certGen.generate(keys.getPrivate());
        KeyStore serverKeys=KeyStore.getInstance("PKCS12");serverKeys.load(null,null);
        char[] password="synthetic-test".toCharArray();serverKeys.setKeyEntry("fixture",keys.getPrivate(),password,new java.security.cert.Certificate[]{cert});
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(serverKeys,password);
        SSLContext serverTls=SSLContext.getInstance("TLS");serverTls.init(km.getKeyManagers(),null,null);
        KeyStore trust=KeyStore.getInstance("PKCS12");trust.load(null,null);trust.setCertificateEntry("fixture",cert);
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(trust);
        SSLContext clientTls=SSLContext.getInstance("TLS");clientTls.init(null,tm.getTrustManagers(),null);
        PanelSessions sessions=new PanelSessions(new PanelSessions.Store(){String value="";public String load(){return value;}public boolean save(String s){value=s;return true;}});
        AtomicInteger commands=new AtomicInteger();java.util.concurrent.atomic.AtomicBoolean enabled=new java.util.concurrent.atomic.AtomicBoolean(true);
        File inbox=java.nio.file.Files.createTempDirectory("node-drop-https").toFile();NodeDrop drop=new NodeDrop(inbox,System::nanoTime,()->16L*1024*1024*1024);
        File queueDir=java.nio.file.Files.createTempDirectory("node-queue-https").toFile();DropQueueInbox queue=new DropQueueInbox(queueDir,()->0L,()->16L*1024*1024*1024);
        PanelRemoteTest.Fixture remoteFixture=new PanelRemoteTest.Fixture();
        PanelHttp http=new PanelHttp("127.0.0.1",0,sessions,new PanelHttp.Backend(){
            public PanelRemote remote(){return remoteFixture.remote;}
            public PanelStatus status(){return new PanelStatus(true,true,false,false,false,false,true,1,2,10,1000,700,4000,300,80,3.0,31.0,Arrays.asList(new PanelStatus.Tv("TCL",true,true,45.5,Map.of("host","192.168.1.22","key","fixture-secret"),new Presence.TvEvidence(true,10,15,8,8,"ok",20)),new PanelStatus.Tv("Other",false,false,-1)),new org.json.JSONArray(),"ready","off","off",true,true,true,Collections.singletonMap("severity","ok"));}
            public boolean command(PanelHttp.Command cmd){commands.incrementAndGet();return cmd==PanelHttp.Command.START_ONLINE;}
            public boolean available(){return enabled.get();}
            public byte[] logs(){return "redacted fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8);}
            public Map<String,Object> pulse(){return Map.of("available",true,"events",List.of(Map.of("title","Fixture","level",1)));}
        },n->new ByteArrayInputStream("fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8)),drop,queue);
        http.makeSecure(serverTls.getServerSocketFactory(),new String[]{"TLSv1.2"});http.start(3000,true);
        SSLSocketFactory client=clientTls.getSocketFactory();String origin=http.origin(),p="/panel/api/";
        try{
            Answer page=call(client,origin,"/panel/","GET",null,null,null,null);
            assert page.status==200&&page.csp.contains("frame-ancestors 'none'");
            assert call(client,origin,p+"status","GET",null,null,null,null).status==401;
            assert call(client,origin,p+"pulse","GET",null,null,null,null).status==401;
            assert call(client,origin,p+"lan-test","GET",null,null,null,null).status==404;
            assert call(client,origin,p+"lan-test","POST","{}",null,null,origin).status==401;
            String code=sessions.issue(false).code,body=new JSONObject().put("code",code).toString();
            assert call(client,origin,p+"pair","POST",body,null,null,"https://outside.example").status==403;
            String reader=cookie(call(client,origin,p+"pair","POST",body,null,null,origin));
            assert call(client,origin,p+"pair","POST",body,null,null,origin).status==401;
            JSONObject readerStatus=new JSONObject(call(client,origin,p+"status","GET",null,reader,null,null).body);
            assert !readerStatus.getBoolean("admin")&&readerStatus.getLong("rssMb")==300&&readerStatus.getJSONArray("tvs").getJSONObject(0).getString("name").equals("TCL");
            assert readerStatus.getJSONArray("tvs").length()==2;
            JSONObject tv=readerStatus.getJSONArray("tvs").getJSONObject(0);
            assert tv.getString("profileState").equals("confirmed")&&tv.getInt("clientCode")==15&&tv.getBoolean("selected");
            assert !readerStatus.toString().contains("fixture-secret")&&!readerStatus.toString().contains("192.168.1.22");
            assert readerStatus.getJSONArray("tvs").getJSONObject(1).getString("connection").equals("unlinked");
            String csrf=readerStatus.getString("csrf");
            String command=new JSONObject().put("command","START_ONLINE").toString();
            assert call(client,origin,p+"command","POST",command,reader,csrf,origin).status==403;
            assert call(client,origin,p+"logs","GET",null,reader,null,null).status==403;
            assert call(client,origin,p+"pulse","GET",null,reader,null,null).status==403;
            assert call(client,origin,p+"lan-test","POST","{}",reader,csrf,origin).status==403;
            code=sessions.issue(true).code;
            String admin=cookie(call(client,origin,p+"pair","POST",new JSONObject().put("code",code).toString(),null,null,origin));
            JSONObject adminStatus=new JSONObject(call(client,origin,p+"status","GET",null,admin,null,null).body);
            assert adminStatus.getBoolean("admin")&&adminStatus.getJSONArray("tvs").getJSONObject(0).getString("profileState").equals("confirmed");
            assert call(client,origin,p+"logs","GET",null,admin,null,null).body.equals("redacted fixture");
            JSONObject pulse=new JSONObject(call(client,origin,p+"pulse","GET",null,admin,null,null).body);
            assert pulse.getBoolean("available")&&pulse.getJSONArray("events").getJSONObject(0).getString("title").equals("Fixture");
            String access=adminStatus.getString("csrf");
            assert !readerStatus.has("remote");
            JSONObject remoteView=adminStatus.getJSONObject("remote");
            assert remoteView.getBoolean("ready")&&!remoteView.toString().contains("never-expose-tv-key");
            String open=new JSONObject().put("revision",remoteView.getString("revision")).toString();
            assert call(client,origin,p+"remote-open","POST",open,null,null,origin).status==401;
            assert call(client,origin,p+"remote-open","POST",open,reader,csrf,origin).status==403;
            assert call(client,origin,p+"remote-open","POST",open,admin,null,origin).status==403;
            assert call(client,origin,p+"remote-open","POST",open,admin,access,"https://outside.example").status==403;
            assert call(client,origin,p+"remote-open","POST","{\"revision\":\"stale\"}",admin,access,origin).status==409;
            Answer opened=call(client,origin,p+"remote-open","POST",open,admin,access,origin);
            assert opened.status==200;
            String remoteToken=new JSONObject(opened.body).getString("session");
            JSONObject keypress=new JSONObject().put("session",remoteToken).put("seq",1).put("key","SHELL");
            assert call(client,origin,p+"remote-key","POST",keypress.toString(),admin,access,origin).status==400;
            keypress.put("key","OK");
            Answer keyReply=call(client,origin,p+"remote-key","POST",keypress.toString(),admin,access,origin);
            assert keyReply.status==200&&new JSONObject(keyReply.body).getBoolean("sent");
            assert call(client,origin,p+"remote-key","POST",keypress.toString(),admin,access,origin).status==409;
            assert remoteFixture.keys.get()==1;
            assert call(client,origin,p+"remote-close","POST",new JSONObject().put("session",remoteToken).toString(),admin,access,origin).status==200;
            keypress.put("seq",2);
            assert call(client,origin,p+"remote-key","POST",keypress.toString(),admin,access,origin).status==409;
            assert remoteFixture.keys.get()==1;
            assert call(client,origin,p+"lan-test","POST","{}",admin,null,origin).status==403;
            assert call(client,origin,p+"lan-test","POST","{}",admin,access,"https://outside.example").status==403;
            assert call(client,origin,p+"lan-test?size=1","POST","{}",admin,access,origin).status==403;
            assert call(client,origin,p+"lan-test","POST","{\"size\":1}",admin,access,origin).status==400;
            // Exact streaming bytes, identity encoding, no caching, and shared
            // cooldown. No string conversion or full-sized allocation needed.
            HttpsURLConnection lan=(HttpsURLConnection)new URL(origin+p+"lan-test").openConnection(Proxy.NO_PROXY);
            try{
                lan.setSSLSocketFactory(client);lan.setConnectTimeout(2500);lan.setReadTimeout(5000);
                lan.setRequestMethod("POST");lan.setDoOutput(true);lan.setFixedLengthStreamingMode(2);
                lan.setRequestProperty("Content-Type","application/json");lan.setRequestProperty("Cookie",admin);
                lan.setRequestProperty("Origin",origin);lan.setRequestProperty("X-Node01-CSRF",access);
                lan.setRequestProperty("Accept-Encoding","gzip");
                try(OutputStream out=lan.getOutputStream()){out.write(new byte[]{'{','}'});}
                assert lan.getResponseCode()==200;
                assert lan.getContentLengthLong()==LanProbe.BYTES && "identity".equals(lan.getHeaderField("Content-Encoding"));
                assert "no-store".equals(lan.getHeaderField("Cache-Control"));
                assert LanProbe.sharedGate().open()==null;
                int received=0;try(InputStream in=lan.getInputStream()){
                    byte[] chunk=new byte[32768];
                    for(int n;(n=in.read(chunk))!=-1;)received+=n;
                }
                assert received==LanProbe.BYTES:received;
            }finally{lan.disconnect();}
            assert call(client,origin,p+"lan-test","POST","{}",admin,access,origin).status==503;
            assert call(client,origin,p+"command","POST",command,admin,null,origin).status==403;
            assert call(client,origin,p+"command","POST",command,admin,access,"https://outside.example").status==403;
            assert call(client,origin,p+"command","POST","{\"command\":\"SHELL\"}",admin,access,origin).status==400;
            assert commands.get()==0;
            assert call(client,origin,p+"command","POST",command,admin,access,origin).status==200&&commands.get()==1;
            assert prepareDrop(client,origin,null,null,origin,"00000000","fixture.png",64).status==401;
            NodeDrop.Consent consent=drop.issue(2L*1024*1024*1024);assert consent!=null;
            String receiveCode=consent.code;
            assert prepareDrop(client,origin,reader,csrf,origin,receiveCode,"fixture.png",64).status==403;
            assert prepareDrop(client,origin,admin,null,origin,receiveCode,"fixture.png",64).status==403;
            assert prepareDrop(client,origin,admin,access,"https://outside.example",receiveCode,"fixture.png",64).status==403;
            assert prepareDrop(client,origin,admin,access,origin,receiveCode,"../fixture.png",64).status==400;
            assert prepareDrop(client,origin,admin,access,origin,receiveCode,"fixture.png",3L*1024*1024*1024).status==400;
            assert declaredDrop(client,origin,admin,access,3L*1024*1024*1024)==403;
            assert declaredDrop(client,origin,admin,access,8L*1024*1024*1024+1)==400;
            long filesize=70L*1024*1024+16;
            Answer plan=prepareDrop(client,origin,admin,access,origin,receiveCode,"fixture.png",filesize);
            assert plan.status==200;
            String ticket=new JSONObject(plan.body).getString("ticket");
            assert prepareDrop(client,origin,admin,access,origin,receiveCode,"fixture.png",filesize).status==403;
            assert drop(client,origin,reader,csrf,origin,ticket,64,false)==403;
            assert drop(client,origin,admin,access,origin,ticket,64,true)==400;
            assert drop(client,origin,admin,access,origin,ticket,64,false)==403;
            assert drop(client,origin,admin,access,origin,ticket,filesize,false)==200;
            assert drop.receipt()!=null&&drop.receipt().length()==filesize;
            assert drop(client,origin,admin,access,origin,ticket,64,false)==403;
            String panelStatus=call(client,origin,p+"status","GET",null,admin,null,null).body;
            assert !panelStatus.contains("fixture.png")&&!panelStatus.contains(receiveCode)&&!panelStatus.contains(ticket)&&!panelStatus.contains("dropName");
            assert !new JSONObject(call(client,origin,p+"status","GET",null,reader,null,null).body).has("dropCapacity");
            assert drop.deleteReceipt();
            assert drop(client,origin,admin,access,origin,ticket,64,false)==403;
            byte[] qBytes=new byte[128];System.arraycopy(new byte[]{(byte)137,80,78,71,13,10,26,10},0,qBytes,0,8);
            String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(qBytes));
            JSONObject fileEntry=new JSONObject().put("name","queue.png").put("mime","image/png").put("bytes",128);
            String manifest=new JSONObject().put("items",new org.json.JSONArray().put(fileEntry)).toString();
            assert call(client,origin,p+"queue-request","POST",manifest,reader,csrf,origin).status==403;
            assert call(client,origin,p+"queue-request","POST",manifest,admin,null,origin).status==403;
            assert call(client,origin,p+"queue-request","POST",manifest,admin,access,"https://outside.example").status==403;
            Answer requested=call(client,origin,p+"queue-request","POST",manifest,admin,access,origin);
            assert requested.status==200:requested.body;
            String qid=new JSONObject(requested.body).getString("id");
            JSONObject prep=new JSONObject(fileEntry.toString()).put("id",qid).put("index",0).put("sha256",digest);
            assert call(client,origin,p+"queue-prepare","POST",prep.toString(),admin,access,origin).status==403;
            assert queue.approve(qid,true);
            Answer prepared=call(client,origin,p+"queue-prepare","POST",prep.toString(),admin,access,origin);
            assert prepared.status==200:prepared.body;
            String qTicket=new JSONObject(prepared.body).getString("ticket");
            assert queueUpload(client,origin,reader,csrf,qid,qTicket,qBytes)==403;
            assert queueUpload(client,origin,admin,access,qid,qTicket,qBytes)==200;
            assert queueUpload(client,origin,admin,access,qid,qTicket,qBytes)==403;
            assert new File(queueDir,"queue.png").length()==128;
            assert !call(client,origin,p+"status","GET",null,admin,null,null).body.contains("queue.png");
            assert call(client,origin,p+"logout","POST","{}",admin,access,origin).status==200;
            assert call(client,origin,p+"status","GET",null,admin,null,null).status==401;
            enabled.set(false);
            assert call(client,origin,p+"status","GET",null,reader,null,null).status==403;
            System.out.println("Panel real HTTPS: trusted fixture, unauthorized denial, role/CSRF/origin, command allowlist, Drop >64 MiB streaming + >2 GiB Content-Length + preflight role/CSRF/origin/ticket, logout and disabled listener");
        }finally{http.stop();queue.cancel();for(File f:queueDir.listFiles())f.delete();queueDir.delete();drop.cancel();if(drop.receipt()!=null)drop.deleteReceipt();inbox.delete();}
    }
}
