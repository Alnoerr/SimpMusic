# Implementation status

Updated 2026-12-05.

Implemented:

- Existing bidirectional favorite synchronization is preserved.
- Locally created playlists synchronize in both directions: creation, title, thumbnail, entries,
  duplicate occurrences, ordering, removal, and deletion.
- Stable playlist/entry UUID mappings, Lamport versions, durable tombstones, initial union, offline
  changes, restart recovery, and idempotent delivery reuse the existing engine and host log.
- Liked albums synchronize display metadata and saved/unsaved state, preserving local tracks and downloads.
- Favorite playlists and albums update reactively in Library and the sidebar.
- Protocol v3 adds saved-album-reference capability and rejects v1/v2 peers cleanly. Existing pairing and state files are retained.
- Room writes use local-only repository methods and cannot mutate YouTube playlists or downloads.
- The Home popup reports the scope as Favorites & Playlists.
- The obsolete AnySync module, source, tests, workers, DI placeholder, native/vendor artifacts,
  runtime scripts, and documentation were removed from the repository and active build.

Album-sync verification (2026-12-05):

- 10 focused JVM tests pass: SavedAlbumSyncTest, PlaylistLanSyncHttpsIntegrationTest,
  LanPairingPayloadTest, and LanConnectionCoordinatorTest.
- Coverage includes bidirectional album references, live Room favorites updates, offline unlike,
  logical-clock persistence, idempotency, download preservation, codec validation, old-state defaults,
  protocol-2 QR rejection, and snapshots waiting for remote writes.
- IDE inspections found no errors in the adapter, Library ViewModel, or Android/Desktop DI wiring.
- git diff --check passes in the root and core repositories. No app build or physical UI test was run.

Earlier verification (2026-11-07):

- :lansync:jvmTest and :lansync:compileAndroidMain pass.
- The focused and aggregate real-Room/real-Ktor playlist tests pass with two file-backed databases,
  pinned HTTPS, pairing/authentication, initial union, metadata, duplicates, reorder, removal,
  offline concurrent additions, deletion, and idempotent resync.
- :desktopApp:compileKotlinJvm, :androidApp:assembleDebug, and :vivoAndroidApp:assembleDebug pass.
- git diff --check passes.

Limitations:

- The current Room local-playlist entity has no description field, so no description is transmitted.
- Saved PlaylistEntity references synchronize source-qualified IDs, saved/unsaved state, and local metadata without invoking YouTube mutation endpoints. Local playlists linked to a YouTube playlist are treated as references only.
- Physical Android-to-Windows UI verification has not been performed for album sync.
- Album sync transfers references and metadata, not album tracks or offline files.
