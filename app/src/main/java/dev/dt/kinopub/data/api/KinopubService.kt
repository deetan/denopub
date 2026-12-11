package dev.dt.kinopub.data.api

/**
 * The kino.pub calls [dev.dt.kinopub.data.Repository] makes. [KinopubApi] is the real client;
 * JVM unit tests (app/src/test) put a fake behind this to lock in the regression guards R1–R6.
 */
interface KinopubService {
    suspend fun item(id: Long): Item
    suspend fun fresh(type: String, page: Int = 1): ItemsResponse
    suspend fun hot(type: String): ItemsResponse
    suspend fun search(q: String): ItemsResponse
    /**
     * The catalogue with filters (`GET items`): [year] "2025-2026", [condition] one `conditions[]`
     * value ("imdb_rating>=7", UNVERIFIED), [sort] ("views-").
     */
    suspend fun items(type: String, year: String?, condition: String?, sort: String?, page: Int, perpage: Int): ItemsResponse

    suspend fun watchingSerials(): List<WatchingSerial>
    suspend fun watchingMovies(): List<WatchingMovie>
    suspend fun watching(id: Long): WatchingInfo
    suspend fun history(page: Int = 1): List<HistoryEntry>
    suspend fun markTime(id: Long, video: Int, timeSec: Int, season: Int? = null)
    suspend fun setWatched(id: Long, watched: Boolean, season: Int? = null, video: Int? = null)
    suspend fun toggleWatchlist(id: Long): Boolean
    suspend fun clearHistory(itemId: Long)

    suspend fun bookmarkFolders(): List<BookmarkFolder>
    suspend fun bookmarkItems(folder: Long, page: Int = 1): ItemsResponse
    suspend fun createBookmarkFolder(title: String): BookmarkFolder?
    suspend fun itemFolders(item: Long): List<BookmarkFolder>
    suspend fun removeBookmark(item: Long, folder: Long)
    suspend fun addBookmark(item: Long, folder: Long)
}
