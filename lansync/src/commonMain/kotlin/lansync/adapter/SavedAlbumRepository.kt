package lansync.adapter

import com.maxrave.domain.data.entities.AlbumEntity
import com.maxrave.domain.repository.AlbumRepository
import kotlinx.coroutines.flow.Flow

interface SavedAlbumRepository {
    fun observeAlbums(): Flow<List<AlbumEntity>>
    suspend fun insertOrReplace(album: AlbumEntity)
}

class AlbumRepositorySavedAlbumAdapter(
    private val repository: AlbumRepository,
) : SavedAlbumRepository {
    override fun observeAlbums() = repository.observeAlbumsForSync()

    override suspend fun insertOrReplace(album: AlbumEntity) {
        repository.insertOrReplaceAlbumForSync(album)
    }
}
