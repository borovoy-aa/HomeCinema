# Smart Play / Media Doctor (candidate)

A manual read-only inspector inside the existing **Личные медиа** screen. Select a local Android storage tree, refresh the list, then tap the information icon next to a video. Ordinary file tap still opens the user's selected Android viewer. No new background service, no permission request beyond the existing local tree read grant, no network or upload, no automatic playback/transcoding.

- Only an indexed direct child of the same granted local tree and revision is accepted; only video entries qualify. The grant is rechecked after inspection.
- Uses Android MediaExtractor with positional reads from a regular local descriptor, not a URL. At most 4 MiB requested, 512 read callbacks, 4-second monotonic callback budget; a 5-second cancellation signal also covers opening/reading. Media framework calls already executing are not promised an independent hard deadline.
- Up to 16 tracks; no frame decode or sample extraction. Output uses fixed codec names, bounded numerics and no file URI. Unknown or partially read metadata is displayed explicitly.
- Average bitrate estimate = file bytes × 8 / longest reported audio/video duration (microseconds), in Mbps; only when the track metadata is complete with a valid duration. This is not observed streaming throughput or peak bitrate.
- TV decoder, HDR, audio receiver and container compatibility are **not measured** by this prototype; UI says so. No inference from codec name, requested quality or resolution alone. User can compare average bitrate against existing manual LAN test; that cannot guarantee smooth playback.
- No local-file transmission to TV in this feature. That is a separate future change and needs explicit authorization and a real playback smoke test.

Platform references: [MediaExtractor](https://developer.android.com/reference/android/media/MediaExtractor), [MediaDataSource](https://developer.android.com/reference/android/media/MediaDataSource), [MediaFormat](https://developer.android.com/reference/android/media/MediaFormat). Device-native metadata parsing avoids reimplementing codecs in Rust; projection is small I/O-free logic without JNI overhead.

Acceptance: JVM metadata/limits tests, Flutter widget tests for explicit inspection and truthful unknown state, full Android candidate CI. Physical acceptance: select personal synthetic/noncopyrighted MP4/MKV on Mi 8, confirm numbers, test unsupported format and revoke folder; verify no background load.
