# NODE Drop — local receipt (large-file upgrade candidate)

One app-private inbox, not an external server or full NAS. The existing locally-bound
Panel HTTPS socket and its four-client limit are reused. No new service, persistent
auth token store, runtime process, background scanner, or public listener.

## How to use

1. On the serving Android phone: Server → Settings → NODE Panel. Enable panel;
   establish certificate trust and pair your own browser with **Управление** role.
2. On the phone's NODE Drop card press **Разрешить приём файла**. Choose a quota
   from 256 MiB / 1 GiB / 2 GiB / 4 GiB / 8 GiB presets that fit, or the exact
   available maximum. Available capacity is min(8 GiB, usable bytes minus
   **512 MiB** reserve) and exact bytes are displayed. If disk changes, the actual
   consent limit is clamped down and shown with the code.
3. Enter the separate eight-digit code in NODE Drop in the connected browser
   (2 minutes). Pick one standard JPEG/PNG/PDF/MP4/MOV/MKV/WebM (16 bytes to the
   approved quota, standard file signature and safe name, no path). File name
   permits letters, digits, spaces, period, underscore, hyphen, parentheses;
   rejects leading dots, slashes, controls and executable extensions.
   Some unusual media headers are intentionally rejected.
4. Browser first sends only a small metadata request and receives a one-use
   ticket bound to that admin session, exact name and long byte count. It sends
   the File only on success. Ticket start window 45 s; the code is not valid
   for replay. Browser shows bytes sent; phone shows bytes actually written.
   Only exact complete confirmation means saved.
5. After the browser confirms completed bytes, the phone displays the file
   name and size. Use the explicit Android share chooser to export to another
   authorized destination. Delete confirmation releases this one slot. The file
   is not added to the read-only SAF media library and does not open automatically.

## Safety/resource design

- Consent for one file, not a standing upload permission. Five incorrect code
  attempts; code expires after 2 min. A matching code with valid metadata
  consumes it for one ticket. Ticket is volatile, hashed, tied to one session
  and exact size. If selected quota or current disk is insufficient the preflight
  rejects before the data body. Phone capacity and active limit can be read only by
  authenticated admin browser; file name, code, token never enter panel status/logs.
- Exact Origin/Host, HTTPS, admin cookie and CSRF checked before preflight/file
  input. Reject query parameters, chunked/encoded body, invalid content length
  and type. Decimal long Content-Length from 16 bytes through 8589934592 bytes
  (8 GiB); no int cast of full byte count. Panel 4-client cap remains. Auth
  and panel availability also checked during buffering and before commit.
- The original 64 MiB was a prototype policy cap, not the NanoHTTPD limit.
  NanoHTTPD 2.3.1 request input is consumed directly; parseBody is only used for
  tiny metadata JSON, never the large upload. A single 32 KiB buffer. Browser
  sends a File directly via XHR for progress, not Base64/ArrayBuffer. Its CSP
  connect-src 'self' restricts requests to this local HTTPS panel.
- 512 MiB disk reserve is checked during preflight, on upload start, each MiB
  and before commit. Max 8 GiB even on spacious devices. No automatic retry;
  old completed file must be explicitly removed before replacing. Header check
  is not a malware scanner.
- Private fixed directory, no path parameters, no overwrite, temporary .incoming
  cleaned on failure and on new-process initialization. Only full synced file
  renamed to validated final name. Completed receipt persists across restart
  until explicitly deleted. Only temporary read-only URI grants to user-selected
  Android share destinations.
- Authorization/start windows independent of transmission. Active deadline:
  two-minute margin plus size at 0.5 MiB/s, minimum 5 minutes, hard cap 2 hours.
  The upload socket alone has a 20-second idle read timeout. A single on-demand
  watchdog aborts its exact socket on active deadline. Phone cancel, disabled
  panel, IP/listener change, expiry or revoke also cancel. Routine renewal is
  deferred while a still-valid listener is serving a transfer. Browser cancel
  aborts the active request, but if commit finished in the race, the valid file
  may already be saved. Switching tabs no longer automatically aborts Drop;
  Safari/Android may suspend a hidden tab, causing idle timeout. Keep browser
  open; no background transfer guarantee or partial resume.
- On-demand Java streams are natural on Android/NanoHTTPD; moving bytes through
  JNI just for Rust would add copies/complexity. No permanent worker added.

## Tests / limitations

JVM tests exercise 2, 3 and 8 GiB boundary arithmetic, exact selected/dynamic
quota, session/size ticket binding and expiry, independent active timeout,
invalid names/formats, no overwrite, cancel/revoke, low disk/cleanup and a
generated 70 MiB file with a maximum read block of 32 KiB. Real trusted loopback
HTTPS sends a 70 MiB synthetic file through actual endpoint, verifies a 3 GiB
declared Content-Length reaches ticket rejection without sending any data,
and rejects 8 GiB + 1 byte. Browser mock passes a 3 GiB File object without
allocating data, checks preflight denial before upload, progress/exact
confirmation, cancellation and no duplicate transfer. Flutter fixture selects
2 GiB from a 3 GiB available capacity and verifies effective quota/consent.

**Physical Mi 8 and Safari/iPhone are still required:** real multi-gigabyte
file transfer, disk pressure and throughput/temperature, OS interruptions,
share chooser and progress. The 8 GiB limit is supported by the implementation
and boundary tests, not yet an end-to-end physical 8 GiB measurement. No
arbitrary-file storage, background guarantee, or resume. Future work:
user-selected SAF destination with write authorization, resumable sessions,
larger per-device quotas after sustained physical measurements.
