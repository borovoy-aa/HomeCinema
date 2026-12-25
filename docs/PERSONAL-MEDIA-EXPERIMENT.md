# Experimental personal media folder (P2, phone only)

Independent prototype for review, not a release feature. Browse personal
media already on the phone/SD, not download or relay external content.

- Open `Сервер → Настройки → Личные медиа`. Status checks whether the
  previously selected folder has a persisted read grant; no automatic scan.
  Explicitly select a local folder with the Android picker. Only
  `com.android.externalstorage.documents` is accepted, not cloud providers.
  Android can disallow certain roots; select a normal media subfolder.
- Only READ access requested/persisted. No broad storage permission added.
  Switching releases previous grant. «Отключить папку» releases current
  grant and clears the list. Lost grant requires renewed explicit selection.
- «Обновить список» one cursor query of direct children: at most 250 entries
  plus a truncation sentinel. No recursion, thumbnails, media body reads,
  writes or background scan. A 5-second cancellation signal is sent to the
  provider; Android may delay returning from an unresponsive provider.
  Local worker exits after 5 seconds idle.
- Native index validates direct membership, deduplicates document IDs, uses
  an explicit common video/audio/photo MIME allowlist; projects only name,
  MIME, size and snapshot-local row ID. Sorted within the bounded enumeration,
  not guaranteed complete for large folders. Subfolders counted only.
  Playlists, web documents, SVG and unknown MIME are excluded.
- Explicit file tap opens Android ACTION_VIEW chooser after re-checking
  persisted grant, snapshot revision, child membership and MIME. Chosen
  viewer receives read access to one content URI, not a folder permission,
  and handles playback and its own privacy/network behavior.
- No TV/browser streaming, transcoding, downloads, copying, deletion,
  metadata upload or diagnostic logging. Folder URI stored in dedicated
  private preferences, not in profile backup/panel/GitHub/journal. User file
  names remain in the phone-only in-memory view, never in logs.

## Verification

`PersonalMediaIndexTest`: direct membership, traversal rejection, strict MIME,
name controls, deduplication and caps. Flutter widget test mocks the method
channel and confirms actions require an explicit tap. Android build/physical
Mi8 test still required: normal folder/SD, canceled picker, revoked grant,
switching folders, missing media/viewer, large folders and returning from
viewer. No user files accessed in synthetic tests.
