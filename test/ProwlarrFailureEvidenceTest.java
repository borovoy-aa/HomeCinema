package dev.hck.homecinema;
import java.time.Instant;
import java.util.*;
import org.json.*;

public final class ProwlarrFailureEvidenceTest {
    static final Instant NOW=Instant.parse("2026-12-27T12:42:21Z");
    static final ProwlarrFailureEvidence.Subject SOURCE=new ProwlarrFailureEvidence.Subject("Authorized test","authorized.example.org");
    static JSONObject record(String message,String type,String exception){
        return new JSONObject().put("time",NOW.toString()).put("logger","Cardigann")
            .put("level","warn").put("message",message).put("exceptionType",type).put("exception",exception);
    }
    static ProwlarrFailureEvidence.Category category(JSONObject... records){
        return ProwlarrFailureEvidence.classify(new JSONObject().put("records",new JSONArray(Arrays.asList(records))).toString(),SOURCE,NOW,NOW.plusSeconds(3));
    }
    static void expect(String category,JSONObject record){
        assert category(record).wire.equals(category):category(record)+" expected "+category;
        Map<String,Object> redacted=new HashMap<>();category(record).put(redacted);
        assert !redacted.toString().contains("private-")&&!redacted.toString().contains("authorized.example.org");
    }
    public static void main(String[] args){
        String request="Unable to connect to indexer [https://authorized.example.org/search?q=private-query]. This is typically caused by DNS/SSL issues.";
        String http="System.Net.Http.HttpRequestException",inner="System.Net.Sockets.SocketException";
        expect("dns",record(request,http,http+": Name or service not known (authorized.example.org:443)\n ---> "+inner+" (-2): Name or service not known"));
        expect("connect",record(request,http,http+": Connection refused (authorized.example.org:443)\n ---> "+inner+" (111): Connection refused"));
        String again=http+": Resource temporarily unavailable (authorized.example.org:443) ---> "+inner+" (00000001, 11): Resource temporarily unavailable";
        expect("dns",record(request,http,again+"\n   at System.Net.Dns.GetHostEntryOrAddressesCore(String hostName, Boolean justAddresses, AddressFamily addressFamily, Nullable`1 activityOrDefault)"));
        expect("unknown",record(request,http,again+"\n   at System.Net.Sockets.Socket.ConnectAsync(SocketAsyncEventArgs e)"));
        expect("unknown",record(request,http,http+": Resource temporarily unavailable (authorized.example.org:443)"));

        expect("tls",record(request,http,http+": The SSL connection could not be established, see inner exception.\n ---> System.Security.Authentication.AuthenticationException: Authentication failed"));
        expect("timeout",record("Unable to connect to indexer, possibly due to a timeout. [https://authorized.example.org/search]", "System.Threading.Tasks.TaskCanceledException",""));
        expect("auth",record("Invalid Credentials for Authorized test [https://authorized.example.org]", "NzbDrone.Core.Indexers.Exceptions.IndexerAuthException",""));
        expect("rate_limit",record("Request Limit reached for Authorized test. Disabled for 00:05:00","NzbDrone.Common.Http.TooManyRequestsException","private-secret"));
        expect("rate_limit",record("Request Limit reached for Authorized test. Disabled for 00:05:00","NzbDrone.Core.Indexers.Exceptions.RequestLimitReachedException","private-secret"));
        expect("access_denied",record("Cloudflare protection detected for [Authorized test], Flaresolverr may be required.","NzbDrone.Core.Http.CloudFlare.CloudFlareProtectionException",""));
        String h="NzbDrone.Common.Http.HttpException";
        JSONObject upstream=record("Unable to connect to Authorized test at [https://authorized.example.org]. Indexer's server is unavailable. Try again later.",h,h+": HTTP request failed: [503:ServiceUnavailable] [GET] at [https://authorized.example.org]"+ "\nprivate-response-body");
        expect("upstream",upstream);
        expect("upstream",new JSONObject(upstream.toString()).put("exception",upstream.getString("exception")+"\n ---> System.Security.Authentication.AuthenticationException: title in remote response"));
        expect("auth",record("Authorized test HTTP request failed: [401:Unauthorized]",h,h+": HTTP request failed: [401:Unauthorized] [GET] at [https://authorized.example.org]"));
        expect("unknown",record(request,http,http+": Unspecified network issue"));
        expect("unknown",record(request.replace("authorized.example.org","unrelated.example.org"),http,http+": Name or service not known"));
        expect("unknown",record("Invalid Credentials for Authorized test 2 [https://unrelated.example.org]","NzbDrone.Core.Indexers.Exceptions.IndexerAuthException",""));
        expect("unknown",record(request,http,http+": Generic failure\nprivate-response-body\n ---> "+inner+": Connection refused"));
        expect("unknown",record(request,http,http+": Name or service not known").put("time",NOW.minusSeconds(3).toString()));
        expect("unknown",record(request,http,http+": Name or service not known").put("level","info"));
        assert category(upstream,record("Invalid Credentials for Authorized test [https://authorized.example.org]","NzbDrone.Core.Indexers.Exceptions.IndexerAuthException","")).wire.equals("unknown");
        assert ProwlarrFailureEvidence.classify("{}",SOURCE,NOW,NOW).wire.equals("unknown");
        assert ProwlarrFailureEvidence.classify(new JSONObject().put("records",new JSONArray().put(upstream)).toString(),SOURCE,null,NOW).wire.equals("unknown");
        assert ProwlarrFailureEvidence.classify(new JSONObject().put("records",new JSONArray().put(upstream)).toString(),SOURCE,NOW,NOW.plusSeconds(86401)).wire.equals("unknown");
        System.out.println("Prowlarr failure evidence: typed categories, unique source+time correlation, bounded privacy and unknown fallbacks PASS");
    }
}
