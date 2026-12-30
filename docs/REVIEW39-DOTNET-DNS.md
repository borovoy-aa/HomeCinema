# Review 39: actual Prowlarr resolver evidence

The existing Android and guest resolver comparisons are auxiliary, not proof of how Prowlarr/.NET resolved an indexer. A successful direct lookup or HTTP 200 on an unrelated host is not proof either.

This CI-only experiment instruments the **exact pinned** Prowlarr 3.1.0.5799 process with a .NET startup hook. It runs with no default route and only loopback, with a private DNS server and a synthetic TLS search endpoint. Unknown domains are answered NXDOMAIN; the synthetic positive name is not in `/etc/hosts`. Positive and negative lookups are tested via standard Prowlarr API operations, not via a second .NET process. The hook records only fixture-host resolution events and the process ID, activity ID, connection ID and destination of its matching connection events. It excludes URLs, query strings, headers and API tokens.

Acceptance requires all of: actual A answer, real .NET `ResolutionStart` and matched successful `ResolutionStop`, selected destination in `ConnectionEstablished`, successful synthetic source search; negative NXDOMAIN, matched `ResolutionFailed` and `ResolutionStop`, no connection and no stored rejected source. Failure or ambiguity fails the test, not the user-facing search. A reused connection with no new resolution must not be reported as fresh DNS evidence. This isolated Linux fixture is **not** a measurement on Mi 8, not proof of behavior on the home network, and not a provider diagnosis. Do not copy the hook into APK assets or enable it during normal operation.

Run after the pinned real-Prowlarr fixture (same job and commit) with a .NET 8 SDK installed:

```sh
python3 test/test_prowlarr_dns_evidence.py
bash tools/prowlarr-dotnet-dns-fixture.sh
```

References: [Microsoft .NET networking events](https://learn.microsoft.com/dotnet/fundamentals/networking/telemetry/events), [well-known .NET event providers](https://learn.microsoft.com/dotnet/core/diagnostics/well-known-event-providers), [dotnet-trace](https://learn.microsoft.com/dotnet/core/diagnostics/dotnet-trace). DNS events alone do not include all resolved IPs; the wire reply and correlated request's socket destination supply separate evidence. Local fixture validation tests include missing event, wrong PID, wrong address, absent wire DNS, and absent actual request. On-device evidence remains unverified.
