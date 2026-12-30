using System.Diagnostics.Tracing;
using System.Text.Json;
using System.Collections.Concurrent;

// CI only. No application APK or deployment bundle includes this assembly.
public static class StartupHook
{
    private static Probe? listener;
    public static void Initialize()
    {
        var path = Environment.GetEnvironmentVariable("NODE01_DNS_EVIDENCE");
        if (string.IsNullOrEmpty(path)) return;
        listener = new Probe(path);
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
        private void Write(object record)
        {
            // Only synthetic fixture host names, event/activity IDs, and socket
            // destination are written. No paths, headers, queries, or errors.
            lock (gate) File.AppendAllText(path!, JsonSerializer.Serialize(record) + "\n");
        }
    }
}
