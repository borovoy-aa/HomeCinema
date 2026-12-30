using System.Diagnostics;
using System.Diagnostics.Tracing;
using System.Text.Json;

// CI only. No application APK or deployment bundle includes this assembly.
public static class StartupHook
{
    private static Probe? listener;
    private static ActivityListener? activityListener;
    public static void Initialize()
    {
        var path = Environment.GetEnvironmentVariable("NODE01_DNS_EVIDENCE");
        if (string.IsNullOrEmpty(path)) return;
        listener = new Probe(path);
        // The pinned Prowlarr runtime is .NET 10. Its DNS ActivitySource exposes
        // the actual array returned by the in-process resolver, unlike EventSource.
        activityListener = new ActivityListener
        {
            ShouldListenTo = s => s.Name == "Experimental.System.Net.NameResolution",
            Sample = (ref ActivityCreationOptions<ActivityContext> _) => ActivitySamplingResult.AllDataAndRecorded,
            SampleUsingParentId = (ref ActivityCreationOptions<string> _) => ActivitySamplingResult.AllDataAndRecorded,
            ActivityStopped = listener.Resolved
        };
        ActivitySource.AddActivityListener(activityListener);
    }

    private sealed class Probe : EventListener
    {
        private readonly string? path;
        private readonly object gate = new();
        private readonly HashSet<Guid> activities = new();
        private static bool IsFixture(string? host) => host is "node01-dns-ok.test" or "node01-dns-missing.test";
        public Probe(string output)
        {
            path = output;
            Write(new { kind = "hook", pid = Environment.ProcessId, runtime = Environment.Version.ToString() });
        }
        protected override void OnEventSourceCreated(EventSource source)
        {
            if (source.Name == "System.Threading.Tasks.TplEventSource")
                EnableEvents(source, EventLevel.Informational, (EventKeywords)0x80);
            else if (source.Name is "System.Net.NameResolution" or "System.Net.Http")
                EnableEvents(source, EventLevel.Informational);
        }
        protected override void OnEventWritten(EventWrittenEventArgs ev)
        {
            // Base EventListener constructor can dispatch before fields initialize.
            if (path == null) return;
            string? Payload(string name)
            {
                var names = ev.PayloadNames;
                if (names == null || ev.Payload == null) return null;
                for (int i = 0; i < names.Count; i++)
                    if (names[i] == name) return ev.Payload[i]?.ToString();
                return null;
            }
            var activity = ev.ActivityId;
            if (ev.EventSource.Name == "System.Net.NameResolution")
            {
                if (ev.EventName == "ResolutionStart")
                {
                    var host = Payload("hostNameOrAddress");
                    if (!IsFixture(host)) return;
                    lock (gate) if (activity != Guid.Empty) activities.Add(activity);
                    Write(new { kind = "dns-start", pid = Environment.ProcessId, activity, host });
                }
                else if (ev.EventName is "ResolutionStop" or "ResolutionFailed")
                {
                    // A Stop without a uniquely observed Start is not success.
                    lock (gate)
                    {
                        if (activity == Guid.Empty || !activities.Contains(activity)) return;
                        if (ev.EventName == "ResolutionStop") activities.Remove(activity);
                    }
                    Write(new { kind = ev.EventName == "ResolutionStop" ? "dns-stop" : "dns-failed", pid = Environment.ProcessId, activity });
                }
            }
            else if (ev.EventSource.Name == "System.Net.Http" && ev.EventName == "ConnectionEstablished")
            {
                var host = Payload("host");
                if (IsFixture(host))
                    Write(new { kind = "connection", pid = Environment.ProcessId, activity, host,
                        address = Payload("remoteAddress"), connection = Payload("connectionId") });
            }
        }
        public void Resolved(Activity span)
        {
            if (span.OperationName != "Experimental.System.Net.NameResolution.DnsLookup") return;
            var host = span.GetTagItem("dns.question.name") as string;
            if (!IsFixture(host)) return;
            var answers = span.GetTagItem("dns.answers") as string[] ?? Array.Empty<string>();
            // Never write other addresses: capture precisely whether the fixture
            // answer really entered this CLR's return value, and its cardinality.
            var expected = answers.Count(a => a == "11.255.255.254" || a == "::ffff:11.255.255.254");
            var error = span.GetTagItem("error.type") as string;
            var category = error is "host_not_found" or "try_again" or "no_recovery" or "address_family_not_supported" ? error : error == null ? null : "other";
            Write(new { kind = "dns-answer", pid = Environment.ProcessId, host, span = span.SpanId.ToString(),
                count = answers.Length, expected, error = category, failed = span.Status == ActivityStatusCode.Error });
        }
        private void Write(object record)
        {
            // Only synthetic fixture host names, event/activity IDs, and socket
            // destination are written. No paths, headers, queries, or errors.
            lock (gate) File.AppendAllText(path!, JsonSerializer.Serialize(record) + "\n");
        }
    }
}
