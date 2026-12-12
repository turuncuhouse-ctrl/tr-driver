package net.neciparmagan.trdriver.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import net.neciparmagan.trdriver.MusicTrack
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
data class MusicTrackDto(
    val path: String = "",
    val name: String = "",
    val title: String = "",
    val folder: String = "",
    val size: Long = 0,
    val ext: String = "",
    val isFavorite: Boolean = false,
    val missing: Boolean = false,
)

@Serializable
data class MusicFolderDto(val path: String = "", val name: String = "", val trackCount: Int = 0)

@Serializable
data class MusicLibraryDto(
    val path: String = "",
    val folders: List<MusicFolderDto>? = null,
    val tracks: List<MusicTrackDto>? = null,
    val truncated: Boolean = false,
)

@Serializable
data class MusicPlaylistDto(val id: Long = 0, val name: String = "", val itemCount: Int = 0)

@Serializable
data class MusicPlaylistItemDto(val id: Long = 0, val position: Int = 0, val track: MusicTrackDto = MusicTrackDto())

@Serializable
data class MusicPlaylistDetailDto(
    val id: Long = 0,
    val name: String = "",
    val itemCount: Int = 0,
    val items: List<MusicPlaylistItemDto>? = null,
)

@Serializable
data class MusicAddResultDto(val added: Int = 0, val skipped: Int = 0)

@Serializable
private data class PathBody(val path: String)

@Serializable
private data class PathsBody(val paths: List<String>)

@Serializable
private data class NameBody(val name: String)

/**
 * Client for the music library (`/api/music/`) on top of the shared folder,
 * authenticated with the device's Bearer token. Tracks are streamed straight
 * from `/api/music/stream` by MusicService; nothing is downloaded first.
 */
class MusicApi(private val session: SessionStore) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun url(endpoint: String, vararg query: Pair<String, String>): HttpUrl {
        val builder = (session.serverUrl.trimEnd('/') + "/api/music/" + endpoint).toHttpUrl().newBuilder()
        for ((key, value) in query) builder.addQueryParameter(key, value)
        return builder.build()
    }

    fun streamUrl(path: String): String = url("stream", "path" to path).toString()

    fun toTrack(dto: MusicTrackDto): MusicTrack = MusicTrack(
        title = dto.title.ifBlank { dto.name },
        url = streamUrl(dto.path),
        token = session.token.orEmpty(),
        path = dto.path,
        folder = dto.folder,
        favorite = dto.isFavorite,
    )

    private fun call(builder: Request.Builder): String {
        val token = session.token
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        http.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val message = runCatching { json.decodeFromString(ApiError.serializer(), text).error }
                    .getOrNull()?.ifBlank { null } ?: "İstek başarısız (HTTP ${resp.code})"
                throw HttpStatusIOException(code = resp.code, message = message, retryAfterSec = resp.header("Retry-After")?.toIntOrNull() ?: 0)
            }
            return text
        }
    }

    private fun get(u: HttpUrl) = call(Request.Builder().url(u).get())

    suspend fun library(path: String, recursive: Boolean = false, query: String = ""): MusicLibraryDto = withContext(Dispatchers.IO) {
        val params = mutableListOf("path" to path)
        if (recursive) params += "recursive" to "1"
        if (query.isNotBlank()) params += "q" to query.trim()
        json.decodeFromString(MusicLibraryDto.serializer(), get(url("library", *params.toTypedArray())))
    }

    suspend fun favorites(): List<MusicTrackDto> = withContext(Dispatchers.IO) {
        val text = get(url("favorites"))
        if (text.isBlank() || text.trim() == "null") emptyList() else json.decodeFromString(ListSerializer(MusicTrackDto.serializer()), text)
    }

    suspend fun setFavorite(path: String, favorite: Boolean) = withContext(Dispatchers.IO) {
        if (favorite) {
            call(Request.Builder().url(url("favorites")).put(json.encodeToString(PathBody.serializer(), PathBody(path)).toRequestBody(JSON)))
        } else {
            call(Request.Builder().url(url("favorites", "path" to path)).delete())
        }
        Unit
    }

    suspend fun playlists(): List<MusicPlaylistDto> = withContext(Dispatchers.IO) {
        val text = get(url("playlists"))
        if (text.isBlank() || text.trim() == "null") emptyList() else json.decodeFromString(ListSerializer(MusicPlaylistDto.serializer()), text)
    }

    suspend fun createPlaylist(name: String): MusicPlaylistDto = withContext(Dispatchers.IO) {
        val text = call(Request.Builder().url(url("playlists")).post(json.encodeToString(NameBody.serializer(), NameBody(name)).toRequestBody(JSON)))
        json.decodeFromString(MusicPlaylistDto.serializer(), text)
    }

    suspend fun playlist(id: Long): MusicPlaylistDetailDto = withContext(Dispatchers.IO) {
        json.decodeFromString(MusicPlaylistDetailDto.serializer(), get(url("playlists/$id")))
    }

    suspend fun renamePlaylist(id: Long, name: String) = withContext(Dispatchers.IO) {
        call(Request.Builder().url(url("playlists/$id")).patch(json.encodeToString(NameBody.serializer(), NameBody(name)).toRequestBody(JSON)))
        Unit
    }

    suspend fun deletePlaylist(id: Long) = withContext(Dispatchers.IO) {
        call(Request.Builder().url(url("playlists/$id")).delete())
        Unit
    }

    suspend fun addToPlaylist(id: Long, paths: List<String>): MusicAddResultDto = withContext(Dispatchers.IO) {
        val body = json.encodeToString(PathsBody.serializer(), PathsBody(paths.take(1000))).toRequestBody(JSON)
        json.decodeFromString(MusicAddResultDto.serializer(), call(Request.Builder().url(url("playlists/$id/items")).post(body)))
    }

    suspend fun removeFromPlaylist(id: Long, itemId: Long) = withContext(Dispatchers.IO) {
        call(Request.Builder().url(url("playlists/$id/items/$itemId")).delete())
        Unit
    }

    private companion object {
        val JSON: MediaType = "application/json; charset=utf-8".toMediaType()
    }
}
