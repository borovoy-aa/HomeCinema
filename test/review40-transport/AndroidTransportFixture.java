package dev.hck.homecinema;

import android.os.Build;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Test DEX only. Genuine platform HttpURLConnection and phone ParserSearch.
 * The loopback server counts full HTTP GETs (not accepted TCP sockets). */
public final class AndroidTransportFixture {
    private static final String HASH = "1234567890123456789012345678901234567890";
    private static final String MAGNET = "magnet:?xt=urn:btih:" + HASH + "&tr=https%3A%2F%2Ftracker.example%2Fannounce";
    private static void require(boolean v, String m) { if (!v) throw new AssertionError(m); }

    static final class Server implements AutoCloseable {
        final ServerSocket listener;
        final Thread worker;
        final String mode, base;
        final Map<String,Integer> gets = new LinkedHashMap<>();
        volatile boolean done,sourcePaused=true;
        volatile Throwable error;
        Server(String mode) throws IOException {
            this.mode = mode;
            listener = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
            base = "http://127.0.0.1:" + listener.getLocalPort();
            worker = new Thread(() -> {
                try {
                    while (!done) {
                        try (Socket client = listener.accept()) { request(client); }
                    }
                } catch (Exception | AssertionError e) { if (!done) error = e; }
            }, "local-counting-server");
            worker.setDaemon(true);
            worker.start();
        }
        synchronized int count() { int sum=0; for(int n:gets.values()) sum+=n; return sum; }
        synchronized int keys() { return gets.size(); }
        synchronized int observe(String path) {
            int n=gets.getOrDefault(path,0)+1;
            gets.put(path,n); return n;
        }
        void request(Socket client) throws Exception {
            client.setSoTimeout(2500);
            BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(),StandardCharsets.US_ASCII));
            String line=in.readLine();
            if (line==null) return; // A socket alone is not a request.
            String[] parts=line.split(" ");
            require(parts.length==3 && "GET".equals(parts[0]),"unexpected request");
            String path=parts[1];
            for(int i=0;;i++) {
                String h=in.readLine(); require(h!=null && i<40,"incomplete/oversized headers");
                if(h.isEmpty()) break;
            }
            if(path.startsWith("/1/download?n=")) {
                int nth=observe(path);
                if(mode.equals("close") || (mode.equals("failThenGood") && nth==1)) return;
                if(mode.equals("cut")) { response(client,"200 OK","",1024,"x"); return; }
                if(mode.equals("badChunk")) {
                    // Complete response, but an invalid chunk-size token; not a cut fixed-length body.
                    OutputStream out=client.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n"+
                        "ZZ\r\nx\r\n0\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.flush(); return;
                }
                if(mode.equals("bad")) { response(client,"200 OK","",3,"bad"); return; }
                if(mode.equals("503")) { response(client,"503 Service Unavailable","Retry-After: 120\r\n",0,""); return; }
                response(client,"302 Found","Location: "+MAGNET+"\r\n",0,""); return;
            }
            String body;
            if(mode.equals("selectedClose") && path.startsWith("/api/v1/search?")) {
                observe(path);
                if(path.endsWith("&indexerIds=2")) return; // Complete GET; intentionally close before headers.
                require(path.endsWith("&indexerIds=1"),"unexpected selected scope");
                body="[]";
            } else if(mode.equals("selectedClose") && path.equals("/api/v1/indexer"))
                body="[{\"id\":1,\"enable\":true,\"protocol\":\"torrent\"},{\"id\":2,\"enable\":true,\"protocol\":\"torrent\"}]";
            else if(mode.equals("selectedClose") && path.equals("/api/v1/indexerstatus"))
                body=sourcePaused?"[{\"indexerId\":2,\"disabledTill\":\"2100-01-01T00:00:00Z\"}]":"[]";
            else if(mode.equals("selectedClose") && path.equals("/api/v1/indexerproxy")) body="[]";
            else if(path.equals("/api/v1/indexer")) body="[{\"id\":1,\"enable\":true,\"protocol\":\"torrent\"}]";
            else if(path.equals("/api/v1/indexerstatus")) body="[]";
            else if(path.startsWith("/api/v1/search?")) {
                JSONArray rows=new JSONArray();
                for(int n=0;n<6;n++) rows.put(new JSONObject().put("protocol","torrent").put("indexerId",1)
                    .put("infoHash",HASH).put("title","Item"+n).put("downloadUrl",base+"/1/download?n="+n));
                body=rows.toString();
            } else throw new IOException("unexpected fixture path");
            response(client,"200 OK","",body.getBytes(StandardCharsets.UTF_8).length,body);
        }
        static void response(Socket client,String status,String headers,int length,String body) throws IOException {
            OutputStream out=client.getOutputStream();
            out.write(("HTTP/1.1 "+status+"\r\n"+headers+"Content-Length: "+length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(body.getBytes(StandardCharsets.UTF_8)); out.flush();
        }
        public void close() throws Exception {
            done=true;listener.close();worker.join(3000);
            SearchResults.WAITS.clearForTest(base);
            require(!worker.isAlive(),"fixture worker stuck");
            require(error==null,"fixture server: "+error);
        }
    }

    private static void run(String mode, boolean baseline) throws Exception {
        try(Server s=new Server(mode)) {
            ParserSearch.Result r=ParserSearch.search(s.base,"fixture-only","probe","search",Collections.emptyList(),6000);
            int attempts=r.accounting.attempted, actual=s.count(), unique=s.keys(), rows=r.rows.length();
            String reason=r.accounting.failureReason();
            System.out.println("ART mode="+mode+" logical="+attempts+" get="+actual+" unique="+unique+
                " rows="+rows+" reason="+reason+" resolver="+r.accounting.resolverCode+" retry="+r.accounting.resolverRetry);
            if(mode.equals("503")) {
                require(attempts==1 && actual==1 && unique==1 && r.accounting.resolverCode==503 &&
                    r.accounting.resolverRetry>=119 && r.accounting.resolverRetry<=120,"503 admission/Retry-After");
                try{
                    ParserSearch.search(s.base,"fixture-only","again","search",Collections.emptyList(),6000);
                    throw new AssertionError("503 hold allowed another search");
                }catch(ParserSearch.LocalServiceUnavailable expected){ require(s.count()==1,"503 sent a second GET"); }
                return;
            }
            require(attempts==4 && unique==4 && actual>=attempts, "wrong admission/GET count: "+mode);
            if(mode.equals("close") || mode.equals("cut")) {
                require(rows==0,"broken body selectable");
                if(!baseline) require("transport".equals(reason), mode+" classified as "+reason);
            } else if(mode.equals("bad") || mode.equals("badChunk")) require(actual==4 && rows==0 && "malformed".equals(reason),"bad body: "+mode);
            else if(mode.equals("clean")) require(actual==4 && rows==4,"clean control");
            else {
                // A transport may retry a GET internally, or not. The product
                // must never re-admit it on its own or select a failed response.
                int replied=0;
                synchronized(s){ for(int perPath:s.gets.values()) if(perPath>1) replied++; }
                require(rows==replied,"ready rows without a successful response");
                if(!baseline && rows<4) require("transport".equals(reason),"dropped request misclassified");
            }
        }
    }
    // Independent wire observation, after product counters above: certain
    // platforms throw at read(), others expose early EOF as a short byte[].
    // Log only a synthetic exception class, never messages, URLs or content.
    private static void observeCut() throws Exception {
        try(Server s=new Server("cut")) {
            HttpURLConnection c=(HttpURLConnection)new URL(s.base+"/1/download?n=wire").openConnection();
            try {
                c.setConnectTimeout(2500); c.setReadTimeout(2500); c.setUseCaches(false);
                require(c.getResponseCode()==200 && c.getContentLength()==1024,"wrong fixture framing");
                byte[] body=null; IOException failure=null;
                try { body=dev.hck.diag.ReadBudget.read(c.getInputStream(),1024*1024,
                    dev.hck.diag.ReadBudget.deadline(2500)); } catch(IOException e) { failure=e; }
                require(s.count()==1 && (failure!=null || body.length==1),"cut must throw or be short");
                System.out.println("WIRE cut declared=1024 observed="+
                    (failure==null?"short:"+body.length:failure.getClass().getName()));
            } finally { c.disconnect(); }
        }
    }

    private static void selectedClose() throws Exception {
        try(Server s=new Server("selectedClose")) {
            ParserSearch.Result first=ParserSearch.searchRetained(s.base,"fixture-only","probe","search",Collections.emptyList(),6000,1);
            require(first.rows.length()==0 && first.recovery!=null && s.count()==1,"missing initial scoped empty result");
            s.sourcePaused=false;
            String selectedFingerprint=first.recovery.choices.get(2);
            require(selectedFingerprint!=null,"missing eligible source");
            try {
                first.recovery.run(s.base,"fixture-only","probe",2,selectedFingerprint,()->true);
                throw new AssertionError("closed selected response became a candidate");
            } catch(ParserSearch.SearchError|ParserSearch.SourcesTimeout expected) {}
            int after=s.count()-1;
            try {
                first.recovery.run(s.base,"fixture-only","probe",2,selectedFingerprint,()->true);
                throw new AssertionError("duplicate selected request admitted");
            } catch(ParserSearch.ApiError expected) {}
            require(s.count()-1==after,"duplicate sent a GET");
            System.out.println("ART selectedClose get="+after+" unique="+(s.keys()-1)+" candidate=0 duplicate=denied");
            require(after==1 && s.keys()==2,"selected action retransmitted GET(s): "+after);
        }
    }

    public static void main(String[] args) throws Exception {
        require(args.length==1 && (args[0].equals("baseline")||args[0].equals("candidate")),"expected mode");
        require(Build.VERSION.SDK_INT>=26 && "Dalvik".equals(System.getProperty("java.vm.name")),"not Android ART");
        System.out.println("ANDROID API="+Build.VERSION.SDK_INT+" pass="+args[0]);
        for(String mode:Arrays.asList("close","cut","bad","503","clean","failThenGood")) run(mode,args[0].equals("baseline"));
        run("badChunk",args[0].equals("baseline"));
        observeCut();
        selectedClose();
        System.out.println("ANDROID_TRANSPORT_PASS "+args[0]);
    }
}

// Only telemetry is replaced: the fixture has no app Context or persistent journal.
// All search/admission, read bounds, parsing, and HTTP calls are unmodified.
final class PhoneTrace { static void log(String event,long a,long b,long c) {} }
