# Review 39: actual Prowlarr resolver evidence

The existing Android and guest resolver comparisons are auxiliary, not proof of how Prowlarr/.NET resolved an indexer. A successful direct lookup or HTTP 200 on an unrelated host is not proof either.

This CI-only experiment instruments the **exact pinned** Prowlarr 3.1.0.5799 process with a .NET startup hook. It runs with no default route and only loopback, with a private DNS server and a synthetic TLS search endpoint. Unknown domains are answered NXDOMAIN; the synthetic positive name is not in `/etc/hosts`. Positive and negative lookups are tested via standard Prowlarr API operations, not via a second .NET process. The pinned runtime is .NET 10.0.15; its `Experimental.System.Net.NameResolution` ActivitySource provides `dns.answers` from the exact returned IPAddress array and `error.type`. The hook stores only fixture-host events, expected answer cardinality, error category and process/activity/connection IDs and fixture destination. It excludes URLs, query strings, headers and API tokens.

Acceptance requires all of: actual A answer, actual CLR `dns.answers` contains only the fixture address, selected destination in `ConnectionEstablished`, successful synthetic source search; negative NXDOMAIN, CLR `error.type=host_not_found` and no returned answers, no connection and no stored rejected source. Failure or ambiguity fails the test, not the user-facing search. A reused connection with no new resolution must not be reported as fresh DNS evidence. This isolated Linux fixture is **not** a measurement on Mi 8, not proof of behavior on the home network, and not a provider diagnosis. Do not copy the hook into APK assets or enable it during normal operation.

Run after the pinned real-Prowlarr fixture (same job and commit) with a .NET 8 SDK installed:

```sh
python3 test/test_prowlarr_dns_evidence.py
bash tools/prowlarr-dotnet-dns-fixture.sh
```

References: [Microsoft .NET networking events](https://learn.microsoft.com/dotnet/fundamentals/networking/telemetry/events), [well-known .NET event providers](https://learn.microsoft.com/dotnet/core/diagnostics/well-known-event-providers), [dotnet-trace](https://learn.microsoft.com/dotnet/core/diagnostics/dotnet-trace). EventSource start/stop alone does not include DNS answers; .NET 10 ActivitySource supplies actual return values ([runtime source](https://github.com/dotnet/runtime/blob/v10.0.0/src/libraries/System.Net.NameResolution/src/System/Net/NameResolutionTelemetry.cs#L143-L216)). Wire reply and socket destination are separately required; EventSource correlation is supplementary. Local fixture validation tests include missing event, wrong PID, wrong address, absent wire DNS, and absent actual request. On-device evidence remains unverified.
