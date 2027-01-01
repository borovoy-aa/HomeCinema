# NODE01 TV Files — private, explicitly accepted local receipt candidate

This is the first native TV file module, not a replacement launcher and not
a network filesystem or general-purpose media server.

## User path

1. Choose an explicit phone-side source and one previously paired TV:
   * **NODE Drop**: receive a photo/video from your browser, open the saved
     file, and choose **Сохранить на ТВ**.
   * **Личные медиа**: select a local folder with Android DocumentsUI, then
     a supported video from the current scan. **Сохранить на ТВ** offers an
     independent copy after confirmation. **Смотреть с телефона** streams
     from the phone instead; it is not a saved TV copy.
   An offer alone does not transfer the file.
2. Open **Файлы** in the NODE01 TV Hub (integrated nonexported `.TvFiles`
   Activity). A one-time check shows
   the offer, file name/size and whether the TV has sufficient disk space.
   No offer: use **Проверить предложение** after sending it from the phone.
3. TV user explicitly accepts. Available disk capacity is reported after the
   existing reserve. The station transfers the exact offered file
   once using the paired TV's pinned local HTTPS connection. On-screen
   progress is actual bytes written, with a final integrity check.
4. Open the confirmed local receipt manually; photo decode is sampled and
   performed on the screen worker, video uses Android's local VideoView /
   MediaController. No automatic autoplay on arrival. Unsupported codec/photo
   is an explicit error, not a guessed quality or a promise of hardware decode.
   Delete confirmation removes only this TV copy, not the phone's receipt.
   Press Back returns to NODE01.
5. Cancel on the phone or TV; offers expire at 5 minutes, and transfer ends
   on network/gateway loss, binding revoke, source deletion or TV leaving the
   screen. No silent retry. A transfer completed immediately before cancel
   may already be saved. After failure offer again from the phone.

## Implementation and resource bound

- Reuse Hub's paired-TV private HTTPS socket and existing key, pinned
  certificate, selected gateway, bounded request threads. One volatile offer
  scoped to the exact TV ID and current key; 32-byte random ticket; consumed
  before opening the body. Another validly paired TV receives no filename
  or token, and cannot claim the offer. A TV re-pair or changed server
  binding cannot send the old offer ticket to the next phone. No file path from network is accepted.
- Supported PNG/JPEG/MP4/MOV/MKV/WebM only; length and narrow name/header
  validation. Existing PDF can still be shared through the phone's regular
  system share chooser, not the TV viewer. One TV-private receipt with
  explicit deletion, no broad storage permission; original phone receipt or
  SAF source retained. The new SAF path reuses a persisted read grant and
  selected document snapshot; no arbitrary TV-provided paths, URIs or new
  phone copy. Revocation, changed source or expired ticket deny subsequent
  I/O. A pending status is a snapshot, not proof that the source is readable. 8 GiB wire cap and TV free-space check with 512 MiB reserve,
  rechecked per MiB and at commit. A 64 MiB compressed image decoding guard
  and sampled decoded pixel cap protect the TV; videos use platform decoder,
  no transcoding or secondary server.
- 32 KiB stream buffer at both sides. Sender and receiver calculate SHA-256
  in the same pass. After full length, TV sends the digest over a second
  pinned request; the TV commits only after confirmed equality while the
  lease is valid. TV copy appears only after local fsync + move from temporary
  file. Partial file is cleaned on errors, cancellation and next process start.
  Phone confirmation describes byte agreement, not a guarantee of TV local
  commit after the verification reply. No resume or promise of full 8 GiB
  physical throughput.
- Three endpoints /tv-file/offer, /tv-file/body, /tv-file/verify: no
  path/query/range, current authorized per-TV key and one-use ticket. All
  responses private, no cache and no new listener. An on-demand watchdog
  closes the exact active socket after 20 s idle/expiry; no periodic
  scan or new persistent background work. Bounded active deadline uses existing
  Drop file-size budget (maximum 2 h). Revocation also closes a live socket.
- Numeric journal events only, no name, path, token, content or hash in logs.
  Phone method numbers appended without changing existing ids.
  Rust would add copies here; existing Java Android HTTP and media APIs handle
  streaming and local decoding, one screen worker only.

## Integration and proof

Merged with the native TvHome candidate: actual Files destination launches the
nonexported `.TvFiles` Activity with no launcher category, using a plain intent
so Back returns to the hub. The source branch includes a phone UI acceptance test, JVM inbox test,
and actual pinned TLS protocol using 70 MiB synthetic data, wrong-TV/key/ticket,
query/refusal, replay, revoke, deadline, digest mismatch and file equality.
The combined emulator workflow also tests offline guidance, a synthetic local PNG
opened by the actual viewer over D-pad, and Back returning to the hub. These
are not physical Android TV decoder or storage measurements.
The PR03 SAF preflight and new regression matrix are documented in
[the P1 integration report](acceptance/TOOLKIT-P1-INTEGRATED.md).
Physical TCL / Mi8, 720p/1080p D-pad, image/video codec/quality, free disk and
sustained throughput remain acceptance gates. Multiple-file storage remains
separate later work.
