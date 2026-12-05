package lansync.adapter

import com.maxrave.domain.data.entities.AlbumEntity
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.SongEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import lansync.engine.ChangeTracker
import lansync.engine.ConflictResolver
import lansync.model.LibrarySnapshot
import lansync.model.LogicalVersion
import lansync.model.SyncSavedAlbumReference
import lansync.storage.InMemoryPlaylistStateStore
import lansync.storage.PlaylistState
import lansync.storage.PlaylistStateStore
import lansync.transport.SyncMessageCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SavedAlbumSyncTest {
    @Test
    fun unlikeAndClockSurviveAdapterRestartWithoutResurrection() = runTest {
        val albums = Albums()
        albums.insertOrReplace(album())
        val store = InMemoryPlaylistStateStore()
        val adapter = adapter(albums, store)
        val first = adapter.readSnapshot().savedAlbumReferences.single()
        albums.insertOrReplace(album().copy(liked = false))
        val unliked = adapter.readSnapshot().savedAlbumReferences.single()
        assertTrue(unliked.version > first.version)
        val restarted = adapter(albums, store)
        assertFalse(restarted.readSnapshot().savedAlbumReferences.single().saved)
        restarted.applyRemoteChanges(LibrarySnapshot(savedAlbumReferences = listOf(first)))
        assertFalse(albums.rows.value.single().liked)
        albums.insertOrReplace(album())
        assertTrue(restarted.readSnapshot().savedAlbumReferences.single().version > unliked.version)
    }

    @Test
    fun incomingAlbumPreservesLocalTracksAndDownloadsAndIsIdempotent() = runTest {
        val albums = Albums()
        val local = album().copy(tracks = listOf("song"), downloadState = 3)
        albums.insertOrReplace(local)
        val adapter = adapter(albums)
        val remote = reference().copy(saved = false, version = LogicalVersion(20, "desktop"))
        val snapshot = LibrarySnapshot(savedAlbumReferences = listOf(remote))
        adapter.applyRemoteChanges(snapshot)
        val applied = albums.rows.value.single()
        assertFalse(applied.liked)
        assertEquals(local.tracks, applied.tracks)
        assertEquals(local.downloadState, applied.downloadState)
        assertEquals(local.inLibrary, applied.inLibrary)
        val writes = albums.writes
        adapter.applyRemoteChanges(snapshot)
        assertEquals(writes, albums.writes)
        assertEquals(remote, adapter.readSnapshot().savedAlbumReferences.single())
    }

    @Test
    fun cachedAlbumsAreNotExportedAndNewReferencesHaveNoDownloads() = runTest {
        val albums = Albums()
        albums.insertOrReplace(album().copy(liked = false))
        val adapter = adapter(albums)
        assertTrue(adapter.readSnapshot().savedAlbumReferences.isEmpty())
        albums.rows.value = emptyList()
        adapter.applyRemoteChanges(LibrarySnapshot(savedAlbumReferences = listOf(reference())))
        val imported = albums.rows.value.single()
        assertTrue(imported.liked)
        assertEquals(null, imported.tracks)
        assertEquals(null, imported.downloadedAt)
        assertEquals(0, imported.downloadState)
    }

    @Test
    fun snapshotWaitingForRemoteApplyDoesNotResurrectAnOldLike() = runTest {
        val albums = Albums()
        albums.insertOrReplace(album())
        val releaseLoad = CompletableDeferred<Unit>()
        val store = object : PlaylistStateStore {
            override suspend fun read(): PlaylistState {
                releaseLoad.await()
                return PlaylistState()
            }
            override suspend fun write(state: PlaylistState) = Unit
        }
        val adapter = adapter(albums, store)
        val remote = reference().copy(saved = false)
        val apply = launch(start = CoroutineStart.UNDISPATCHED) {
            adapter.applyRemoteChanges(LibrarySnapshot(savedAlbumReferences = listOf(remote)))
        }
        val snapshot = async(start = CoroutineStart.UNDISPATCHED) { adapter.readSnapshot() }
        releaseLoad.complete(Unit)
        apply.join()
        assertEquals(remote, snapshot.await().savedAlbumReferences.single())
    }

    @Test
    fun localLikeChangesAfterSnapshotSurviveRemoteApplyAndRestart() = runTest {
        val albums = Albums()
        val store = InMemoryPlaylistStateStore()
        val adapter = adapter(albums, store)
        adapter.applyRemoteChanges(LibrarySnapshot(savedAlbumReferences = listOf(reference())))
        for (liked in listOf(false, true)) {
            val before = adapter.readSnapshot()
            albums.insertOrReplace(albums.rows.value.single { it.browseId == "album" }.copy(liked = liked))
            val unrelated = reference().copy(id = "ytmusic-album:other", browseId = "other")
            adapter.applyRemoteChanges(
                before.copy(savedAlbumReferences = before.savedAlbumReferences + unrelated),
            )
            assertEquals(liked, albums.rows.value.single { it.browseId == "album" }.liked)
            val after = adapter.readSnapshot().savedAlbumReferences.single { it.browseId == "album" }
            assertTrue(after.version > before.savedAlbumReferences.single { it.browseId == "album" }.version)
            val restarted = adapter(albums, store)
            assertEquals(after, restarted.readSnapshot().savedAlbumReferences.single { it.browseId == "album" })
        }
        val newer = reference().copy(saved = false, version = LogicalVersion(100, "desktop"))
        adapter.applyRemoteChanges(LibrarySnapshot(savedAlbumReferences = listOf(newer)))
        assertFalse(albums.rows.value.single { it.browseId == "album" }.liked)
    }

    @Test
    fun codecChecksIdentityAndVersionAndMergesConflictsDeterministically() {
        val codec = SyncMessageCodec()
        val reference = reference()
        val snapshot = LibrarySnapshot(savedAlbumReferences = listOf(reference))
        val change = ChangeTracker("phone").diff(LibrarySnapshot(), snapshot).single()
        assertEquals(snapshot, codec.decode(change))
        assertFailsWith<IllegalArgumentException> { codec.decode(change.copy(entityId = "wrong")) }
        assertFailsWith<IllegalArgumentException> { codec.decode(change.copy(version = LogicalVersion(99, "phone"))) }
        val invalid = reference.copy(browseId = "other")
        assertFailsWith<IllegalArgumentException> {
            codec.decode(codec.encodeSavedAlbumReference("bad", "phone", invalid))
        }
        val newer = reference.copy(saved = false, version = LogicalVersion(9, "z"))
        val other = LibrarySnapshot(savedAlbumReferences = listOf(newer))
        assertEquals(other, ConflictResolver.merge(snapshot, other))
        assertEquals(other, ConflictResolver.merge(other, snapshot))
        assertTrue(Json.decodeFromString<PlaylistState>("{}").savedAlbums.isEmpty())
        assertTrue(Json.decodeFromString<LibrarySnapshot>("{}").savedAlbumReferences.isEmpty())
    }

    private fun adapter(albums: Albums, store: PlaylistStateStore = InMemoryPlaylistStateStore()) =
        RoomPlaylistMusicLibraryAdapter(EmptyPlaylists(), EmptySongs(), store, "phone", savedAlbumsRepository = albums)

    private fun reference() = SyncSavedAlbumReference(
        id = "ytmusic-album:album",
        browseId = "album",
        audioPlaylistId = "OLAK5uy",
        title = "Album",
        saved = true,
        version = LogicalVersion(9, "desktop"),
    )

    private fun album() = AlbumEntity(
        browseId = "album",
        audioPlaylistId = "OLAK5uy",
        title = "Album",
        description = "",
        duration = null,
        durationSeconds = 0,
        thumbnails = null,
        trackCount = 0,
        type = "",
        year = null,
        liked = true,
    )

    private class Albums : SavedAlbumRepository {
        val rows = MutableStateFlow<List<AlbumEntity>>(emptyList())
        var writes = 0
        override fun observeAlbums() = rows
        override suspend fun insertOrReplace(album: AlbumEntity) {
            writes++
            rows.value = rows.value.filterNot { it.browseId == album.browseId } + album
        }
    }

    private class EmptyPlaylists : PlaylistsRepository {
        override fun observeLibrary() = MutableStateFlow(LocalPlaylistLibrary(emptyList(), emptyList()))
        override suspend fun readLibrary() = observeLibrary().value
        override suspend fun insertPlaylist(playlist: LocalPlaylistEntity): Long = error("Unexpected playlist")
        override suspend fun updatePlaylist(id: Long, title: String, thumbnail: String?) = error("Unexpected playlist")
        override suspend fun replaceEntries(id: Long, videoIds: List<String>) = error("Unexpected playlist")
        override suspend fun deletePlaylist(id: Long) = error("Unexpected playlist")
    }

    private class EmptySongs : FavoritesRepository {
        override fun observeSongs() = MutableStateFlow<List<SongEntity>>(emptyList())
        override suspend fun readSongs() = emptyList<SongEntity>()
        override suspend fun getSong(videoId: String): SongEntity? = null
        override suspend fun insertSong(song: SongEntity) = error("Unexpected song")
        override suspend fun applyLocalLikeStatus(videoId: String, liked: Boolean) = error("Unexpected song")
    }
}
