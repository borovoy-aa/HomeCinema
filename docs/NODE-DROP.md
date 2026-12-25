# NODE Drop — local receipt, candidate MVP

One app-private inbox, not an external server or full NAS. The existing locally-bound
Panel HTTPS socket and its four-client limit are reused. No new service, auth token
store, runtime process, background scanner, or public listener.

## How to use

1. On the serving Android phone: Server → Settings → NODE Panel. Enable panel;
   establish certificate trust and pair your own browser with **Управление** role.
2. On the phone's NODE Drop card press **Разрешить приём файла**, explicitly
   confirm. Use the separate eight-digit code in NODE Drop in the connected browser.
3. Pick a single standard JPEG/PNG/PDF/MP4/MOV/MKV/WebM (16 bytes–64 MiB, standard
   file signature and safe name, no path). File name permits letters, digits,
   spaces, period, underscore, hyphen and parentheses; rejects leading dots,
   slashes, controls, executable extensions. Some unusual media headers are
   intentionally rejected. No automatic upload or retry.
4. After the browser confirms exact completed bytes, the phone displays the file
   name and size. Use the explicit Android share chooser to export to another
   authorized destination. Delete confirmation releases this one slot. The file
   is not added to the read-only SAF media library and does not open automatically.

## Safety/resource design

- Opt-in is a separately issued code, valid for up to two minutes end-to-end,
  five incorrect attempts; a matching code opens exactly one transfer, consumed
  even on I/O/format failure. It is never included in remote status/logs.
- Exact Origin/Host, HTTPS, admin cookie and CSRF are checked before file input.
  Reject query parameters, chunked/encoded body, invalid content length and type.
  Panel's 4-client cap remains. Read-only sessions cannot receive. Auth and
  panel availability also checked during buffering and immediately before commit.
- A single 32 KiB buffer; File is passed directly to browser fetch, not converted
  to Base64/ArrayBuffer. NanoHTTPD's parseBody is intentionally not used for file
  uploads. Local disk reserve 128 MiB, checked at start, each MiB and before
  commit; file maximum 64 MiB. Header check is not a malware scanner.
- Private fixed directory, no path parameters, no overwrite, temporary .incoming
  cleaned on failure and on new-process initialization. Only a full synced file
  is renamed to its final validated name. Completed receipt persists until
  explicitly deleted, including after process restart. No externally shared
  write grant; Android FileProvider issues temporary read-only URI to selected
  external share recipient.
- Phone cancel, disabled panel, address/listener change or revoke cancel the
  exact active socket; connection timeout and on-demand deadline watchdog bound
  stuck reads. Existing listener shutdown closes all sockets. Browser cancel,
  hidden tab or deadline aborts request, but a race with complete commit may
  leave a valid file; UI does not claim the server rolled it back. Logs are
  operational codes only and no file name/code appears in browser status.
- On-demand Java streams are natural on Android/NanoHTTPD; moving bytes through
  JNI just for Rust would add copies/complexity. No permanent worker added.

## Tests / limitations

JVM gate allows no unapproved file, enforces expiry/attempts, filename/format,
one slot, no overwrite, replay denial, cancellation and low-space cleanup.
Real trusted loopback HTTPS sends 2 MiB synthetic data through actual endpoint
and asserts unauthorized/read-only/CSRF/cross-origin/oversize-shape denial and
no filename/code in status. Browser handler tests verify explicit admin action,
File passed directly, exact confirmation, cancellation and no duplicate transfer.
Flutter widget tests cover phone consent and explicit receipt actions.

Physical Mi 8 (disk pressure, interruption, Android share menu) and actual
Safari/iPhone HTTPS/File upload are still required before beta. No claims about
full-length movies, resumable uploads or arbitrary-file storage. Future work:
user-selected SAF destination with safe write authorization, explicit larger
quota/resume, progress and more formats once device resource/profile data exists.
