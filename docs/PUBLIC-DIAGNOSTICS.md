# NODE01: manual public diagnostic export

The existing local text-file export is unchanged. The new GitHub screen in
Diagnostics sends only on an explicit button press, to the fixed public
`borovoy-aa/HomeCinema#1` issue. There is no automatic upload, periodic poll,
credential in the APK, or modification to repository contents.

## One-time setup on the phone

1. In GitHub settings create a **fine-grained** personal access token, with an
   expiration and only the HomeCinema repository as its target. Set Issues to
   Read and write. GitHub also requires its default metadata permission.
2. In NODE01 Diagnostics, open GitHub export. Paste the token in the obscured
   field and explicitly consent to publishing numeric events in public.
3. NODE01 checks repository identity/public visibility and that issue #1 is
   open and unlocked, then encrypts the token with an AndroidKeyStore AES-GCM
   key. GitHub read access alone cannot prove issue-write access; the first
   explicit POST is the real test.
4. When testing again, use «Отправить диагностику в публичный issue #1».
   Optional preview shows the exact first projected event rows. Disable the
   integration to erase the encrypted token and its key locally; separately
   revoke the token in GitHub settings to invalidate it remotely.

The public report is readable by anyone. It contains app release version,
anonymized TV slots, numeric metrics, fixed event codes and relative
timestamps. It does not include absolute event dates, query strings, film
titles, URLs, IP addresses, user/device IDs, arbitrary messages, profiles or
credentials. Numeric event durations, app actions and local slot relationships
are still visible; use the local export instead if that is not acceptable.
The source journal is bounded and rotates; previously evicted historical
events cannot be recovered. Invalid/out-of-schema event count is shown as
`rejected`. The public projector rejects every unknown event code, even if
such a code is added to the local journal later. Update the explicit
projection schema when adding a new public event.

## Report format and failures

Each numbered comment is limited to a 45,000-character ASCII row block,
with one report UUID shared across the parts. The maximum input size is
1,200 KiB, maximum 30 parts. Oversized input is refused, not truncated.
Each row has 8 columns separated by tabs:
`slot, received_ms, event_ms, row, event, a, b, c`.
Slot 0 is the phone, other slots are local anonymous TV aliases. Event and
received times share one relative origin; row is report-local, not original
journal sequence. Use the enum semantics in PhoneTrace / Journal and call
sites to interpret a,b,c. This differs from the raw local-file schema.

The progress result reports confirmed comments and total, plus last confirmed
comment URL when available. No automatic retry on partial or ambiguous
network errors: a POST can have succeeded despite a lost response. Check
the issue before another manual submission. Existing local file export is
the fallback when GitHub cannot be reached or a report exceeds the limits.

No actual GitHub issue POST is exercised by automated tests. Tests use a
fake transport and synthetic events. Android Keystore and UI behavior must
also be checked on the device.
