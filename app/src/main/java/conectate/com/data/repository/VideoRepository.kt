package conectate.com.data.repository

import conectate.com.core.media.readMediaBytesWithLimit

import conectate.com.core.concurrency.newSafeScope
import conectate.com.data.model.Video
import conectate.com.data.model.VideoChapter
import conectate.com.data.model.validVideoChapters
import conectate.com.data.model.VideoComment
import conectate.com.data.model.VideoReport
import conectate.com.data.cache.UpstashCacheService
import conectate.com.data.repository.HashtagRepository
import conectate.com.data.supabase.AuthService
import conectate.com.data.supabase.SupabaseConfig
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.awaitClose
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.filter.*
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import kotlin.io.readBytes
import javax.inject.Inject
import javax.inject.Singleton

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import conectate.com.data.localfallback.LocalFallbackApiClient
import conectate.com.data.localfallback.VideoWatchLaterPage
import conectate.com.data.localfallback.VideoHistoryPage
import conectate.com.data.localfallback.VideoCollection
import conectate.com.data.localfallback.VideoCollectionCatalog
import conectate.com.data.localfallback.VideoCollectionPage
import conectate.com.data.localfallback.UbuntuRealtimeClient
import conectate.com.data.localfallback.UbuntuStorageUrl
import conectate.com.data.supabase.StorageService
import java.io.File
import java.util.UUID
import conectate.com.data.local.dao.VideoStatsDao
import conectate.com.util.VideoUtils
import conectate.com.util.VideoWatermarkExporter
import conectate.com.util.VideoWatermarkDetector
import conectate.com.util.isDirectlyPublishableMp4
import conectate.com.data.local.dao.VideoCommentDao
import conectate.com.data.local.entity.VideoStatsEntity
import conectate.com.data.local.entity.VideoCommentEntity
import conectate.com.core.observability.AppMetrics
import conectate.com.core.moderation.ContentModerationService
import conectate.com.core.moderation.ModerationContext
import conectate.com.core.moderation.ModerationVerdict
import io.github.jan.supabase.realtime.*
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow

// Type alias to avoid conflict if any (just standard Uri)
typealias VideoUriType = android.net.Uri

data class VideoViewIncrement(val recorded: Boolean, val totalViews: Int?)

internal fun stableAccountVideoOrder(accountId: String, videoId: String): Int {
    val account = accountId.trim().lowercase().ifBlank { "guest" }
    val video = videoId.trim().lowercase()
    // String.hashCode is linear: changing a seed can shift all scores by the
    // same amount and preserve the entire order. A digest mixes seed and ID.
    val digest = java.security.MessageDigest.getInstance("SHA-256")
        .digest("$account:$video".toByteArray(Charsets.UTF_8))
    return ((digest[0].toInt() and 0x7f) shl 24) or
        ((digest[1].toInt() and 0xff) shl 16) or
        ((digest[2].toInt() and 0xff) shl 8) or (digest[3].toInt() and 0xff)
}

internal fun publishedVideoMatchesRetry(
    published: Video,
    title: String,
    description: String,
    isPublic: Boolean,
    isSensitive: Boolean,
    tags: List<String>,
    soundId: String?,
    chapters: List<VideoChapter> = emptyList(),
    allowClipSharing: Boolean = true,
): Boolean = published.title == title.trim() &&
    published.description == description.trim() &&
    published.isPublic == isPublic &&
    published.isSensitive == isSensitive &&
    published.tags == tags &&
    (soundId == null || published.soundId == soundId) &&
    published.chapters == chapters &&
    published.allowClipSharing == allowClipSharing

data class VideoFeedRealtimeEvent(
    val action: String,
    val videoId: String,
)

enum class SuspensionDurationUnit(val wireValue: String) {
    SECONDS("seconds"),
    MINUTES("minutes"),
    HOURS("hours"),
    DAYS("days"),
    YEARS("years");

    companion object {
        fun fromRaw(raw: String?): SuspensionDurationUnit {
            return when (raw?.trim()?.lowercase()) {
                "seconds", "segundos", "second", "segundo" -> SECONDS
                "minutes", "minutos", "minute", "minuto" -> MINUTES
                "hours", "horas", "hour", "hora" -> HOURS
                "years", "anos", "a\u00f1os", "year", "ano", "a\u00f1o" -> YEARS
                else -> DAYS
            }
        }
    }
}


@Singleton
class VideoRepository @Inject constructor(
    private val supabaseConfig: SupabaseConfig,
    private val authService: AuthService,
    private val storageService: StorageService,
    private val videoStatsDao: VideoStatsDao,
    private val videoCommentDao: VideoCommentDao,
    private val notificationRepository: NotificationRepository,
    private val userRepository: UserRepository,
    private val hashtagRepository: HashtagRepository,
    private val upstashCache: UpstashCacheService,
    private val appMetrics: AppMetrics,
    private val moderationService: ContentModerationService,
    private val localFallbackApiClient: LocalFallbackApiClient,
    private val ubuntuRealtimeClient: UbuntuRealtimeClient,
    @param:ApplicationContext private val context: Context
) {
    /**
     * Repository-level coroutine scope
     * Uses SupervisorJob so failures in one coroutine don't cancel others
     * Lives for the lifetime of this Singleton repository
     * Can be cancelled if needed for cleanup
     */
    private val repositoryScope = newSafeScope("VideoRepository", Dispatchers.IO)
    private val commentSubscriptionsMutex = Mutex()
    private val statsSubscriptionsMutex = Mutex()
    private val activeCommentSubscriptionJobs = mutableMapOf<String, Job>()
    private val activeCommentCollectors = mutableMapOf<String, Int>()
    private val activeStatsSubscriptionJobs = mutableMapOf<String, Job>()
    private val activeStatsCollectors = mutableMapOf<String, Int>()
    private val viewSessionRegistry = VideoViewSessionRegistry()
    private val cacheJson = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }
    private val lenientNetworkJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val localFeedCache by lazy {
        context.getSharedPreferences("video_feed_metadata_cache", Context.MODE_PRIVATE)
    }
    private val _videoFeedEvents = MutableSharedFlow<VideoFeedRealtimeEvent>(extraBufferCapacity = 64)
    val videoFeedEvents: SharedFlow<VideoFeedRealtimeEvent> = _videoFeedEvents.asSharedFlow()
    private val _videoFeedError = MutableStateFlow<String?>(null)
    val videoFeedError: StateFlow<String?> = _videoFeedError.asStateFlow()

    init {
        repositoryScope.launch {
            authService.currentSession
                .map { session -> session?.accessToken.orEmpty().trim() }
                .distinctUntilChanged()
                .collect { token ->
                    ubuntuRealtimeClient.updateAccessToken(token)
                    if (token.isNotBlank() && shouldUseUbuntuBackend()) {
                        ubuntuRealtimeClient.subscribe("feed:live")
                    }
                }
        }
        repositoryScope.launch {
            ubuntuRealtimeClient.events
                .filter { envelope -> envelope.channel == "feed:live" && envelope.event == "video_feed" }
                .collect { envelope ->
                    val action = envelope.payload["action"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
                    val videoId = envelope.payload["videoId"]?.jsonPrimitive?.contentOrNull
                        ?: envelope.payload["video_id"]?.jsonPrimitive?.contentOrNull
                    val cleanId = canonicalVideoId(videoId.orEmpty())
                    if (action !in setOf("created", "deleted") || cleanId.isBlank()) return@collect
                    if (action == "deleted") removeVideoFromLocalFeeds(cleanId)
                    _videoFeedEvents.emit(VideoFeedRealtimeEvent(action = action, videoId = cleanId))
                }
        }
    }

    private fun accountScopedFeedKey(scope: String, ownerId: String? = authService.getCurrentUserId()): String {
        val accountId = ownerId?.trim()?.lowercase().orEmpty().ifBlank { "guest" }
        return "$scope:$accountId"
    }

    private fun readLocalFeed(scope: String, ownerId: String? = authService.getCurrentUserId()): List<Video> = runCatching {
        localFeedCache.getString(accountScopedFeedKey(scope, ownerId), null)
            ?.let { cacheJson.decodeFromString<List<Video>>(it) }
            ?.map { it.normalizedStorageUrls() }
            .orEmpty()
    }.getOrDefault(emptyList())

    private fun persistLocalFeed(scope: String, videos: List<Video>, ownerId: String? = authService.getCurrentUserId()) {
        if (ownerId != authService.getCurrentUserId()) return
        if (videos.isEmpty()) { clearLocalFeed(scope, ownerId); return }
        runCatching {
            localFeedCache.edit()
                .putString(accountScopedFeedKey(scope, ownerId), cacheJson.encodeToString(videos.take(50)))
                .apply()
        }.onFailure { error ->
            android.util.Log.w("VideoRepository", "No se pudo guardar la caché local del feed", error)
        }
    }

    private fun clearLocalFeed(scope: String, ownerId: String? = authService.getCurrentUserId()) {
        localFeedCache.edit().remove(accountScopedFeedKey(scope, ownerId)).apply()
    }

    private fun removeVideoFromLocalFeeds(videoId: String) {
        listOf("public", "following").forEach { scope ->
            val remaining = readLocalFeed(scope).filterNot { canonicalVideoId(it.id) == videoId }
            if (remaining.isEmpty()) clearLocalFeed(scope) else persistLocalFeed(scope, remaining)
        }
    }

    /** Returns the last public catalog without waiting for the network. */
    suspend fun getCachedPublicVideos(feedSessionId: String? = null): List<Video> {
        return conectate.com.core.cache.readLocalAccountSnapshot(authService::getCurrentUserId) { owner ->
            val stored = readLocalFeed("public", owner)
            val sessionSeed = owner.orEmpty() + ":" + feedSessionId.orEmpty()
            if (stored.size <= 1) stored
            else stored.sortedByDescending { stableAccountVideoOrder(sessionSeed, it.id) }
        }.orEmpty()
    }

    private fun shouldUseUbuntuBackend(): Boolean =
        localFallbackApiClient.isConfigured &&
            (supabaseConfig.isLocalFallbackPrimary || authService.isLocalFallbackSession())

    private companion object {
        private const val MAX_UPLOAD_DURATION_SECONDS = 45L
        private const val MIN_UPLOAD_DURATION_SECONDS = 3L
        private const val MIN_UPLOAD_DIMENSION = 360
        private const val MAX_DELIVERY_BITRATE_BPS = 4_500_000L
        private const val DOWNLOAD_COPY_BUFFER_BYTES = 64 * 1024
        private const val MAX_DOWNLOAD_VIDEO_BYTES = 512L * 1024L * 1024L
    }

    private data class UploadVideoMetadata(
        val durationSeconds: Long,
        val durationMs: Long,
        val width: Int,
        val height: Int,
        val fileSizeBytes: Long
    )

    private fun canonicalVideoId(videoId: String): String =
        videoId.trim().lowercase()

    private fun normalizeCommentParentId(parentId: String?): String? {
        val clean = parentId?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        return clean.takeUnless { it == "0" || it == "null" || it == "undefined" || it == "none" }
    }

    private suspend fun currentCanonicalVideoStats(videoId: String): Pair<String, VideoStatsEntity>? {
        val cleanVideoId = canonicalVideoId(videoId)
        if (cleanVideoId.isBlank()) return null
        videoStatsDao.deleteStatsAliases(cleanVideoId)
        val current = videoStatsDao.getStats(cleanVideoId) ?: VideoStatsEntity(cleanVideoId)
        return cleanVideoId to current
    }

    private suspend fun mergeWithLocalVideoStats(video: Video): Video {
        val cleanVideoId = canonicalVideoId(video.id)
        if (cleanVideoId.isBlank()) return video
        val stats = videoStatsDao.getStats(cleanVideoId) ?: return video
        // The Ubuntu feed already carries authoritative reaction totals. A
        // persisted stats snapshot can be from before my last like (or another
        // account's session), so only use it for the monotonic view counter.
        if (shouldUseUbuntuBackend()) {
            return video.copy(views = maxOf(video.views, stats.viewCount))
        }
        return video.copy(
            views = maxOf(video.views, stats.viewCount),
            likeCount = stats.likeCount.coerceAtLeast(0),
            commentCount = stats.commentCount.coerceAtLeast(0),
            shareCount = stats.shareCount.coerceAtLeast(0)
        )
    }

    private suspend fun mergeServerVideoPage(videos: List<Video>): List<Video> {
        val now = System.currentTimeMillis()
        val stats = videoStatsDao.mergeServerPage(videos.map { video ->
            VideoStatsEntity(video.id, video.likeCount, video.commentCount, video.shareCount, video.views, now)
        }).associateBy { it.videoId }
        return videos.map { video ->
            video.normalizedStorageUrls().copy(views = maxOf(video.views, stats[canonicalVideoId(video.id)]?.viewCount ?: 0))
        }
    }

    private suspend fun validateUploadVideo(
        videoUri: VideoUriType,
        requireAudioTrack: Boolean = false,
    ): Result<UploadVideoMetadata> = withContext(Dispatchers.IO) {
        val fileSizeBytes = runCatching {
            context.contentResolver.openFileDescriptor(videoUri, "r")?.use { it.statSize }
        }.getOrNull() ?: -1L

        if (fileSizeBytes <= 0L) {
            return@withContext Result.failure(Exception("No se pudo validar el tamaño del video."))
        }
        if (!isDirectlyPublishableMp4(context, videoUri)) {
            return@withContext Result.failure(Exception(
                "Este video necesita convertirse a MP4 compatible en el editor antes de publicarlo."
            ))
        }

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, videoUri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?: 0L
            val durationSeconds = kotlin.math.ceil(durationMs / 1000.0).toLong()
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
                ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()
                ?: 0
            val fpsStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
            val fps = fpsStr?.toFloatOrNull() ?: 30f
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                ?.trim()
                ?.lowercase() in setOf("yes", "true", "1")

            val longEdge = maxOf(width, height)
            val shortEdge = minOf(width, height)
            val isTooLarge = longEdge > 1920 || shortEdge > 1080 || (width.toLong() * height.toLong() > 2_073_600L)
            val estimatedAverageBitrateBps = if (durationMs > 0L) {
                (fileSizeBytes.toDouble() * 8_000.0 / durationMs.toDouble()).toLong()
            } else {
                Long.MAX_VALUE
            }

            when {
                durationSeconds <= 0L -> Result.failure(Exception("No se pudo validar la duración del video."))
                requireAudioTrack && !hasAudio -> Result.failure(
                    Exception("El video procesado perdió el audio seleccionado. Vuelve al editor e inténtalo otra vez.")
                )
                durationSeconds > MAX_UPLOAD_DURATION_SECONDS -> Result.failure(
                    Exception("El video dura ${durationSeconds}s. El límite obligatorio es ${MAX_UPLOAD_DURATION_SECONDS}s.")
                )
                durationSeconds < MIN_UPLOAD_DURATION_SECONDS -> Result.failure(
                    Exception("El video es muy corto (${durationSeconds}s). Mínimo permitido: ${MIN_UPLOAD_DURATION_SECONDS}s.")
                )
                width < MIN_UPLOAD_DIMENSION || height < MIN_UPLOAD_DIMENSION -> Result.failure(
                    Exception("Resolución muy baja (${width}x$height). Mínimo: ${MIN_UPLOAD_DIMENSION}x${MIN_UPLOAD_DIMENSION}.")
                )
                isTooLarge -> Result.failure(
                    Exception("El video es de muy alta resolución (${width}x${height}). El máximo permitido es 1080p. Usa el editor para adaptarlo.")
                )
                fps > 31f -> Result.failure(
                    Exception("El video tiene demasiados FPS (${fps.toInt()}). El máximo permitido es 30fps. Usa el editor para adaptarlo.")
                )
                estimatedAverageBitrateBps > MAX_DELIVERY_BITRATE_BPS -> Result.failure(
                    Exception("El video necesita optimización para reproducirse sin pausas. Usa el editor antes de publicarlo.")
                )
                else -> Result.success(
                    UploadVideoMetadata(
                        durationSeconds = durationSeconds,
                        durationMs = durationMs,
                        width = width,
                        height = height,
                        fileSizeBytes = fileSizeBytes.coerceAtLeast(0L)
                    )
                )
            }
        } catch (error: Exception) {
            Result.failure(Exception("No se pudo analizar el video antes de subirlo: ${error.message}", error))
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun getSafeString(key: String, base: JsonObject): String? {
        var element = base[key]
        if (element == null || element is kotlinx.serialization.json.JsonNull) return null
        var str = try {
            element.jsonPrimitive.contentOrNull ?: element.toString().removeSurrounding("\"")
        } catch (e: Exception) {
            element.toString().removeSurrounding("\"")
        }
        return if (str == "null" || str.isEmpty()) null else str
    }

    private suspend fun fetchPublicVideosPage(offset: Int, limit: Int): List<Video> {
        var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
            header("apikey", supabaseConfig.supabaseAnonKey)
            header("Authorization", "Bearer ${supabaseConfig.supabaseAnonKey}")
            parameter(
                "select",
                "id,user_id,user_name,user_profile_image,title,description,video_url,thumbnail_url," +
                    "duration,views,like_count,comment_count,share_count,country,city,created_at,updated_at," +
                    "is_public,tags,is_verified,sound_id,sound_source_video_id,sound_title,sound_artist,sound_url"
            )
            parameter("is_public", "eq.true")
            parameter("order", "created_at.desc")
            parameter("limit", limit)
            parameter("offset", offset)
        }

        if (!response.status.isSuccess()) {
            throw IllegalStateException("Public video feed request failed with ${response.status.value}")
        }

        return response.body<List<Video>>().map { it.normalizedStorageUrls() }
    }

    fun getVideos(
        offset: Int = 0,
        limit: Int = 20,
        random: Boolean = false,
        feedSessionId: String? = null,
        emitLocalSnapshotFirst: Boolean = true,
    ): Flow<List<Video>> = flow {
        val startedAt = System.currentTimeMillis()
        val feedOwnerId = authService.getCurrentUserId()
        val cacheKey = "videos:public:offset=$offset:limit=$limit:random=$random"
        val storedSnapshot = if (offset == 0) readLocalFeed("public") else emptyList()
        val localSnapshot = if (random && storedSnapshot.size > 1) {
            val sessionSeed = authService.getCurrentUserId().orEmpty() + ":" + feedSessionId.orEmpty()
            storedSnapshot.sortedByDescending { stableAccountVideoOrder(sessionSeed, it.id) }
        } else storedSnapshot
        var hasFallbackEmission = false

        _videoFeedError.value = null

        if (emitLocalSnapshotFirst && localSnapshot.isNotEmpty()) {
            emit(localSnapshot)
            hasFallbackEmission = true
        }

        try {
            if (offset == 0 && !random) {
                val cachedVideos = upstashCache.get(cacheKey)
                    ?.let { runCatching { cacheJson.decodeFromString<List<Video>>(it) }.getOrNull() }
                    ?.map { it.normalizedStorageUrls() }
                    ?.takeIf { it.isNotEmpty() }
                if (cachedVideos != null) {
                    appMetrics.incrementCounter("videos_cache_hit")
                    if (cachedVideos != localSnapshot) emit(cachedVideos)
                    hasFallbackEmission = true
                }
            }

            val accessToken = authService.getAccessTokenAwait()
            if (accessToken != null) {
                if (shouldUseUbuntuBackend()) {
                    val result = localFallbackApiClient.loadVideos(
                        accessToken = accessToken,
                        limit = limit,
                        offset = offset,
                        recommended = random,
                        feedSessionId = feedSessionId,
                    )
                    if (result.isSuccess) {
                        val videos = result.getOrThrow()
                        val deliveredVideos = mergeServerVideoPage(videos)
                        _videoFeedError.value = null
                        if (offset == 0) persistLocalFeed("public", deliveredVideos, feedOwnerId)
                        if (deliveredVideos.isNotEmpty() || !hasFallbackEmission) emit(deliveredVideos)
                    } else {
                        _videoFeedError.value = result.exceptionOrNull()?.message
                            ?.takeIf { it.isNotBlank() }
                            ?: "No se pudo cargar el catálogo de videos."
                        appMetrics.recordFailure("videos_fetch", result.exceptionOrNull(), mapOf("source" to "ubuntu"))
                        if (!hasFallbackEmission && localSnapshot.isNotEmpty()) emit(localSnapshot)
                        else if (!hasFallbackEmission) emit(emptyList())
                    }
                    return@flow
                }

                val response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
                    header("Authorization", "Bearer $accessToken")
                    header("apikey", supabaseConfig.supabaseAnonKey)
                    parameter("limit", limit.toString())
                    parameter("offset", offset.toString())
                    parameter("order", "created_at.desc")
                    parameter("select", "*")
                    parameter("is_public", "eq.true")
                }

                if (response.status.isSuccess()) {
                    val videos: List<Video> = response.body<List<Video>>().map { it.normalizedStorageUrls() }
                    val deliveredVideos = if (random) {
                        val accountSeed = authService.getCurrentUserId()
                            ?.trim()
                            ?.lowercase()
                            .orEmpty() + ":" + feedSessionId.orEmpty()
                        videos.sortedWith(
                            compareByDescending<Video> {
                                stableAccountVideoOrder(accountSeed, it.id)
                            }.thenByDescending { video ->
                                runCatching { java.time.Instant.parse(video.created_at).toEpochMilli() }
                                    .recoverCatching { java.time.OffsetDateTime.parse(video.created_at).toInstant().toEpochMilli() }
                                    .getOrDefault(0L)
                            }.thenBy { it.id }
                        )
                    } else videos

                    _videoFeedError.value = null

                    if (offset == 0 && deliveredVideos.isNotEmpty()) {
                        persistLocalFeed("public", deliveredVideos, feedOwnerId)
                        if (!random) {
                            val stored = runCatching {
                                upstashCache.set(cacheKey, cacheJson.encodeToString(deliveredVideos), 300)
                            }.getOrDefault(false)
                            if (stored) appMetrics.incrementCounter("videos_cache_store")
                        }
                    }

                    appMetrics.incrementCounter(
                        metric = "videos_fetch_success",
                        attributes = mapOf("source" to "public", "count" to deliveredVideos.size.toString())
                    )
                    appMetrics.recordLatency(
                        metric = "videos_fetch",
                        durationMs = System.currentTimeMillis() - startedAt,
                        attributes = mapOf("source" to "public")
                    )
                    if (deliveredVideos.isNotEmpty() || !hasFallbackEmission) emit(deliveredVideos)
                } else {
                    _videoFeedError.value = "El servidor no pudo cargar los videos."
                    appMetrics.recordFailure(
                        metric = "videos_fetch",
                        attributes = mapOf("source" to "public", "http_status" to response.status.value.toString())
                    )
                    if (!hasFallbackEmission && localSnapshot.isNotEmpty()) emit(localSnapshot)
                    else if (!hasFallbackEmission) emit(emptyList())
                }
            } else {
                _videoFeedError.value = "Tu sesión no está disponible. Vuelve a iniciar sesión."
                appMetrics.recordFailure(
                    metric = "videos_fetch",
                    attributes = mapOf("source" to "public", "reason" to "no_token")
                )
                    if (!hasFallbackEmission && localSnapshot.isNotEmpty()) emit(localSnapshot)
                    else if (!hasFallbackEmission) emit(emptyList())
            }
        } catch (cancelled: CancellationException) {
            // A collector is routinely cancelled when the user changes tabs, refreshes the
            // feed, or a newer feed session replaces this one. Propagating cancellation keeps
            // Flow structured concurrency intact and avoids false Crashlytics/metrics errors.
            throw cancelled
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error fetching public videos", e)
            _videoFeedError.value = e.message?.takeIf { it.isNotBlank() }
                ?: "No se pudo cargar el catálogo de videos."
            appMetrics.recordFailure("videos_fetch", e, mapOf("source" to "public"))
            if (!hasFallbackEmission && localSnapshot.isNotEmpty()) emit(localSnapshot)
            else if (!hasFallbackEmission) emit(emptyList())
        }
    }.flowOn(Dispatchers.IO)

    suspend fun getVideo(videoId: String): Result<Video> = withContext(Dispatchers.IO) {
        try {
            if (shouldUseUbuntuBackend()) {
                val token = authService.getAccessTokenAwait()
                    ?: return@withContext Result.failure(Exception("No access token available"))
                val result = localFallbackApiClient.loadVideo(token, videoId)
                if (result.isFailure) return@withContext result
                val video = result.getOrThrow().normalizedStorageUrls()
                updateLocalVideoStats(video.id, video.views, video.likeCount, video.commentCount, video.shareCount)
                return@withContext Result.success(mergeWithLocalVideoStats(video))
            }

            var video = supabaseConfig.client.from("videos").select {
                filter { eq("id", videoId) }
            }.decodeList<Video>().firstOrNull() ?: throw Exception("Video not found")

            // Fetch verification status
            val profileResponse = supabaseConfig.client.from("profiles")
                .select(Columns.list("is_verified")) {
                    filter { eq("id", video.userId) }
                }
            
            var isVerified = try {
                 var data = profileResponse.decodeList<JsonObject>().firstOrNull()
                 data?.get("is_verified")?.jsonPrimitive?.booleanOrNull ?: false
            } catch (e: Exception) { false }

            Result.success(video.copy(isVerified = isVerified).normalizedStorageUrls())
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "getVideo error", e)
            Result.failure(e)
        }
    }


    fun getFollowingVideos(emitCachedSnapshots: Boolean = true, failOnError: Boolean = false): Flow<List<Video>> = flow {
        var hasFallbackEmission = false
        try {
            val currentUserId = authService.getCurrentUserId()
            if (currentUserId == null) {
                emit(emptyList())
                return@flow
            }

            val localVideos = if (emitCachedSnapshots) readLocalFeed("following") else emptyList()
            if (localVideos.isNotEmpty()) {
                emit(localVideos)
                hasFallbackEmission = true
            }

            if (shouldUseUbuntuBackend()) {
                val accessToken = authService.getAccessTokenAwait()
                if (accessToken == null) {
                    if (failOnError) throw IllegalStateException("Tu sesión no está disponible. Vuelve a iniciar sesión.")
                    if (!hasFallbackEmission) emit(emptyList())
                    return@flow
                }
                val result = localFallbackApiClient.loadVideos(
                    accessToken = accessToken,
                    limit = 60,
                    offset = 0,
                    followingOnly = true,
                )
                if (result.isSuccess) {
                    // The local endpoint already returns shared_by_me and
                    // other interaction counters in the same response. Do
                    // not issue one extra legacy-Supabase read per refresh.
                    val videos = result.getOrThrow().map { it.normalizedStorageUrls() }
                    persistLocalFeed("following", videos, currentUserId)
                    emit(videos)
                } else if (!hasFallbackEmission) {
                    if (failOnError) throw result.exceptionOrNull() ?: IllegalStateException("No pudimos cargar los videos de tus seguidos.")
                    android.util.Log.e(
                        "VideoRepository",
                        "Error fetching Ubuntu following videos",
                        result.exceptionOrNull()
                    )
                    emit(emptyList())
                } else if (failOnError) {
                    throw result.exceptionOrNull() ?: IllegalStateException("No pudimos actualizar los videos de tus seguidos.")
                }
                return@flow
            }

            val idResponse = supabaseConfig.client.from("follows")
                .select(Columns.list("following_id")) {
                    filter {
                        eq("follower_id", currentUserId)
                    }
                }
            
            val followingIds = try {
                var data = idResponse.decodeList<JsonObject>()
                data.mapNotNull { it["following_id"]?.jsonPrimitive?.contentOrNull }
            } catch(e: Exception) {
                emptyList<String>()
            }

            if (followingIds.isNotEmpty()) {
                val videoResponse = supabaseConfig.client.from("videos")
                    .select {
                        filter {
                            isIn("user_id", followingIds)
                            eq("is_public", true)
                        }
                        order("created_at", order = Order.DESCENDING)
                    }
                
                var videos: List<Video> = videoResponse.decodeList<Video>().map { it.normalizedStorageUrls() }
                var sharedIds = getUserSharedContentIds(currentUserId, "video")
                videos = videos.map { it.copy(sharedByMe = sharedIds.contains(it.id)).normalizedStorageUrls() }
                persistLocalFeed("following", videos, currentUserId)
                emit(videos)
            } else {
                if (currentUserId == authService.getCurrentUserId()) clearLocalFeed("following", currentUserId)
                emit(emptyList())
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error fetching following videos", e)
            if (failOnError) throw e
            if (!hasFallbackEmission) emit(emptyList())
        }
    }.flowOn(Dispatchers.IO)

    suspend fun uploadVideo(
        title: String,
        description: String,
        videoUri: VideoUriType,
        thumbnailUri: android.net.Uri?,
        isPublic: Boolean,
        isSensitive: Boolean = false,
        tags: List<String>,
        soundId: String? = null,
        soundSourceVideoId: String? = null,
        soundTitle: String? = null,
        soundArtist: String? = null,
        soundUrl: String? = null,
        clientPublishId: String? = null,
        chapters: List<VideoChapter> = emptyList(),
        allowClipSharing: Boolean = true,
        onUploadProgress: (Float) -> Unit = {}
    ): Result<String> {
        val uploadedObjects = mutableListOf<Pair<String, String>>()
        var metadataPersisted = false
        var watermarkCheck: kotlinx.coroutines.Deferred<Result<conectate.com.util.VideoWatermarkDetection?>>? = null
        var thumbnailWork: kotlinx.coroutines.Deferred<ByteArray?>? = null
        val stablePublishId = clientPublishId?.trim()?.lowercase()?.takeIf {
            shouldUseUbuntuBackend() &&
                Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$").matches(it)
        }
        return try {
            var userId = authService.getCurrentUserId()
                ?: return Result.failure(Exception("Usuario no identificado"))
            val finalTags = (if (tags.isNotEmpty()) tags else hashtagRepository.extractHashtagsFromText(description))
                .map { it.trim().take(40) }.filter(String::isNotBlank).distinct().take(12)
            if (clientPublishId != null && shouldUseUbuntuBackend() && stablePublishId == null) {
                return Result.failure(IllegalArgumentException("Identificador de borrador inválido."))
            }
            if (stablePublishId != null) {
                val token = authService.getAccessTokenAwait()
                    ?: return Result.failure(Exception("La sesión ya no está disponible."))
                val prior = localFallbackApiClient.getVideoByPublishId(token, stablePublishId)
                    .getOrElse { return Result.failure(it) }
                if (prior != null) {
                    if (!publishedVideoMatchesRetry(prior, title, description, isPublic,
                            isSensitive, finalTags, soundId, chapters, allowClipSharing)) {
                        return Result.failure(IllegalStateException(
                            "Este borrador ya se publicó con otros datos. Comprueba el video publicado antes de crear uno nuevo."
                        ))
                    }
                    return Result.success("Video publicado exitosamente")
                }
            }
            val policyAccepted = userRepository.hasAcceptedPrivacyPolicy(userId).getOrElse { false }
            if (!policyAccepted) {
                return Result.failure(
                    Exception("Debes aceptar las políticas de privacidad antes de subir videos.")
                )
            }

            val uploadMetadata = validateUploadVideo(
                videoUri = videoUri,
                requireAudioTrack = !soundId.isNullOrBlank(),
            ).getOrElse { error ->
                return Result.failure(error)
            }
            if (!validVideoChapters(chapters, uploadMetadata.durationMs)) {
                return Result.failure(IllegalArgumentException(
                    "Los capítulos deben estar ordenados y quedar dentro del video."
                ))
            }
            onUploadProgress(0.03f)

            // The watermark check (OCR of several frames: seconds on a mid-range phone) and the
            // thumbnail run while the video uploads instead of before it. A detected watermark
            // still rejects the video, and its uploaded file is removed below.
            // Children of this call: cancelling the upload cancels them too.
            val parallelWork = kotlinx.coroutines.CoroutineScope(currentCoroutineContext())
            val watermark = parallelWork.async(Dispatchers.Default) {
                try {
                    Result.success(VideoWatermarkDetector.detect(context, videoUri))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }.also { watermarkCheck = it }
            val thumbnail = parallelWork.async(Dispatchers.IO) { videoThumbnailBytes(thumbnailUri, videoUri) }
                .also { thumbnailWork = it }

            // 1. Upload Video
            val videoFileName = "${userId}/${stablePublishId ?: UUID.randomUUID()}.mp4"
            val storedVideoPresent = stablePublishId != null && storageService
                .listFiles("videos", videoFileName)
                .getOrElse { return Result.failure(it) }
                .any { it == videoFileName }
            val videoRemoteKey = if (storedVideoPresent) videoFileName else {
                val videoUploadResult = storageService.uploadFileFromUri(
                    bucketName = "videos",
                    fileName = videoFileName,
                    sourceUri = videoUri,
                    sizeBytes = uploadMetadata.fileSizeBytes,
                    contentType = "video/mp4",
                    allowOverwrite = false,
                    onProgress = { progress -> onUploadProgress(0.03f + progress * 0.87f) }
                )
                if (videoUploadResult.isFailure) {
                    return Result.failure(videoUploadResult.exceptionOrNull() ?: Exception("Error subiendo video"))
                }
                val key = videoUploadResult.getOrThrow().Key ?: videoFileName
                uploadedObjects += "videos" to key
                key
            }
            val watermarkDetection = watermark.await().getOrThrow()
            if (watermarkDetection != null) {
                // Remove the file now, even for a draft: a retry must not reuse the rejected video.
                storageService.deleteFile("videos", videoRemoteKey).onFailure { error ->
                    android.util.Log.w("VideoRepository", "No se pudo retirar el video rechazado", error)
                }
                uploadedObjects.removeAll { it == "videos" to videoRemoteKey }
                return Result.failure(
                    Exception(
                        "Marca de agua detectada: ${watermarkDetection.brand}. Descarga el video sin marca de agua antes de subirlo."
                    )
                )
            }
            val videoPublicUrl = UbuntuStorageUrl.rewrite(storageService.getPublicUrl("videos", videoRemoteKey)).orEmpty()
            onUploadProgress(0.9f)

            // 2. Upload Thumbnail (manual or generated from the video, prepared during the upload)
            var thumbPublicUrl = ""
            val thumbBytes: ByteArray? = thumbnail.await()

            // Upload thumbnail if we have one (manual or auto-generated)
            if (thumbBytes != null) {
                try {
                    val thumbFileName = "${userId}/${stablePublishId ?: UUID.randomUUID()}.jpg"
                    val storedThumbPresent = stablePublishId != null && storageService
                        .listFiles("thumbnails", thumbFileName).getOrElse { return Result.failure(it) }
                        .any { it == thumbFileName }
                    val thumbRemoteKey = if (storedThumbPresent) thumbFileName else {
                        val thumbUploadResult = storageService.uploadFile("thumbnails", thumbFileName, thumbBytes, "image/jpeg")
                        if (thumbUploadResult.isFailure) null else {
                            val key = thumbUploadResult.getOrThrow().Key ?: thumbFileName
                            uploadedObjects += "thumbnails" to key
                            key
                        }
                    }
                    if (thumbRemoteKey != null) {
                        thumbPublicUrl = UbuntuStorageUrl.rewrite(storageService.getPublicUrl("thumbnails", thumbRemoteKey)).orEmpty()
                        android.util.Log.d("VideoRepository", "Thumbnail uploaded: $thumbPublicUrl")
                    }
                } catch (e: Exception) {
                    android.util.Log.e("VideoRepository", "Error uploading thumbnail", e)
                }
            }
            onUploadProgress(0.95f)

            val currentProfile = userRepository.getUserById(userId).getOrNull()
                ?: userRepository.ensureCurrentProfile().getOrNull()

            val userNameStr = currentProfile?.username
                ?.takeIf { it.isNotBlank() }
                ?: currentProfile?.display_name
                    ?.takeIf { it.isNotBlank() }
                ?: currentProfile?.full_name
                    ?.takeIf { it.isNotBlank() }
                ?: currentProfile?.email
                    ?.substringBefore("@")
                    ?.takeIf { it.isNotBlank() }
                ?: "Usuario"
            val userImageStr = UbuntuStorageUrl.rewrite(currentProfile?.avatar_url).orEmpty()
            val isVerifiedVal = currentProfile?.is_verified ?: false
            if (authService.getCurrentUserId() != userId) {
                return Result.failure(Exception("Cambiaste de cuenta durante la subida. Abre el borrador desde la cuenta original."))
            }

            // 3. Save Metadata
            // Using DTO for robust serialization
            var videoId = UUID.randomUUID().toString()
            val videoRequest = VideoInsertRequest(
                id = videoId,
                title = title,
                description = description,
                videoUrl = videoPublicUrl,
                thumbnailUrl = thumbPublicUrl,
                userId = userId,
                isPublic = isPublic,
                isSensitive = isSensitive,
                tags = finalTags,
                username = userNameStr,
                userProfileImage = userImageStr,
                isVerified = isVerifiedVal,
                duration = uploadMetadata.durationSeconds,
                soundId = soundId ?: videoId,
                soundSourceVideoId = soundSourceVideoId ?: videoId,
                soundTitle = soundTitle ?: "Sonido original — $userNameStr",
                soundArtist = soundArtist ?: userNameStr,
                soundUrl = UbuntuStorageUrl.rewrite(soundUrl ?: videoPublicUrl),
                chapters = chapters,
                allowClipSharing = allowClipSharing,
            )

            if (shouldUseUbuntuBackend()) {
                val accessToken = authService.getAccessTokenAwait()
                    ?: return Result.failure(Exception("No access token available"))
                val created = localFallbackApiClient.createVideo(
                    accessToken = accessToken,
                    title = videoRequest.title,
                    description = videoRequest.description,
                    videoUrl = videoRequest.videoUrl,
                    thumbnailUrl = videoRequest.thumbnailUrl,
                    durationSeconds = videoRequest.duration,
                    isPublic = videoRequest.isPublic,
                    isSensitive = videoRequest.isSensitive,
                    tags = videoRequest.tags,
                    soundId = soundId,
                    soundSourceVideoId = soundSourceVideoId,
                    clientPublishId = stablePublishId,
                    chapters = chapters,
                    allowClipSharing = allowClipSharing,
                )
                if (created.isFailure) {
                    return Result.failure(
                        created.exceptionOrNull() ?: Exception("Error guardando metadatos en Ubuntu")
                    )
                }
                metadataPersisted = true
                onUploadProgress(1f)
                val createdVideo = created.getOrThrow()
                updateCacheAfterVideoWrite {
                    updateLocalVideoStats(
                        createdVideo.id,
                        createdVideo.views,
                        createdVideo.likeCount,
                        createdVideo.commentCount,
                        createdVideo.shareCount
                    )
                }
                if (finalTags.isNotEmpty()) {
                    repositoryScope.launch {
                        runCatching { hashtagRepository.attachHashtagsToVideo(createdVideo.id, finalTags) }
                    }
                }
                return Result.success("Video publicado exitosamente")
            }

            // Insert into Supabase 'videos' table
             var response = supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
                 header("Authorization", "Bearer ${authService.getAccessToken()}")
                 header("apikey", supabaseConfig.supabaseAnonKey)
                 header("Content-Type", "application/json")
                 header("Prefer", "return=minimal")
                 setBody(videoRequest)
             }

              if (response.status.isSuccess()) {
                  metadataPersisted = true
                  // 4. Increment user's post_count
                  try {
                      supabaseConfig.httpClient.post(
                          "${supabaseConfig.supabaseUrl}/rest/v1/rpc/increment_post_count"
                      ) {
                          header("apikey", supabaseConfig.supabaseAnonKey)
                          header("Authorization", "Bearer ${authService.getAccessToken()}")
                          header("Content-Type", "application/json")
                          setBody(mapOf("user_id" to userId))
                      }
                  } catch (e: Exception) {
                      android.util.Log.e("VideoRepository", "Failed to increment post_count", e)
                  }
                  
                  // 5. Sincronizar hashtags localmente (cache) - NO bloquea UI
                  if (finalTags.isNotEmpty()) {
                      repositoryScope.launch {
                          try {
                              hashtagRepository.attachHashtagsToVideo(videoId, finalTags)
                          } catch (e: Exception) {
                              android.util.Log.e("VideoRepository", "Failed to sync hashtags locally", e)
                          }
                      }
                  }
                  
                  Result.success("Video publicado exitosamente")
              } else {
                 var errorBody = response.body<String>()
                 Result.failure(Exception("Error guardando metadatos: ${response.status} - $errorBody"))
             }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            // Work started alongside the upload never outlives it.
            watermarkCheck?.cancel()
            thumbnailWork?.cancel()
            if (!metadataPersisted && stablePublishId == null) {
                cleanupUploadedObjects(uploadedObjects)
            }
        }
    }

    /** The chosen cover when there is one, otherwise a frame of the video; null when neither works. */
    private suspend fun videoThumbnailBytes(thumbnailUri: Uri?, videoUri: Uri): ByteArray? {
        if (thumbnailUri != null && thumbnailUri != Uri.EMPTY) {
            try {
                context.contentResolver.openInputStream(thumbnailUri)
                    ?.use { it.readMediaBytesWithLimit(10L * 1024 * 1024) }
                    ?.let { return it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                android.util.Log.e("VideoRepository", "Error reading manual thumbnail", e)
            }
        }
        return try {
            VideoUtils.generateVideoThumbnail(context, videoUri)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error auto-generating thumbnail", e)
            null
        }
    }

    private suspend fun cleanupUploadedObjects(objects: List<Pair<String, String>>) {
        objects.asReversed().forEach { (bucket, key) ->
            storageService.deleteFile(bucket, key).onFailure { error ->
                android.util.Log.w("VideoRepository", "No se pudo limpiar $bucket/$key", error)
            }
        }
    }

    internal suspend fun prepareNativeAudio(url: String): conectate.com.util.NativeAudioDelivery =
        conectate.com.util.NativeAudioDelivery.prepare(context, url)

    suspend fun downloadVideoToGallery(video: Video): Result<String> = withContext(Dispatchers.IO) {
        var sourceFile: File? = null
        var watermarkedFile: File? = null
        var pendingMediaUri: Uri? = null
        var legacyOutputFile: File? = null
        var mediaPublished = false
        try {
            val targetUrl = UbuntuStorageUrl.rewrite(video.videoUrl) ?: video.videoUrl
            val downloadIdentity = conectate.com.core.media.StorageReadSession.snapshot()?.identity
            val downloadedSourceFile = File(context.cacheDir, "download_${UUID.randomUUID()}.mp4")
            sourceFile = downloadedSourceFile
            conectate.com.core.media.StorageReadDownloads.downloadToFile(targetUrl, downloadedSourceFile, MAX_DOWNLOAD_VIDEO_BYTES)
            conectate.com.core.media.StorageReadSession.requireCurrent(downloadIdentity)

            val brandedFile = VideoWatermarkExporter.exportWithBrandWatermark(
                context = context,
                inputFile = downloadedSourceFile,
                userName = video.userName
            ).getOrElse { error ->
                return@withContext Result.failure(error)
            }
            watermarkedFile = brandedFile
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            conectate.com.core.media.StorageReadSession.requireCurrent(downloadIdentity)

            val safeUserName = sanitizeDownloadFilePart(video.userName.ifBlank { "usuario" })
            var filename = "Novvin_@${safeUserName}_${System.currentTimeMillis()}.mp4"
            val relativePath = "${Environment.DIRECTORY_MOVIES}/Novvin"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                    put(MediaStore.MediaColumns.TITLE, "Novvin @${video.userName}")
                    put(MediaStore.Video.Media.DESCRIPTION, "Video descargado desde Novvin | @${video.userName}")
                }

                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, contentValues)
                    ?: return@withContext Result.failure(Exception("No se pudo crear el archivo en galería."))
                pendingMediaUri = uri

                resolver.openOutputStream(uri)?.use { stream ->
                    brandedFile.inputStream().buffered().use { input ->
                        input.copyTo(stream, DOWNLOAD_COPY_BUFFER_BYTES)
                        stream.flush()
                    }
                } ?: return@withContext Result.failure(Exception("No se pudo escribir el video descargado."))

                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                conectate.com.core.media.StorageReadSession.requireCurrent(downloadIdentity)
                contentValues.clear()
                contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, contentValues, null, null)
                mediaPublished = true
            } else {
                val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
                val conectateDir = java.io.File(moviesDir, "Novvin").apply {
                    if (!exists()) {
                        mkdirs()
                    }
                }
                val legacyFile = java.io.File(conectateDir, filename)
                legacyOutputFile = legacyFile
                brandedFile.copyTo(legacyFile, overwrite = false)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                conectate.com.core.media.StorageReadSession.requireCurrent(downloadIdentity)
                mediaPublished = true
            }

            Result.success(filename)
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error downloading video", e)
            Result.failure(e)
        } finally {
            if (!mediaPublished) {
                pendingMediaUri?.let { uri ->
                    runCatching { context.contentResolver.delete(uri, null, null) }
                }
                runCatching { legacyOutputFile?.delete() }
            }
            runCatching { sourceFile?.delete() }
            runCatching { watermarkedFile?.delete() }
        }
    }

    suspend fun discardUnpublishedVideoDraft(attemptId: String): Result<Unit> {
        if (!shouldUseUbuntuBackend()) return Result.success(Unit)
        val normalizedId = attemptId.trim().lowercase()
        if (!Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
                .matches(normalizedId)) {
            return Result.failure(IllegalArgumentException("Identificador de borrador inválido."))
        }
        val account = authService.getCurrentUserId()
            ?: return Result.failure(IllegalStateException("La sesión ya no está disponible."))
        val token = authService.getAccessTokenAwait()
            ?: return Result.failure(IllegalStateException("La sesión ya no está disponible."))
        val published = localFallbackApiClient.getVideoByPublishId(token, normalizedId)
            .getOrElse { return Result.failure(it) }
        if (published != null) return Result.success(Unit)
        for ((bucket, extension) in listOf("videos" to "mp4", "thumbnails" to "jpg")) {
            if (authService.getCurrentUserId() != account) {
                return Result.failure(IllegalStateException("La cuenta cambió durante la limpieza del borrador."))
            }
            val objectPath = "$account/$normalizedId.$extension"
            val exists = storageService.listFiles(bucket, objectPath)
                .getOrElse { return Result.failure(it) }
                .any { it == objectPath }
            if (exists) {
                val deleted = storageService.deleteFile(bucket, objectPath)
                if (deleted.isFailure) return Result.failure(
                    deleted.exceptionOrNull() ?: IllegalStateException("No se pudo limpiar el archivo remoto."))
            }
        }
        return Result.success(Unit)
    }

    @Serializable
    private data class VideoInsertRequest(
        val id: String,
        val title: String,
        val description: String,
        @SerialName("video_url") val videoUrl: String,
        @SerialName("thumbnail_url") val thumbnailUrl: String,
        @SerialName("user_id") val userId: String,
        @SerialName("is_public") val isPublic: Boolean,
        @SerialName("is_sensitive") val isSensitive: Boolean = false,
        val tags: List<String>,
        @SerialName("user_name") val username: String,
        @SerialName("user_profile_image") val userProfileImage: String,
        @SerialName("is_verified") val isVerified: Boolean,
        val duration: Long,
        @SerialName("sound_id") val soundId: String? = null,
        @SerialName("sound_source_video_id") val soundSourceVideoId: String? = null,
        @SerialName("sound_title") val soundTitle: String? = null,
        @SerialName("sound_artist") val soundArtist: String? = null,
        @SerialName("sound_url") val soundUrl: String? = null,
        @SerialName("chapters") val chapters: List<VideoChapter> = emptyList(),
        @SerialName("allow_clip_sharing") val allowClipSharing: Boolean = true,
    )

    @Serializable
    private data class VideoUpdateRequest(
        val title: String,
        val description: String,
        @SerialName("is_public") val isPublic: Boolean,
        @SerialName("allow_clip_sharing") val allowClipSharing: Boolean,
    )





    suspend fun toggleLike(videoId: String, isLiked: Boolean): Result<Boolean> {
        return if (isLiked) {
             unlikeVideo(videoId).map { false }
        } else {
             likeVideo(videoId).map { true }
        }
    }

    suspend fun searchVideos(query: String): Result<List<Video>> = withContext(Dispatchers.IO) {
        try {
            if (shouldUseUbuntuBackend()) {
                val token = authService.getAccessTokenAwait()
                    ?: return@withContext Result.failure(Exception("No access token available"))
                return@withContext localFallbackApiClient.loadVideos(token, limit = 80, offset = 0, query = query)
            }

            // Using Postgrest 'or' for Title OR Description OR Tags
            var response = supabaseConfig.client.from("videos").select {
                filter {
                    val q = "%$query%"
                    or {
                        ilike("title", q)
                        ilike("description", q)
                        // Also search in tags if query matches any tag
                        cs("tags", listOf(query))
                    }
                    eq("is_public", true)
                }
                order("created_at", Order.DESCENDING)
                limit(50)
            }

            val rawVideos: List<Video> = response.decodeList()
            
            // Enrich with verification status (consistent with getVideos)
            if (rawVideos.isEmpty()) return@withContext Result.success(emptyList())

            var userIds = rawVideos.map { it.userId }.distinct()
            val profilesResponse = supabaseConfig.client.from("profiles")
                .select(Columns.list("id", "is_verified")) {
                    filter { isIn("id", userIds) }
                }
            
            val verifications = try {
                profilesResponse.decodeList<JsonObject>().associate {
                    it["id"]?.jsonPrimitive?.contentOrNull to (it["is_verified"]?.jsonPrimitive?.booleanOrNull ?: false)
                }
            } catch (e: Exception) { emptyMap() }

            var currentUserId = authService.getCurrentUserId()
            var likes = if (currentUserId != null) {
                var accessToken = authService.getAccessToken() ?: ""
                getUserLikedVideoIds(accessToken, currentUserId)
            } else emptySet()

            val enrichedVideos = rawVideos.map { video ->
                video.copy(
                    isVerified = verifications[video.userId] ?: false,
                    likedByMe = likes.contains(video.id)
                )
            }

            Result.success(enrichedVideos)
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "searchVideos error", e)
            Result.failure(e)
        }
    }

    suspend fun getVideoById(videoId: String): Result<Video> {
        return try {
            var accessToken = authService.getAccessTokenAwait()
                ?: return Result.failure(Exception("No access token available"))

            if (shouldUseUbuntuBackend()) {
                val result = localFallbackApiClient.loadVideo(accessToken, videoId)
                if (result.isFailure) return result
                val video = result.getOrThrow().normalizedStorageUrls()
                updateLocalVideoStats(video.id, video.views, video.likeCount, video.commentCount, video.shareCount)
                return Result.success(mergeWithLocalVideoStats(video))
            }

            var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                parameter("id", "eq.$videoId")
                parameter("select", "*")
            }

            if (response.status.isSuccess()) {
                val videos: List<Video> = response.body()
                var video = videos.firstOrNull()
                    ?: return Result.failure(Exception("Video not found"))
                
                // Set liked and shared status
                var currentUserId = authService.getCurrentUserId()
                if (currentUserId != null) {
                    val likedIds = getUserLikedVideoIds(accessToken, currentUserId)
                    var sharedIds = getUserSharedContentIds(currentUserId, "video")
                    video = video.copy(
                        likedByMe = likedIds.contains(video.id),
                        sharedByMe = sharedIds.contains(video.id)
                    )
                }
                
                Result.success(video)
            } else {
                Result.failure(Exception("Failed to fetch video: ${response.status}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Records at most one view for the same account and video during this app process.
     * Callers are still responsible for waiting until real playback crosses the UI threshold.
     *
     * @return true when this call performed the remote increment, false when the session had
     * already recorded (or is currently recording) the same video.
     */
    suspend fun incrementViews(videoId: String): Result<VideoViewIncrement> {
        val cleanVideoId = canonicalVideoId(videoId)
        if (cleanVideoId.isBlank()) {
            return Result.failure(IllegalArgumentException("Video id is blank"))
        }

        val accountId = authService.getCurrentUserId()
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
            ?: VideoViewSessionRegistry.ANONYMOUS_ACCOUNT

        if (!viewSessionRegistry.tryStart(accountId, cleanVideoId)) {
            return Result.success(VideoViewIncrement(recorded = false, totalViews = null))
        }

        return try {
            val result = incrementViewsRemotely(cleanVideoId)
            viewSessionRegistry.finish(accountId, cleanVideoId, result.isSuccess)
            result.map { total -> VideoViewIncrement(recorded = true, totalViews = total) }
        } catch (cancelled: CancellationException) {
            viewSessionRegistry.finish(accountId, cleanVideoId, succeeded = false)
            throw cancelled
        }
    }

    private suspend fun incrementViewsRemotely(videoId: String): Result<Int?> {
        return try {
            val accessToken = authService.getAccessTokenAwait()
            if (shouldUseUbuntuBackend()) {
                val token = accessToken ?: return Result.failure(Exception("No access token"))
                val result = localFallbackApiClient.incrementVideoView(token, videoId)
                if (result.isSuccess) {
                    val exactCount = result.getOrNull()
                    if (exactCount != null) {
                        setLocalVideoViewCount(videoId, exactCount)
                    } else {
                        updateLocalVideoViewCount(videoId, 1)
                    }
                }
                return result
            }

            // Use RPC to bypass RLS UPDATE restriction for views.
            val response = supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/rpc/increment_video_views") {
                header("apikey", supabaseConfig.supabaseAnonKey)
                if (accessToken != null) {
                    header("Authorization", "Bearer $accessToken")
                }
                header("Content-Type", "application/json")
                setBody(mapOf("video_id" to videoId))
            }

            if (response.status.isSuccess()) {
                android.util.Log.d("VideoRepository", "incrementViews SUCCESS for $videoId")
                updateLocalVideoViewCount(videoId, 1)
                Result.success(null)
            } else {
                val errBody = try { response.body<String>() } catch (_: Exception) { "no body" }
                android.util.Log.e(
                    "VideoRepository",
                    "incrementViews FAILURE for $videoId: ${response.status} - $errBody"
                )
                Result.failure(Exception("Failed to increment views: ${response.status}"))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "incrementViews CRASH for $videoId", e)
            Result.failure(e)
        }
    }

    fun getCommentsFlow(videoId: String): Flow<List<VideoComment>> = callbackFlow {
        android.util.Log.d("VideoRepository", "getCommentsFlow called for videoId: $videoId")
        acquireCommentSubscription(videoId)

        val roomJob = launch {
            android.util.Log.d("VideoRepository", "Starting to collect from Room for videoId: $videoId")
            videoCommentDao.getCommentsFlow(videoId).collect { entities ->
                android.util.Log.d("VideoRepository", "Room emitted ${entities.size} comments for videoId: $videoId")
                trySend(entities.map { it.toDomain() })
            }
        }

        awaitClose {
            roomJob.cancel()
            repositoryScope.launch {
                releaseCommentSubscription(videoId)
            }
        }
    }.distinctUntilChanged()

    private suspend fun acquireCommentSubscription(videoId: String) {
        commentSubscriptionsMutex.withLock {
            var currentCollectors = activeCommentCollectors[videoId] ?: 0
            activeCommentCollectors[videoId] = currentCollectors + 1
            if (currentCollectors == 0) {
                activeCommentSubscriptionJobs[videoId] = repositoryScope.launch {
                    refreshCommentsFromNetwork(videoId)
                    subscribeToVideoComments(videoId)
                }
            }
        }
    }

    private suspend fun releaseCommentSubscription(videoId: String) {
        var jobToCancel = commentSubscriptionsMutex.withLock {
            var currentCollectors = activeCommentCollectors[videoId] ?: return@withLock null
            var remainingCollectors = currentCollectors - 1
            if (remainingCollectors > 0) {
                activeCommentCollectors[videoId] = remainingCollectors
                null
            } else {
                activeCommentCollectors.remove(videoId)
                activeCommentSubscriptionJobs.remove(videoId)
            }
        }
        jobToCancel?.cancel()
    }

    private suspend fun refreshCommentsFromNetwork(videoId: String) {
        try {
            android.util.Log.d("VideoRepository", "Fetching comments from network for videoId: $videoId")
            if (shouldUseUbuntuBackend()) {
                val token = authService.getAccessTokenAwait() ?: return
                val comments = localFallbackApiClient.loadVideoComments(token, videoId)
                    .getOrElse { error ->
                        android.util.Log.e("VideoRepository", "Failed to fetch Ubuntu comments", error)
                        return
                    }
                val entities = comments.map { VideoCommentEntity.fromDomain(it.normalizedStorageUrls()) }
                videoCommentDao.deleteCommentsByVideo(videoId)
                videoCommentDao.insertComments(entities)
                setLocalVideoCommentCount(videoId, comments.size)
                return
            }

            var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/video_comments") {
                header("apikey", supabaseConfig.supabaseAnonKey)
                if (authService.getAccessToken() != null) {
                    header("Authorization", "Bearer ${authService.getAccessToken()}")
                }
                parameter("video_id", "eq.$videoId")
                parameter("order", "created_at.desc")
                // CRITICAL: Join with profiles to get LIVE name and avatar
                parameter("select", "*,profiles(username,full_name,avatar_url)")
            }
            
            if (response.status.isSuccess()) {
                var comments = response.body<List<VideoComment>>().map { it.normalizedStorageUrls() }
                android.util.Log.d("VideoRepository", "Fetched ${comments.size} comments from network")
                val entities = comments.map { VideoCommentEntity.fromDomain(it) }
                videoCommentDao.deleteCommentsByVideo(videoId)
                videoCommentDao.insertComments(entities)
                setLocalVideoCommentCount(videoId, comments.size)
                android.util.Log.d("VideoRepository", "Inserted ${entities.size} comments to Room")
            } else {
                android.util.Log.e("VideoRepository", "Failed to fetch comments: ${response.status}")
            }
        } catch (e: Exception) {
             android.util.Log.e("VideoRepository", "Error fetching comments history", e)
        }
    }



    private suspend fun subscribeToVideoComments(videoId: String) {
        android.util.Log.d("VideoRepository", "Starting Realtime subscription for video: $videoId")
        if (supabaseConfig.isLocalFallbackPrimary) {
            val token = authService.getAccessTokenAwait() ?: return
            val channel = "video-comments:${canonicalVideoId(videoId)}"
            ubuntuRealtimeClient.updateAccessToken(token)
            ubuntuRealtimeClient.subscribe(channel)
            try {
                ubuntuRealtimeClient.events
                    .filter { it.channel == channel && it.event.startsWith("video_comment_") }
                    .collect { refreshCommentsFromNetwork(videoId) }
            } finally {
                ubuntuRealtimeClient.unsubscribe(channel)
            }
            return
        }
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            var realtimeChannel: RealtimeChannel? = null
            try {
                realtimeChannel = supabaseConfig.client.realtime.channel("video_comments_$videoId")
                
                android.util.Log.d("VideoRepository", "Creating Realtime channel: video_comments_$videoId")

                val commentFlow = realtimeChannel.postgresChangeFlow<PostgresAction>(schema = "public") {
                    this.table = "video_comments"
                    this.filter = "video_id=eq.$videoId"
                }

                supabaseConfig.subscribeRealtimeChannel(
                    channel = realtimeChannel,
                    reason = "video-comments-$videoId"
                )
                android.util.Log.d("VideoRepository", "Subscribed to Realtime channel for video: $videoId")

                commentFlow.collect { change ->
                    android.util.Log.d("VideoRepository", "Realtime change received: ${change::class.simpleName}")
                    when (change) {
                        is PostgresAction.Insert -> {
                            var comment = change.decodeRecord<VideoComment>().normalizedStorageUrls()
                            // Insert into Room
                            repositoryScope.launch {
                                videoCommentDao.insertComment(VideoCommentEntity.fromDomain(comment))
                                updateLocalVideoCommentCount(videoId, 1)
                            }
                        }
                        is PostgresAction.Delete -> {
                            var id = change.oldRecord["id"]?.jsonPrimitive?.contentOrNull
                            if (id != null) {
                                repositoryScope.launch {
                                    videoCommentDao.deleteComment(id)
                                    updateLocalVideoCommentCount(videoId, -1)
                                }
                            }
                        }
                        is PostgresAction.Update -> {
                            val comment = change.decodeRecord<VideoComment>().normalizedStorageUrls()
                            repositoryScope.launch {
                                videoCommentDao.insertComment(VideoCommentEntity.fromDomain(comment))
                            }
                        }
                        else -> {}
                    }
                }
            } catch (e: CancellationException) {
                android.util.Log.d("VideoRepository", "Comments subscription cancelled for video: $videoId")
                throw e
            } catch (e: Exception) {
                android.util.Log.e("VideoRepository", "Error in Realtime subscription for video: $videoId", e)
                kotlinx.coroutines.delay(3000)
                android.util.Log.d("VideoRepository", "Refreshing comments from network after error")
                refreshCommentsFromNetwork(videoId)
            } finally {
                try {
                    android.util.Log.d("VideoRepository", "Unsubscribing from Realtime channel: comments:$videoId")
                    realtimeChannel?.unsubscribe()
                 } catch (e: Exception) {
                    android.util.Log.e("VideoRepository", "Error unsubscribing from channel", e)
                }
            }
        }
        android.util.Log.d("VideoRepository", "Realtime subscription ended for video: $videoId")
    }

    fun getVideoStatsFlow(videoId: String): Flow<VideoStatsEntity?> = callbackFlow {
        val cleanVideoId = canonicalVideoId(videoId)
        if (cleanVideoId.isBlank()) {
            trySend(null)
            close()
            return@callbackFlow
        }

        videoStatsDao.deleteStatsAliases(cleanVideoId)
        acquireStatsSubscription(cleanVideoId)

        val statsJob = launch {
            videoStatsDao.getStatsFlow(cleanVideoId).collect {
                trySend(it)
            }
        }

        awaitClose {
            statsJob.cancel()
            repositoryScope.launch {
                releaseStatsSubscription(cleanVideoId)
            }
        }
    }.distinctUntilChanged()

    suspend fun loadVideoCommentsNow(videoId: String): Result<List<VideoComment>> = withContext(Dispatchers.IO) {
        try {
            val cleanVideoId = canonicalVideoId(videoId)
            if (cleanVideoId.isBlank()) {
                return@withContext Result.failure(Exception("Video invalido"))
            }

            if (shouldUseUbuntuBackend()) {
                val token = authService.getAccessTokenAwait()
                    ?: return@withContext Result.failure(Exception("No access token available"))
                val remoteComments = localFallbackApiClient.loadVideoComments(token, cleanVideoId)
                    .getOrElse { error ->
                        val localOnly = videoCommentDao.getComments(cleanVideoId)
                            .map { it.toDomain().normalizedStorageUrls() }
                        return@withContext if (localOnly.isNotEmpty()) {
                            Result.success(localOnly)
                        } else {
                            Result.failure(error)
                        }
                    }
                    .map {
                        it.copy(
                            videoId = cleanVideoId,
                            parentId = normalizeCommentParentId(it.parentId)
                        ).normalizedStorageUrls()
                    }
                val authoritative = mergeVideoComments(remoteComments)
                videoCommentDao.deleteCommentsByVideo(cleanVideoId)
                videoCommentDao.insertComments(authoritative.map { VideoCommentEntity.fromDomain(it) })
                setLocalVideoCommentCount(cleanVideoId, authoritative.size)
                return@withContext Result.success(authoritative)
            }

            refreshCommentsFromNetwork(cleanVideoId)
            val comments = videoCommentDao.getComments(cleanVideoId)
                .map { it.toDomain().normalizedStorageUrls() }
            Result.success(mergeVideoComments(comments))
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "loadVideoCommentsNow failed for $videoId", e)
            Result.failure(e)
        }
    }

    private fun mergeVideoComments(comments: List<VideoComment>): List<VideoComment> {
        return comments
            .asSequence()
            .map {
                it.copy(
                    id = it.id.trim(),
                    videoId = canonicalVideoId(it.videoId),
                    parentId = normalizeCommentParentId(it.parentId)
                ).normalizedStorageUrls()
            }
            .filter { it.id.isNotBlank() && it.videoId.isNotBlank() }
            .distinctBy { it.id.trim().lowercase() }
            .sortedByDescending { commentCreatedMillis(it.created_at) }
            .toList()
    }

    private fun commentCreatedMillis(value: String): Long {
        val clean = value.trim()
        if (clean.isBlank()) return 0L
        return runCatching { java.time.OffsetDateTime.parse(clean).toInstant().toEpochMilli() }
            .getOrElse {
                runCatching { java.time.Instant.parse(clean).toEpochMilli() }.getOrDefault(0L)
            }
    }

    private suspend fun acquireStatsSubscription(videoId: String) {
        statsSubscriptionsMutex.withLock {
            var currentCollectors = activeStatsCollectors[videoId] ?: 0
            activeStatsCollectors[videoId] = currentCollectors + 1
            if (currentCollectors == 0) {
                activeStatsSubscriptionJobs[videoId] = repositoryScope.launch {
                    refreshVideoStatsFromNetwork(videoId)
                    subscribeToVideoStats(videoId)
                }
            }
        }
    }

    private suspend fun releaseStatsSubscription(videoId: String) {
        var jobToCancel = statsSubscriptionsMutex.withLock {
            var currentCollectors = activeStatsCollectors[videoId] ?: return@withLock null
            var remainingCollectors = currentCollectors - 1
            if (remainingCollectors > 0) {
                activeStatsCollectors[videoId] = remainingCollectors
                null
            } else {
                activeStatsCollectors.remove(videoId)
                activeStatsSubscriptionJobs.remove(videoId)
            }
        }
        jobToCancel?.cancel()
    }

    private suspend fun refreshVideoStatsFromNetwork(videoId: String) {
        if (shouldUseUbuntuBackend()) {
            val token = authService.getAccessTokenAwait() ?: return
            val video = localFallbackApiClient.loadVideo(token, videoId)
                .getOrElse { error ->
                    android.util.Log.e("VideoRepository", "Ubuntu video stats refresh failed for $videoId", error)
                    return
                }
            updateLocalVideoStats(video.id, video.views, video.likeCount, video.commentCount, video.shareCount)
            return
        }

        val realLikes = getRealLikeCount(videoId)
        val realComments = getRealCommentCount(videoId)
        val realViews = getRealViewCount(videoId)
        val realShares = getRealShareCount(videoId)

        val cleanVideoId = canonicalVideoId(videoId)
        if (cleanVideoId.isBlank()) return
        videoStatsDao.deleteStatsAliases(cleanVideoId)
        videoStatsDao.insertStats(
            VideoStatsEntity(
                videoId = cleanVideoId,
                likeCount = realLikes,
                commentCount = realComments,
                viewCount = realViews,
                shareCount = realShares
            )
        )
    }



    private suspend fun subscribeToVideoStats(videoId: String) {
        if (supabaseConfig.isLocalFallbackPrimary) {
            android.util.Log.d("VideoRepository", "Ubuntu primary backend: Supabase Realtime video stats disabled")
            return
        }
        while (currentCoroutineContext().isActive) {
            var channel = supabaseConfig.client.realtime.channel("video_stats_$videoId")

            try {
                supabaseConfig.subscribeRealtimeChannel(
                    channel = channel,
                    reason = "video-stats-$videoId"
                )

                kotlinx.coroutines.coroutineScope {
                    launch {
                        val videoStatsChanges = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
                            this.table = "videos"
                            this.filter = "id=eq.$videoId"
                        }

                        videoStatsChanges.collect { update ->
                            val rawData = update.record
                            var views = rawData["views"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                            var likeCount = rawData["like_count"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                            var commentCount = rawData["comment_count"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                            var shareCount = rawData["share_count"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0

                            android.util.Log.d("VideoRepository", "Stats update received for $videoId: views=$views, likes=$likeCount, shares=$shareCount")
                            updateLocalVideoStats(videoId, views, likeCount, commentCount, shareCount)
                        }
                    }

                    launch {
                        val likeChanges = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                            this.table = "video_likes"
                            this.filter = "video_id=eq.$videoId"
                        }

                        likeChanges.collect {
                            var newCount = getRealLikeCount(videoId)
                            if (newCount >= 0) {
                                val (cleanVideoId, current) = currentCanonicalVideoStats(videoId) ?: return@collect
                                videoStatsDao.insertStats(
                                    current.copy(
                                        videoId = cleanVideoId,
                                        likeCount = newCount,
                                        lastUpdated = System.currentTimeMillis()
                                    )
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                android.util.Log.d(
                    "VideoRepository",
                    "subscribeToVideoStats cancelled for $videoId: ${e.javaClass.simpleName}"
                )
                throw e
            } catch (e: Exception) {
                android.util.Log.e("VideoRepository", "Error in subscribeToVideoStats for $videoId", e)
                delay(3000)
                refreshVideoStatsFromNetwork(videoId)
            } finally {
                runCatching { channel.unsubscribe() }
                    .onFailure { unsubscribeError ->
                        android.util.Log.e("VideoRepository", "Error unsubscribing video stats channel for $videoId", unsubscribeError)
                    }
            }
        }
    }

    private suspend fun getRealLikeCount(videoId: String): Int {
         return try {
             var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/video_likes") {
                 header("Authorization", "Bearer ${authService.getAccessToken()}")
                 header("apikey", supabaseConfig.supabaseAnonKey)
                 parameter("video_id", "eq.$videoId")
                 header("Prefer", "count=exact")
                 parameter("select", "id")
                 parameter("limit", "1")
             }
             if (response.status.isSuccess()) {
                 var contentRange = response.headers["Content-Range"]
                 contentRange?.substringAfterLast("/")?.toIntOrNull() ?: 0
             } else 0
         } catch (e: CancellationException) {
             android.util.Log.d("VideoRepository", "Like count refresh cancelled for $videoId")
             throw e
         } catch (e: Exception) { 0 }
    }

    private suspend fun getRealCommentCount(videoId: String): Int {
         return try {
             var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/video_comments") {
                 header("Authorization", "Bearer ${authService.getAccessToken()}")
                 header("apikey", supabaseConfig.supabaseAnonKey)
                 parameter("video_id", "eq.$videoId")
                 header("Prefer", "count=exact")
                 parameter("select", "id")
                 parameter("limit", "1")
             }
             if (response.status.isSuccess()) {
                 var contentRange = response.headers["Content-Range"]
                 contentRange?.substringAfterLast("/")?.toIntOrNull() ?: 0
             } else 0
         } catch (e: CancellationException) {
             android.util.Log.d("VideoRepository", "Comment count refresh cancelled for $videoId")
             throw e
         } catch (e: Exception) { 0 }
    }

    private suspend fun getRealViewCount(videoId: String): Int {
         return try {
             var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
                 header("Authorization", "Bearer ${authService.getAccessToken()}")
                 header("apikey", supabaseConfig.supabaseAnonKey)
                 parameter("id", "eq.$videoId")
                 parameter("select", "views")
             }
             if (response.status.isSuccess()) {
                 var videos = response.body<List<Map<String, Int>>>()
                 var views = videos.firstOrNull()?.get("views") ?: 0
                 android.util.Log.d("VideoRepository", "Fetched views for $videoId: $views")
                 views
             } else {
                 android.util.Log.e("VideoRepository", "Failed to fetch views for $videoId: ${response.status}")
                 0
             }
         } catch (e: CancellationException) {
             android.util.Log.d("VideoRepository", "View count refresh cancelled for $videoId")
             throw e
         } catch (e: Exception) {
             android.util.Log.e("VideoRepository", "Exception fetching views for $videoId", e)
             0 
         }
    }

    private suspend fun getRealShareCount(videoId: String): Int {
         return try {
             var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
                 header("Authorization", "Bearer ${authService.getAccessToken()}")
                 header("apikey", supabaseConfig.supabaseAnonKey)
                 parameter("id", "eq.$videoId")
                 parameter("select", "share_count")
             }
             if (response.status.isSuccess()) {
                 var videos = response.body<List<Map<String, Int>>>()
                 videos.firstOrNull()?.get("share_count") ?: 0
             } else 0
         } catch (e: CancellationException) {
             android.util.Log.d("VideoRepository", "Share count refresh cancelled for $videoId")
             throw e
         } catch (e: Exception) { 0 }
    }

    suspend fun addComment(
        videoId: String, 
        content: String,
        contentType: String = "text",
        mediaUrl: String? = null,
        parentId: String? = null
    ): Result<VideoComment> {
        return try {
            android.util.Log.d(
                "VideoRepository",
                "addComment called for videoId=$videoId, contentType=$contentType, contentLength=${content.length}"
            )
            var accessToken = authService.getAccessTokenAwait()
                ?: return Result.failure(Exception("No access token available"))

            var userId = authService.getCurrentUserId()
                ?: return Result.failure(Exception("No user ID available"))

            val safeContent = if (contentType.equals("text", ignoreCase = true)) {
                val moderation = moderationService.moderate(
                    text = content,
                    context = ModerationContext.COMMENT_CONTENT
                )
                if (moderation.verdict == ModerationVerdict.BLOCK) {
                    return Result.failure(
                        Exception("Comentario bloqueado: revisa el lenguaje y vuelve a intentarlo.")
                    )
                }
                moderation.sanitizedText
            } else {
                content.trim()
            }
            if (safeContent.isBlank() && mediaUrl.isNullOrBlank()) {
                return Result.failure(Exception("El comentario no puede estar vacío"))
            }

            if (shouldUseUbuntuBackend()) {
                val inserted = localFallbackApiClient.addVideoComment(
                    accessToken = accessToken,
                    videoId = videoId,
                    content = safeContent,
                    contentType = contentType,
                    mediaUrl = UbuntuStorageUrl.rewrite(mediaUrl),
                    parentId = parentId
                )
                if (inserted.isFailure) {
                    return Result.failure(inserted.exceptionOrNull() ?: Exception("No se pudo comentar en Ubuntu"))
                }
                val comment = inserted.getOrThrow()
                    .copy(videoId = videoId, parentId = normalizeCommentParentId(parentId))
                    .normalizedStorageUrls()
                runCatching {
                    withContext(Dispatchers.IO) {
                        videoCommentDao.insertComment(VideoCommentEntity.fromDomain(comment))
                    }
                    updateLocalVideoCommentCount(videoId, 1)
                    refreshCommentsFromNetwork(videoId)
                }.onFailure { error ->
                    android.util.Log.w("VideoRepository", "El comentario se guardó, pero falló la actualización local", error)
                }
                return Result.success(comment)
            }

            // Fetch User Profile for metadata
            var userName = "Usuario"
            var userAvatar = ""
            try {
                val profileRes = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/profiles") {
                    header("Authorization", "Bearer $accessToken")
                    header("apikey", supabaseConfig.supabaseAnonKey)
                    parameter("id", "eq.$userId")
                    parameter("select", "username,full_name,display_name,avatar_url")
                }
                if (profileRes.status.isSuccess()) {
                     val profiles = profileRes.body<List<kotlinx.serialization.json.JsonObject>>()
                     val p = profiles.firstOrNull()
                     // Try multiple fields for name
                     userName = getSafeString("display_name", p ?: JsonObject(emptyMap()))
                         ?: getSafeString("username", p ?: JsonObject(emptyMap()))
                         ?: getSafeString("full_name", p ?: JsonObject(emptyMap()))
                         ?: "Usuario"
                     userAvatar = UbuntuStorageUrl.rewrite(getSafeString("avatar_url", p ?: JsonObject(emptyMap()))).orEmpty()
                     android.util.Log.d("VideoRepository", "User profile fetched for video comment author")
                }
            } catch (e: Exception) {
                android.util.Log.e("VideoRepository", "Error fetching user profile", e)
            }
            val normalizedMediaUrl = UbuntuStorageUrl.rewrite(mediaUrl)

            var commentId = java.util.UUID.randomUUID().toString()
            
            android.util.Log.d("VideoRepository", "Sending video comment for videoId=$videoId with commentId=$commentId")
            
            var data = buildJsonObject {
                put("id", commentId)
                put("video_id", videoId)
                put("user_id", userId)
                put("content", safeContent)
                put("created_at", java.time.OffsetDateTime.now().toString())
                if (userName.isNotBlank()) put("user_name", userName)
                if (userAvatar.isNotBlank()) put("user_profile_image", userAvatar)
                if (contentType.isNotBlank()) put("content_type", contentType)
                if (normalizedMediaUrl != null) put("media_url", normalizedMediaUrl)
                if (parentId != null) put("parent_comment_id", parentId)
            }

            var response = try {
                supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/video_comments") {
                    header("Authorization", "Bearer $accessToken")
                    header("apikey", supabaseConfig.supabaseAnonKey)
                    header("Content-Type", "application/json")
                    header("Prefer", "return=representation")
                    setBody(data)
                }
            } catch (e: Exception) {
                android.util.Log.e("VideoRepository", "Network error during first attempt", e)
                return Result.failure(e)
            }

            // FALLBACK: If 'content' is undefined, try 'comment' (just in case)
            if (response.status.value == 400) {
                var errorBody = response.body<String>()
                if (errorBody.contains("undefined column: 'content'")) {
                    android.util.Log.w("VideoRepository", "Column 'content' undefined, trying 'comment' fallback...")
                    
                    val fallbackData = buildJsonObject {
                        put("id", commentId)
                        put("video_id", videoId)
                        put("user_id", userId)
                        put("comment", safeContent) // Fallback column
                        put("created_at", java.time.OffsetDateTime.now().toString())
                        if (userName.isNotBlank()) put("user_name", userName)
                        if (userAvatar.isNotBlank()) put("user_profile_image", userAvatar)
                        if (contentType.isNotBlank()) put("content_type", contentType)
                        if (normalizedMediaUrl != null) put("media_url", normalizedMediaUrl)
                    }
                    
                    response = try {
                        supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/video_comments") {
                            header("Authorization", "Bearer $accessToken")
                            header("apikey", supabaseConfig.supabaseAnonKey)
                            header("Content-Type", "application/json")
                            header("Prefer", "return=representation")
                            setBody(fallbackData)
                        }
                    } catch (e: Exception) {
                        return Result.failure(e)
                    }
                }
            }

            android.util.Log.d("VideoRepository", "Supabase response status: ${response.status}")
            if (response.status.isSuccess()) {
                val rawBody = response.body<String>()
                android.util.Log.d("VideoRepository", "Video comment insert succeeded for commentId=$commentId")
                
                try {
                    val insertedComments = lenientNetworkJson.decodeFromString<List<VideoComment>>(rawBody)
                    val insertedComment = (insertedComments.firstOrNull() ?: VideoComment(
                        id = commentId,
                        videoId = videoId,
                        userId = userId,
                        userName = userName,
                        userProfileImage = userAvatar,
                        content = safeContent,
                        contentType = contentType,
                        mediaUrl = normalizedMediaUrl
                    )).copy(parentId = normalizeCommentParentId(parentId)).normalizedStorageUrls()
                    
                    android.util.Log.d("VideoRepository", "Inserting to Room: ${insertedComment.id}")
                    withContext(Dispatchers.IO) {
                        videoCommentDao.insertComment(VideoCommentEntity.fromDomain(insertedComment.normalizedStorageUrls()))
                    }
                    
                    refreshCommentsFromNetwork(videoId)
                    
                    // Trigger owner/reply notification and mentions.
                    val primaryRecipients = mutableSetOf<String>()
                    val trimmedPreview = safeContent.trim().take(160)
                    if (!parentId.isNullOrBlank()) {
                        resolveVideoCommentOwnerId(parentId)?.let { parentOwnerId ->
                            if (primaryRecipients.add(parentOwnerId)) {
                                notificationRepository.sendNotification(
                                    recipientId = parentOwnerId,
                                    type = "reply_video",
                                    targetId = videoId,
                                    content = trimmedPreview,
                                    extraData = buildJsonObject { 
                                        put("comment_id", JsonPrimitive(commentId))
                                        put("parent_id", JsonPrimitive(parentId))
                                    }
                                )
                            }
                        }
                    }
                    getVideo(videoId).onSuccess { video ->
                        if (primaryRecipients.add(video.userId)) {
                            notificationRepository.sendNotification(
                                recipientId = video.userId,
                                type = if (parentId == null) "comment_video" else "reply_video",
                                targetId = videoId,
                                content = trimmedPreview,
                                extraData = buildJsonObject { 
                                    put("comment_id", JsonPrimitive(commentId))
                                    if (parentId != null) put("parent_id", JsonPrimitive(parentId))
                                }
                            )
                        }
                    }
                    notifyMentionsForVideoComment(
                        videoId = videoId,
                        commentId = commentId,
                        parentId = parentId,
                        commentContent = safeContent,
                        actorId = userId,
                        alreadyNotifiedUserIds = primaryRecipients
                    )
                    
                    Result.success(insertedComment)
                } catch (e: Exception) {
                    android.util.Log.e("VideoRepository", "Error processing success response", e)
                    val fallbackComment = VideoComment(
                        id = commentId,
                        videoId = videoId,
                        userId = userId,
                        userName = userName,
                        userProfileImage = userAvatar,
                        content = safeContent,
                        created_at = java.time.OffsetDateTime.now().toString(),
                        parentId = normalizeCommentParentId(parentId),
                        contentType = contentType,
                        mediaUrl = normalizedMediaUrl
                    ).normalizedStorageUrls()
                    withContext(Dispatchers.IO) {
                        videoCommentDao.insertComment(VideoCommentEntity.fromDomain(fallbackComment))
                    }
                    refreshCommentsFromNetwork(videoId)
                    Result.success(fallbackComment)
                }
            } else {
                var errorBody = response.body<String>()
                android.util.Log.e(
                    "VideoRepository",
                    "Final Supabase error while adding comment: ${response.status} - ${errorBody.take(200)}"
                )
                Result.failure(Exception("Supabase error: ${response.status} - $errorBody"))
            }

        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Exception in addComment", e)
            Result.failure(e)
        }
    }


    suspend fun getCommentAudioUrl(pathOrUrl: String): String {
        return if (pathOrUrl.startsWith("http")) {
            UbuntuStorageUrl.rewrite(pathOrUrl).orEmpty()
        } else {
            UbuntuStorageUrl.rewrite(storageService.getPublicUrl("video-comments-media", pathOrUrl)).orEmpty()
        }
    }

    suspend fun deleteComment(commentId: String): Result<Unit> {
        return try {
            var accessToken = authService.getAccessTokenAwait() ?: return Result.failure(Exception("No token"))

            if (shouldUseUbuntuBackend()) {
                val result = localFallbackApiClient.deleteVideoComment(accessToken, commentId)
                if (result.isSuccess) {
                    withContext(Dispatchers.IO) {
                        videoCommentDao.deleteComment(commentId)
                    }
                }
                return result
            }

            android.util.Log.d("VideoRepository", "Deleting comment from Supabase: $commentId")
            var rpcResponse = supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/rpc/secure_delete_video_comment") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                header("Content-Type", "application/json")
                setBody(buildJsonObject { put("p_comment_id", JsonPrimitive(commentId)) })
            }
            val rpcBody = runCatching { rpcResponse.bodyAsText() }.getOrDefault("")
            val missingRpc = (rpcResponse.status.value == 400 || rpcResponse.status.value == 404) &&
                rpcBody.lowercase().contains("secure_delete_video_comment")

            val deletedRemotely = if (rpcResponse.status.isSuccess()) {
                true
            } else if (missingRpc) {
                var fallbackResponse = supabaseConfig.httpClient.delete("${supabaseConfig.supabaseUrl}/rest/v1/video_comments") {
                    header("Authorization", "Bearer $accessToken")
                    header("apikey", supabaseConfig.supabaseAnonKey)
                    header("Prefer", "return=representation")
                    parameter("id", "eq.$commentId")
                }
                fallbackResponse.status.isSuccess() && fallbackResponse.bodyAsText().trim() != "[]"
            } else {
                return Result.failure(Exception("No tienes permisos para eliminar este comentario."))
            }

            if (!deletedRemotely) {
                return Result.failure(Exception("No se pudo eliminar el comentario."))
            }

            android.util.Log.d("VideoRepository", "Deleting comment from Room: $commentId")
            withContext(Dispatchers.IO) {
                videoCommentDao.deleteComment(commentId)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun addStickerComment(videoId: String, stickerUrl: String, label: String): Result<VideoComment> =
        addComment(
            videoId = videoId,
            content = label.ifBlank { "Sticker" },
            contentType = "sticker",
            mediaUrl = stickerUrl
        )

    suspend fun editComment(commentId: String, content: String): Result<Unit> {
        val token = authService.getAccessTokenAwait() ?: return Result.failure(Exception("No access token"))
        if (!shouldUseUbuntuBackend()) return Result.failure(Exception("Edición no disponible en el backend actual."))
        val videoId = videoCommentDao.getCommentById(commentId)?.videoId
        val result = localFallbackApiClient.editVideoComment(token, commentId, content.trim())
        if (result.isSuccess && !videoId.isNullOrBlank()) refreshCommentsFromNetwork(videoId)
        return result
    }

    suspend fun setCommentReaction(commentId: String, reactionType: String?): Result<Unit> {
        val token = authService.getAccessTokenAwait() ?: return Result.failure(Exception("No access token"))
        if (!shouldUseUbuntuBackend()) return Result.failure(Exception("Reacciones no disponibles en el backend actual."))
        val videoId = videoCommentDao.getCommentById(commentId)?.videoId
        val result = localFallbackApiClient.setVideoCommentReaction(token, commentId, reactionType)
        if (result.isSuccess && !videoId.isNullOrBlank()) refreshCommentsFromNetwork(videoId)
        return result
    }

    suspend fun reportComment(commentId: String, reason: String, details: String = ""): Result<Unit> {
        val token = authService.getAccessTokenAwait() ?: return Result.failure(Exception("No access token"))
        if (!shouldUseUbuntuBackend()) return Result.failure(Exception("Reportes no disponibles en el backend actual."))
        val videoId = videoCommentDao.getCommentById(commentId)?.videoId
        val result = localFallbackApiClient.reportVideoComment(token, commentId, reason, details)
        if (result.isSuccess) {
            videoCommentDao.deleteComment(commentId)
            if (!videoId.isNullOrBlank()) refreshCommentsFromNetwork(videoId)
        }
        return result
    }

    suspend fun setVideoFavorite(videoId: String, favorite: Boolean): Result<Unit> {
        val token = authService.getAccessTokenAwait() ?: return Result.failure(Exception("No access token"))
        if (!shouldUseUbuntuBackend()) return Result.failure(Exception("Favoritos no disponibles en el backend actual."))
        return localFallbackApiClient.setVideoFavorite(token, videoId, favorite)
    }

    suspend fun likeVideo(videoId: String): Result<Unit> {
        return try {
            var accessToken = authService.getAccessTokenAwait() ?: return Result.failure(Exception("No access token"))
            var userId = authService.getCurrentUserId() ?: return Result.failure(Exception("No user ID"))

            if (shouldUseUbuntuBackend()) {
                val result = localFallbackApiClient.setVideoReaction(accessToken, videoId, liked = true)
                if (result.isSuccess) incrementLikeCount(videoId, 1)
                return result
            }

            val likeData = mapOf("video_id" to videoId, "user_id" to userId)
            
            // Insert into video_likes
            var response = supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/video_likes") {
                 header("Authorization", "Bearer $accessToken")
                 header("apikey", supabaseConfig.supabaseAnonKey)
                 header("Content-Type", "application/json") // ✅ FIX: Added missing Content-Type header
                 header("Prefer", "return=minimal")
                 setBody(likeData)
            }
            
            if (response.status.isSuccess()) {
                // Trigger increment on videos table
                incrementLikeCount(videoId, 1)
                
                // Trigger notification removed - handled by DB trigger notify_on_video_like
                
                Result.success(Unit)
            } else {
                var errorBody = try { response.body<String>() } catch (e: Exception) { "" }
                // Ignore duplicate key error (already liked)
                if (errorBody.contains("duplicate key") || errorBody.contains("23505")) {
                    Result.success(Unit)
                } else {
                    Result.failure(Exception("Failed to like: ${response.status}"))
                }
            }
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun unlikeVideo(videoId: String): Result<Unit> {
        return try {
            var accessToken = authService.getAccessTokenAwait() ?: return Result.failure(Exception("No access token"))
            var userId = authService.getCurrentUserId() ?: return Result.failure(Exception("No user ID"))

            if (shouldUseUbuntuBackend()) {
                val result = localFallbackApiClient.setVideoReaction(accessToken, videoId, liked = false)
                if (result.isSuccess) incrementLikeCount(videoId, -1)
                return result
            }

            var response = supabaseConfig.httpClient.delete("${supabaseConfig.supabaseUrl}/rest/v1/video_likes") {
                 header("Authorization", "Bearer $accessToken")
                 header("apikey", supabaseConfig.supabaseAnonKey)
                 header("Prefer", "return=representation")
                 parameter("video_id", "eq.$videoId")
                 parameter("user_id", "eq.$userId")
            }
            
            if (response.status.isSuccess()) {
                // Decrement only when we actually deleted one existing like.
                val deletedRows = runCatching {
                    val raw = response.bodyAsText()
                    if (raw.isBlank()) 0 else Json.decodeFromString<List<JsonObject>>(raw).size
                }.getOrDefault(1) // keep backward compatibility when backend ignores return=representation

                if (deletedRows > 0) {
                    incrementLikeCount(videoId, -1)
                }
                Result.success(Unit)
            } else {
                Result.failure(Exception("Failed to unlike: ${response.status}"))
            }
        } catch (e: Exception) { Result.failure(e) }
    }

    private suspend fun incrementLikeCount(videoId: String, delta: Int) {
         try {
            if (shouldUseUbuntuBackend()) {
                val cleanVideoId = canonicalVideoId(videoId)
                if (cleanVideoId.isBlank()) return
                val current = currentCanonicalVideoStats(cleanVideoId)?.second ?: return
                videoStatsDao.insertStats(
                    current.copy(
                        videoId = cleanVideoId,
                        likeCount = (current.likeCount + delta).coerceAtLeast(0),
                        lastUpdated = System.currentTimeMillis()
                    )
                )
                return
            }

            var accessToken = authService.getAccessTokenAwait() ?: return
            
            // Use RPC for atomic update (avoids race conditions)
            var response = supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/rpc/increment_like_count") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                header("Content-Type", "application/json")
                setBody(mapOf("video_id" to videoId, "delta" to delta))
            }
            
            // Fallback to manual update if RPC doesn't exist
            if (!response.status.isSuccess()) {
                // Get current count
                val getResponse = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
                    header("Authorization", "Bearer $accessToken")
                    header("apikey", supabaseConfig.supabaseAnonKey)
                    parameter("id", "eq.$videoId")
                    parameter("select", "like_count")
                }
                
                if (getResponse.status.isSuccess()) {
                    val videos: List<Video> = getResponse.body()
                    val currentLikes = videos.firstOrNull()?.likeCount ?: 0
                    val newLikes = maxOf(0, currentLikes + delta)
                    
                    supabaseConfig.httpClient.patch("${supabaseConfig.supabaseUrl}/rest/v1/videos?id=eq.$videoId") {
                        header("Authorization", "Bearer $accessToken")
                        header("apikey", supabaseConfig.supabaseAnonKey)
                        header("Content-Type", "application/json")
                        setBody(mapOf("like_count" to newLikes))
                    }
                }
            }
        } catch (e: Exception) { 
            android.util.Log.e("VideoRepository", "Error updating like count", e)
        }
    }

    suspend fun incrementShareCount(videoId: String, delta: Int): Result<Unit> {
        return try {
            var accessToken = authService.getAccessToken() ?: return Result.failure(Exception("No access token"))

            if (shouldUseUbuntuBackend()) {
                val shareResult = if (delta > 0) {
                    localFallbackApiClient.shareVideo(accessToken, videoId).getOrThrow()
                } else {
                    localFallbackApiClient.unshareVideo(accessToken, videoId).getOrThrow()
                }
                val exactCount = shareResult.shareCount
                if (exactCount != null) {
                    setLocalVideoShareCount(videoId, exactCount)
                } else {
                    updateLocalVideoShareCount(videoId, delta)
                }
                if (delta > 0) {
                    getVideo(videoId).onSuccess { video ->
                        notificationRepository.sendNotification(
                            recipientId = video.userId,
                            type = "share_video",
                            targetId = videoId
                        )
                    }
                }
                return Result.success(Unit)
            }

            val rpcParams = buildJsonObject {
                put("video_id", videoId)
                put("delta", delta)
            }

            var response = supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/rpc/increment_share_count") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                header("Content-Type", "application/json")
                setBody(rpcParams)
            }

            if (response.status.isSuccess()) {
                android.util.Log.d("VideoRepository", "incrementShareCount: SUCCESS for $videoId")
                updateLocalVideoShareCount(videoId, delta)

                // Trigger notification if it's a new share (delta > 0)
                if (delta > 0) {
                    getVideo(videoId).onSuccess { video ->
                        notificationRepository.sendNotification(
                            recipientId = video.userId,
                            type = "share_video",
                            targetId = videoId
                        )
                    }
                }
                Result.success(Unit)
            } else {
                var error = response.bodyAsText()
                android.util.Log.e("VideoRepository", "incrementShareCount: FAILED status=${response.status}, error=$error")
                Result.failure(Exception("Error incrementando compartidos: ${response.status.value}"))
            }
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "incrementShareCount: EXCEPTION", e)
            Result.failure(e)
        }
    }

    suspend fun hasReportedVideo(videoId: String): Result<Boolean> {
        return try {
            val reporterId = authService.getCurrentUserId() ?: return Result.failure(Exception("Inicia sesión para consultar tus reportes."))
            val accessToken = authService.getAccessTokenForAccountAwait(reporterId)
                ?: return Result.failure(Exception("Inicia sesión para consultar tus reportes."))
            var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/video_reports") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                parameter("video_id", "eq.$videoId")
                parameter("reporter_id", "eq.$reporterId")
                parameter("select", "id")
                parameter("limit", "1")
            }
            if (response.status.isSuccess()) {
                val rows = Json.decodeFromString<List<JsonObject>>(response.bodyAsText())
                Result.success(rows.isNotEmpty())
            } else {
                Result.failure(Exception("Failed checking report status: ${response.status}"))
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun submitVideoReport(videoId: String, reason: String, details: String?): Result<Unit> {
        return try {
            val reporterId = authService.getCurrentUserId() ?: return Result.failure(Exception("Inicia sesión para enviar el reporte."))
            val accessToken = authService.getAccessTokenForAccountAwait(reporterId)
                ?: return Result.failure(Exception("Inicia sesión para enviar el reporte."))
            val normalizedReason = reason.trim()
            if (normalizedReason.isBlank()) {
                return Result.failure(Exception("El motivo del reporte es obligatorio"))
            }

            var rpcPayload = buildJsonObject {
                put("p_video_id", JsonPrimitive(videoId))
                put("p_reason", JsonPrimitive(normalizedReason))
                put("p_details", JsonPrimitive(details?.trim().orEmpty()))
            }
            var rpcResponse = supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/rpc/secure_submit_video_report") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                header("Content-Type", "application/json")
                setBody(rpcPayload)
            }

            if (rpcResponse.status.isSuccess()) {
                return Result.success(Unit)
            }

            var rpcError = runCatching { rpcResponse.bodyAsText() }.getOrDefault("")
            if (!isMissingRpcFunction(rpcResponse.status.value, rpcError, "secure_submit_video_report")) {
                if (rpcError.contains("SELF_REPORT_FORBIDDEN", ignoreCase = true)) {
                    return Result.failure(Exception("No puedes reportar tu propio video"))
                }
                if (rpcError.contains("VIDEO_ALREADY_REPORTED", ignoreCase = true) ||
                    rpcError.contains("duplicate key", ignoreCase = true) || rpcError.contains("23505")) {
                    return Result.failure(Exception("Ya reportaste este video"))
                }
                return Result.failure(Exception("Error enviando reporte: ${rpcResponse.status}"))
            }

            // Fallback for projects without RPC deployed yet.
            var video = getVideo(videoId).getOrNull() ?: return Result.failure(Exception("Video no encontrado"))
            if (video.userId == reporterId) return Result.failure(Exception("No puedes reportar tu propio video"))

            val reporter = userRepository.getUserById(reporterId).getOrNull()
            val reporterName = reporter?.displayName ?: reporter?.username ?: "Usuario"
            val owner = userRepository.getUserById(video.userId).getOrNull()
            val ownerName = owner?.displayName ?: owner?.username ?: video.userName
            if (!authService.commitForCurrentAccount(reporterId, accessToken) {})
                throw CancellationException("La cuenta cambió durante el reporte.")
            currentCoroutineContext().ensureActive()

            val insertBody = buildJsonObject {
                put("video_id", JsonPrimitive(videoId))
                put("video_owner_id", JsonPrimitive(video.userId))
                put("video_owner_name", JsonPrimitive(ownerName))
                put("video_title", JsonPrimitive(video.title))
                put("video_thumbnail_url", JsonPrimitive(video.thumbnailUrl))
                put("reporter_id", JsonPrimitive(reporterId))
                put("reporter_name", JsonPrimitive(reporterName))
                put("reason", JsonPrimitive(normalizedReason))
                put("details", JsonPrimitive(details?.trim().orEmpty()))
                put("status", JsonPrimitive("pendiente"))
            }

            val insertResponse = supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/video_reports") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                header("Content-Type", "application/json")
                setBody(insertBody)
            }

            if (insertResponse.status.isSuccess()) {
                Result.success(Unit)
            } else {
                val insertError = runCatching { insertResponse.bodyAsText() }.getOrDefault("")
                if (insertError.contains("duplicate key", ignoreCase = true) || insertError.contains("23505")) {
                    Result.failure(Exception("Ya reportaste este video"))
                } else {
                    Result.failure(Exception("Error enviando reporte: ${insertResponse.status}"))
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getMyVideoReports(): Result<List<VideoReport>> {
        return try {
            var accessToken = authService.getAccessToken() ?: return Result.failure(Exception("No access token"))
            var reporterId = authService.getCurrentUserId() ?: return Result.failure(Exception("No user ID"))
            var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/video_reports") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                parameter("reporter_id", "eq.$reporterId")
                parameter("order", "created_at.desc")
                parameter("select", "*")
            }
            if (response.status.isSuccess()) {
                Result.success(Json.decodeFromString(response.bodyAsText()))
            } else {
                Result.failure(Exception("Error cargando reportes de video: ${response.status}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getAllVideoReports(): Result<List<VideoReport>> {
        return try {
            var accessToken = authService.getAccessToken() ?: return Result.failure(Exception("No access token"))
            var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/video_reports") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                parameter("order", "created_at.desc")
                parameter("select", "*")
            }
            if (response.status.isSuccess()) {
                Result.success(Json.decodeFromString(response.bodyAsText()))
            } else {
                Result.failure(Exception("Error cargando reportes de video: ${response.status}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateVideoReportStatus(
        reportId: String,
        newStatus: String,
        actionNote: String? = null,
        warnSent: Boolean? = null,
        strikeApplied: Boolean? = null
    ): Result<Unit> {
        return try {
            var accessToken = authService.getAccessToken() ?: return Result.failure(Exception("No access token"))
            val normalizedStatus = normalizeVideoReportStatus(newStatus)
            var rpcPayload = buildJsonObject {
                put("p_report_id", JsonPrimitive(reportId))
                put("p_status", JsonPrimitive(normalizedStatus))
                actionNote?.let { put("p_action_note", JsonPrimitive(it)) }
            }

            var rpcResponse = supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/rpc/secure_admin_update_video_report_status") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                header("Content-Type", "application/json")
                setBody(rpcPayload)
            }
            if (rpcResponse.status.isSuccess()) {
                return Result.success(Unit)
            }

            var rpcError = runCatching { rpcResponse.bodyAsText() }.getOrDefault("")
            if (!isMissingRpcFunction(rpcResponse.status.value, rpcError, "secure_admin_update_video_report_status")) {
                return Result.failure(Exception("Error actualizando reporte: ${rpcResponse.status.value}"))
            }

            val candidateStatuses = patchStatusCandidates(normalizedStatus)
            var lastFailure: Exception? = null

            candidateStatuses.forEach { statusCandidate ->
                var payload = buildJsonObject {
                    put("status", JsonPrimitive(statusCandidate))
                    put("reviewed_at", JsonPrimitive(java.time.OffsetDateTime.now().toString()))
                    authService.getCurrentUserId()?.let { put("reviewed_by", JsonPrimitive(it)) }
                    actionNote?.let { put("action_note", JsonPrimitive(it)) }
                    warnSent?.let { put("warn_sent", JsonPrimitive(it)) }
                    strikeApplied?.let { put("strike_applied", JsonPrimitive(it)) }
                }

                var response = supabaseConfig.httpClient.patch("${supabaseConfig.supabaseUrl}/rest/v1/video_reports") {
                    header("Authorization", "Bearer $accessToken")
                    header("apikey", supabaseConfig.supabaseAnonKey)
                    header("Content-Type", "application/json")
                    parameter("id", "eq.$reportId")
                    setBody(payload)
                }

                if (response.status.isSuccess()) {
                    return Result.success(Unit)
                }
                lastFailure = Exception("Error actualizando reporte: ${response.status.value}")
            }

            Result.failure(lastFailure ?: Exception("Error actualizando reporte de video"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendVideoWarning(
        report: VideoReport,
        warningMessage: String = "Tu video fue reportado por incumplir las normas. Revisa y corrige para evitar sanciones."
    ): Result<Unit> {
        return try {
            var accessToken = authService.getAccessToken() ?: return Result.failure(Exception("No access token"))
            var rpcPayload = buildJsonObject {
                put("p_report_id", JsonPrimitive(report.id))
                put("p_message", JsonPrimitive(warningMessage))
            }

            var rpcResponse = supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/rpc/secure_admin_warn_video_owner_from_report") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                header("Content-Type", "application/json")
                setBody(rpcPayload)
            }
            if (rpcResponse.status.isSuccess()) {
                return Result.success(Unit)
            }

            var rpcError = runCatching { rpcResponse.bodyAsText() }.getOrDefault("")
            if (!isMissingRpcFunction(rpcResponse.status.value, rpcError, "secure_admin_warn_video_owner_from_report")) {
                return Result.failure(Exception("No se pudo enviar advertencia (${rpcResponse.status.value})"))
            }

            val primary = notificationRepository.sendNotification(
                recipientId = report.videoOwnerId,
                type = "admin_warning_video",
                targetId = report.videoId,
                content = warningMessage,
                extraData = buildJsonObject {
                    put("report_id", JsonPrimitive(report.id))
                    put("video_id", JsonPrimitive(report.videoId))
                    put("notification_type", JsonPrimitive("admin_warning_video"))
                }
            )
            if (primary.isSuccess) {
                return Result.success(Unit)
            }

            // Compatibility fallback for databases that still restrict notification type checks.
            notificationRepository.sendNotification(
                recipientId = report.videoOwnerId,
                type = "message",
                targetId = report.videoId,
                content = warningMessage,
                extraData = buildJsonObject {
                    put("report_id", JsonPrimitive(report.id))
                    put("video_id", JsonPrimitive(report.videoId))
                    put("notification_type", JsonPrimitive("admin_warning_video"))
                }
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun suspendVideoOwnerAccount(
        report: VideoReport,
        durationValue: Int = 7,
        durationUnit: SuspensionDurationUnit = SuspensionDurationUnit.DAYS,
        reason: String = "Incumplimiento de normas de la comunidad",
        permanent: Boolean = false
    ): Result<String> {
        var normalizedDuration = durationValue.coerceAtLeast(1)
        return setUserSuspension(
            userId = report.videoOwnerId,
            suspend = true,
            durationValue = normalizedDuration,
            durationUnit = durationUnit,
            reason = reason,
            permanent = permanent
        )
    }

    suspend fun enableUserAccount(userId: String): Result<Unit> {
        val result = setUserSuspension(
            userId = userId,
            suspend = false,
            durationValue = 1,
            durationUnit = SuspensionDurationUnit.DAYS,
            reason = null,
            permanent = false
        )
        return if (result.isSuccess) Result.success(Unit) else Result.failure(result.exceptionOrNull() ?: Exception("No se pudo habilitar la cuenta"))
    }

    private suspend fun setUserSuspension(
        userId: String,
        suspend: Boolean,
        durationValue: Int,
        durationUnit: SuspensionDurationUnit,
        reason: String?,
        permanent: Boolean
    ): Result<String> {
        return try {
            var accessToken = authService.getAccessToken() ?: return Result.failure(Exception("No access token"))
            var normalizedDuration = durationValue.coerceAtLeast(1)
            val legacyDays = toLegacyDays(normalizedDuration, durationUnit)
            val extendedRpcPayload = buildJsonObject {
                put("p_user_id", JsonPrimitive(userId))
                put("p_suspend", JsonPrimitive(suspend))
                put("p_days", JsonPrimitive(legacyDays))
                if (reason == null) {
                    put("p_reason", JsonNull)
                } else {
                    put("p_reason", JsonPrimitive(reason))
                }
                put("p_duration_value", JsonPrimitive(normalizedDuration))
                put("p_duration_unit", JsonPrimitive(durationUnit.wireValue))
                put("p_permanent", JsonPrimitive(permanent))
            }

            var rpcResponse = callAdminSuspensionRpc(accessToken, extendedRpcPayload)

            if (rpcResponse.status.isSuccess()) {
                var body = runCatching { rpcResponse.bodyAsText() }.getOrDefault("")
                var until = extractSuspendedUntil(body)
                if (suspend && permanent) return Result.success("PERMANENT")
                return Result.success(until ?: "")
            }

            var rpcError = runCatching { rpcResponse.bodyAsText() }.getOrDefault("")

            // Backward compatibility: old DB function without duration/permanent parameters.
            if (requiresLegacySuspensionRpc(rpcResponse.status.value, rpcError)) {
                val legacyRpcPayload = buildJsonObject {
                    put("p_user_id", JsonPrimitive(userId))
                    put("p_suspend", JsonPrimitive(suspend))
                    put("p_days", JsonPrimitive(legacyDays))
                    if (reason == null) {
                        put("p_reason", JsonNull)
                    } else {
                        put("p_reason", JsonPrimitive(reason))
                    }
                }
                val legacyRpcResponse = callAdminSuspensionRpc(accessToken, legacyRpcPayload)
                if (legacyRpcResponse.status.isSuccess()) {
                    var body = runCatching { legacyRpcResponse.bodyAsText() }.getOrDefault("")
                    var until = extractSuspendedUntil(body)
                    if (suspend && permanent) return Result.success("PERMANENT")
                    return Result.success(until ?: "")
                }
                rpcError = runCatching { legacyRpcResponse.bodyAsText() }.getOrDefault(rpcError)
            }

            val missingSuspensionCountColumn =
                rpcError.contains("suspension_count", ignoreCase = true) &&
                    rpcError.contains("does not exist", ignoreCase = true)
            if (!isMissingRpcFunction(rpcResponse.status.value, rpcError, "secure_admin_set_user_suspension")) {
                android.util.Log.w(
                    "VideoRepository",
                    "secure_admin_set_user_suspension failed (${rpcResponse.status.value}), using fallback patch. body=$rpcError"
                )
            }

            val fallbackPayload = buildJsonObject {
                put("is_suspended", JsonPrimitive(suspend))
                if (suspend) {
                    var until = calculateSuspensionEndIso(
                        durationValue = normalizedDuration,
                        durationUnit = durationUnit,
                        permanent = permanent
                    )
                    if (until == null) {
                        put("suspended_until", JsonNull)
                        put("suspension_end_date", JsonNull)
                    } else {
                        put("suspended_until", JsonPrimitive(until))
                        put("suspension_end_date", JsonPrimitive(until))
                    }
                    put("suspension_reason", JsonPrimitive(reason ?: "Moderación administrativa"))
                } else {
                    put("suspended_until", JsonNull)
                    put("suspension_end_date", JsonNull)
                    put("suspension_reason", JsonNull)
                }
            }
            var fallbackResponse = supabaseConfig.httpClient.patch("${supabaseConfig.supabaseUrl}/rest/v1/profiles") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                header("Content-Type", "application/json")
                parameter("id", "eq.$userId")
                setBody(fallbackPayload)
            }
            if (fallbackResponse.status.isSuccess()) {
                var until = fallbackPayload["suspended_until"]?.jsonPrimitive?.contentOrNull
                notifyUserSuspensionStatus(
                    userId = userId,
                    suspended = suspend,
                    suspendedUntil = until,
                    reason = reason,
                    permanent = permanent
                )
                if (suspend && permanent) {
                    Result.success("PERMANENT")
                } else {
                    Result.success(until ?: "")
                }
            } else {
                val fallbackError = runCatching { fallbackResponse.bodyAsText() }.getOrDefault("")
                Result.failure(
                    Exception(
                        when {
                            missingSuspensionCountColumn ->
                                "Falta migración en Supabase: ejecuta el hotfix de suspensión (profiles.suspension_count)."
                            suspend -> "No se pudo suspender la cuenta (${fallbackResponse.status.value})."
                            else -> "No se pudo habilitar la cuenta (${fallbackResponse.status.value})."
                        } + if (fallbackError.isNotBlank()) " $fallbackError" else ""
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun callAdminSuspensionRpc(
        accessToken: String,
        payload: JsonObject
    ): HttpResponse {
        return supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/rpc/secure_admin_set_user_suspension") {
            header("Authorization", "Bearer $accessToken")
            header("apikey", supabaseConfig.supabaseAnonKey)
            header("Content-Type", "application/json")
            setBody(payload)
        }
    }

    private fun requiresLegacySuspensionRpc(statusCode: Int, body: String): Boolean {
        if (statusCode != 400 && statusCode != 404) return false
        var lower = body.lowercase()
        return lower.contains("p_duration_value") ||
            lower.contains("p_duration_unit") ||
            lower.contains("p_permanent") ||
            lower.contains("function secure_admin_set_user_suspension") ||
            lower.contains("could not find the function")
    }

    private fun toLegacyDays(
        durationValue: Int,
        durationUnit: SuspensionDurationUnit
    ): Int {
        return when (durationUnit) {
            SuspensionDurationUnit.SECONDS -> 1
            SuspensionDurationUnit.MINUTES -> 1
            SuspensionDurationUnit.HOURS -> ((durationValue + 23) / 24).coerceAtLeast(1)
            SuspensionDurationUnit.DAYS -> durationValue.coerceAtLeast(1)
            SuspensionDurationUnit.YEARS -> {
                val days = durationValue.toLong() * 365L
                days.coerceAtLeast(1L).coerceAtMost(36500L).toInt()
            }
        }
    }

    private fun calculateSuspensionEndIso(
        durationValue: Int,
        durationUnit: SuspensionDurationUnit,
        permanent: Boolean
    ): String? {
        if (permanent) return null
        val now = java.time.OffsetDateTime.now()
        val end = when (durationUnit) {
            SuspensionDurationUnit.SECONDS -> now.plusSeconds(durationValue.toLong())
            SuspensionDurationUnit.MINUTES -> now.plusMinutes(durationValue.toLong())
            SuspensionDurationUnit.HOURS -> now.plusHours(durationValue.toLong())
            SuspensionDurationUnit.DAYS -> now.plusDays(durationValue.toLong())
            SuspensionDurationUnit.YEARS -> now.plusYears(durationValue.toLong())
        }
        return end.toString()
    }

    suspend fun deleteVideoFromReport(
        report: VideoReport,
        actionNote: String = "Video eliminado por moderación"
    ): Result<Unit> {
        return try {
            var accessToken = authService.getAccessToken() ?: return Result.failure(Exception("No access token"))
            var rpcPayload = buildJsonObject {
                put("p_report_id", JsonPrimitive(report.id))
                put("p_action_note", JsonPrimitive(actionNote))
            }

            var rpcResponse = supabaseConfig.httpClient.post("${supabaseConfig.supabaseUrl}/rest/v1/rpc/secure_admin_delete_reported_video") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                header("Content-Type", "application/json")
                setBody(rpcPayload)
            }
            if (rpcResponse.status.isSuccess()) {
                runCatching { videoCommentDao.deleteCommentsByVideo(report.videoId) }
                return Result.success(Unit)
            }

            var rpcError = runCatching { rpcResponse.bodyAsText() }.getOrDefault("")
            if (!isMissingRpcFunction(rpcResponse.status.value, rpcError, "secure_admin_delete_reported_video")) {
                return Result.failure(Exception("No se pudo eliminar el video (${rpcResponse.status.value})"))
            }

            val fallback = deleteVideo(report.videoId)
            if (fallback.isSuccess) {
                runCatching { videoCommentDao.deleteCommentsByVideo(report.videoId) }
            }
            fallback
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun isMissingRpcFunction(statusCode: Int, body: String, functionName: String): Boolean {
        if (statusCode != 400 && statusCode != 404) return false
        var lower = body.lowercase()
        return lower.contains(functionName.lowercase()) &&
            (lower.contains("could not find") || lower.contains("does not exist"))
    }

    private fun extractSuspendedUntil(body: String): String? {
        if (body.isBlank()) return null
        return runCatching {
            var element = Json.parseToJsonElement(body)
            when (element) {
                is JsonArray -> {
                    val obj = element.firstOrNull()?.jsonObject
                    obj?.get("suspension_end_date")?.jsonPrimitive?.contentOrNull
                        ?: obj?.get("suspended_until")?.jsonPrimitive?.contentOrNull
                }
                is JsonObject -> {
                    element["suspension_end_date"]?.jsonPrimitive?.contentOrNull
                        ?: element["suspended_until"]?.jsonPrimitive?.contentOrNull
                }
                else -> null
            }
        }.getOrNull()
    }

    private fun normalizeVideoReportStatus(rawStatus: String): String {
        val normalized = rawStatus.trim().lowercase()
            .replace(" ", "_")
            .replace("ó", "o")
            .replace("í", "i")
        return when (normalized) {
            "pendiente" -> "pendiente"
            "en_revision", "en_proceso", "revisado" -> "en_revision"
            "finalizado" -> "finalizado"
            "eliminado" -> "eliminado"
            "advertido" -> "advertido"
            "rechazado" -> "rechazado"
            else -> normalized
        }
    }

    private fun patchStatusCandidates(normalizedStatus: String): List<String> {
        return when (normalizedStatus) {
            "en_revision" -> listOf("en_revision", "en_proceso", "revisado")
            "finalizado" -> listOf("finalizado", "revisado")
            else -> listOf(normalizedStatus)
        }
    }

    private suspend fun notifyUserSuspensionStatus(
        userId: String,
        suspended: Boolean,
        suspendedUntil: String?,
        reason: String?,
        permanent: Boolean
    ) {
        var content = if (suspended) {
            val cleanReason = reason?.trim().takeUnless { it.isNullOrBlank() }
            val untilText = suspendedUntil?.replace("T", " ")?.take(16)
            if (permanent) {
                if (cleanReason.isNullOrBlank()) {
                    "Tu cuenta fue suspendida permanentemente por el equipo de moderación."
                } else {
                    "Tu cuenta fue suspendida permanentemente. Motivo: $cleanReason."
                }
            } else if (untilText.isNullOrBlank()) {
                if (cleanReason.isNullOrBlank()) {
                    "Tu cuenta fue suspendida temporalmente por el equipo de moderación."
                } else {
                    "Tu cuenta fue suspendida temporalmente. Motivo: $cleanReason."
                }
            } else {
                if (cleanReason.isNullOrBlank()) {
                    "Tu cuenta fue suspendida hasta $untilText por el equipo de moderación."
                } else {
                    "Tu cuenta fue suspendida hasta $untilText. Motivo: $cleanReason."
                }
            }
        } else {
            "Tu cuenta ha sido habilitada nuevamente."
        }
        runCatching {
            notificationRepository.sendNotification(
                recipientId = userId,
                type = "message",
                content = content,
                extraData = buildJsonObject {
                    put("notification_type", JsonPrimitive(if (suspended) "account_suspended" else "account_enabled"))
                    suspendedUntil?.let { put("suspended_until", JsonPrimitive(it)) }
                    reason?.takeIf { it.isNotBlank() }?.let { put("suspension_reason", JsonPrimitive(it)) }
                    put("permanent", JsonPrimitive(permanent))
                }
            )
        }
    }


    suspend fun deleteVideo(videoId: String): Result<Unit> {
        return try {
            val accessToken = authService.getAccessTokenAwait() ?: return Result.failure(Exception("No access token"))

            if (shouldUseUbuntuBackend()) {
                val result = localFallbackApiClient.deleteVideo(accessToken, videoId)
                if (result.isSuccess) {
                    updateCacheAfterVideoWrite {
                        videoCommentDao.deleteCommentsByVideo(videoId)
                        val cleanVideoId = canonicalVideoId(videoId)
                        if (cleanVideoId.isNotBlank()) {
                            videoStatsDao.deleteStatsAliases(cleanVideoId)
                            videoStatsDao.insertStats(VideoStatsEntity(cleanVideoId))
                        }
                    }
                }
                return result
            }
            
            var response = supabaseConfig.httpClient.delete("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                parameter("id", "eq.$videoId")
            }
            
            if (response.status.isSuccess()) {
                 Result.success(Unit)
            } else {
                 Result.failure(Exception("Failed to delete video: ${response.status}"))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun updateCacheAfterVideoWrite(update: suspend () -> Unit) {
        try {
            update()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("VideoRepository", "No se pudo actualizar la caché tras confirmar el cambio de video", error)
        }
    }

    suspend fun updateVideo(
        videoId: String,
        title: String,
        description: String,
        isPublic: Boolean,
        allowClipSharing: Boolean,
    ): Result<Unit> {
        return try {
            val accessToken = authService.getAccessTokenAwait()
                ?: return Result.failure(Exception("No access token"))
            val cleanTitle = title.trim()
            val cleanDescription = description.trim()
            if (cleanTitle.isEmpty() || cleanTitle.length > 120 || cleanDescription.length > 1_000) {
                return Result.failure(IllegalArgumentException("Revisa el título y la descripción."))
            }
            if (shouldUseUbuntuBackend()) {
                return localFallbackApiClient.updateVideo(accessToken, videoId, cleanTitle,
                    cleanDescription, isPublic, allowClipSharing)
            }
            val response = supabaseConfig.httpClient.patch("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
                 header("Authorization", "Bearer $accessToken")
                 header("apikey", supabaseConfig.supabaseAnonKey)
                 header("Content-Type", "application/json")
                 header("Prefer", "return=representation")
                 parameter("id", "eq.$videoId")
                 parameter("user_id", "eq.${authService.getCurrentUserId().orEmpty()}")
                 setBody(VideoUpdateRequest(cleanTitle, cleanDescription, isPublic, allowClipSharing))
            }
            if (response.status.isSuccess() && response.bodyAsText().contains(videoId, ignoreCase = true)) {
                Result.success(Unit)
            } else {
                Result.failure(Exception("Failed to update video: ${response.status}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun updateLocalVideoStats(videoId: String, views: Int, likes: Int, comments: Int, shares: Int) {
        val (cleanVideoId, current) = currentCanonicalVideoStats(videoId) ?: return
        videoStatsDao.insertStats(current.copy(
            videoId = cleanVideoId,
            viewCount = maxOf(current.viewCount, views),
            likeCount = likes,
            commentCount = comments.coerceAtLeast(0),
            shareCount = shares.coerceAtLeast(0),
            lastUpdated = System.currentTimeMillis()
        ))
    }

    private suspend fun updateLocalVideoCommentCount(videoId: String, delta: Int) {
        try {
            val (cleanVideoId, currentStats) = currentCanonicalVideoStats(videoId) ?: return
            val newCount = (currentStats.commentCount + delta).coerceAtLeast(0)
            videoStatsDao.insertStats(
                currentStats.copy(
                    videoId = cleanVideoId,
                    commentCount = newCount,
                    lastUpdated = System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error updating local comment count", e)
        }
    }

    private suspend fun setLocalVideoCommentCount(videoId: String, count: Int) {
        try {
            val (cleanVideoId, currentStats) = currentCanonicalVideoStats(videoId) ?: return
            videoStatsDao.insertStats(
                currentStats.copy(
                    videoId = cleanVideoId,
                    commentCount = count.coerceAtLeast(0),
                    lastUpdated = System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error setting local comment count", e)
        }
    }

    private suspend fun updateLocalVideoViewCount(videoId: String, delta: Int) {
        try {
            val (cleanVideoId, currentStats) = currentCanonicalVideoStats(videoId) ?: return
            val newCount = (currentStats.viewCount + delta).coerceAtLeast(0)
            videoStatsDao.insertStats(
                currentStats.copy(
                    videoId = cleanVideoId,
                    viewCount = newCount,
                    lastUpdated = System.currentTimeMillis()
                )
            )
            android.util.Log.d("VideoRepository", "Local view count updated to $newCount for $videoId")
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error updating local view count", e)
        }
    }

    private suspend fun setLocalVideoViewCount(videoId: String, count: Int) {
        try {
            val (cleanVideoId, currentStats) = currentCanonicalVideoStats(videoId) ?: return
            videoStatsDao.insertStats(
                currentStats.copy(
                    videoId = cleanVideoId,
                    viewCount = maxOf(currentStats.viewCount, count.coerceAtLeast(0)),
                    lastUpdated = System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error setting local view count", e)
        }
    }

    private suspend fun updateLocalVideoShareCount(videoId: String, delta: Int) {
        try {
            val (cleanVideoId, currentStats) = currentCanonicalVideoStats(videoId) ?: return
            val newCount = (currentStats.shareCount + delta).coerceAtLeast(0)
            videoStatsDao.insertStats(
                currentStats.copy(
                    videoId = cleanVideoId,
                    shareCount = newCount,
                    lastUpdated = System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error updating local share count", e)
        }
    }

    private suspend fun setLocalVideoShareCount(videoId: String, count: Int) {
        try {
            val (cleanVideoId, currentStats) = currentCanonicalVideoStats(videoId) ?: return
            videoStatsDao.insertStats(
                currentStats.copy(
                    videoId = cleanVideoId,
                    shareCount = count.coerceAtLeast(0),
                    lastUpdated = System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error setting local share count", e)
        }
    }

    private suspend fun notifyMentionsForVideoComment(
        videoId: String,
        commentId: String,
        parentId: String?,
        commentContent: String,
        actorId: String,
        alreadyNotifiedUserIds: Set<String>
    ) {
        val mentionUsernames = extractMentionUsernames(commentContent)
        if (mentionUsernames.isEmpty()) return

        val mentionUsers = resolveMentionUsers(mentionUsernames)
        if (mentionUsers.isEmpty()) return

        mentionUsers
            .asSequence()
            .filter { it.id.isNotBlank() && it.id != actorId }
            .filterNot { alreadyNotifiedUserIds.contains(it.id) }
            .forEach { mentionedUser ->
                val blocked = userRepository.isBlocked(mentionedUser.id).getOrElse { false }
                if (blocked) return@forEach

                notificationRepository.sendNotification(
                    recipientId = mentionedUser.id,
                    type = "mention_video",
                    targetId = videoId,
                    content = commentContent.take(160),
                    extraData = buildJsonObject {
                        put("comment_id", JsonPrimitive(commentId))
                        if (parentId != null) put("parent_id", JsonPrimitive(parentId))
                    }
                )
            }
    }

    private suspend fun resolveMentionUsers(mentionUsernames: Set<String>): List<conectate.com.data.model.User> {
        val resolved = mutableListOf<conectate.com.data.model.User>()
        mentionUsernames.take(8).forEach { username ->
            userRepository.resolvePublicMention(username)?.let(resolved::add)
        }
        return resolved.distinctBy { it.id }
    }

    private suspend fun resolveVideoCommentOwnerId(commentId: String): String? {
        val cleanId = commentId.trim()
        if (cleanId.isBlank()) return null

        val local = runCatching { videoCommentDao.getCommentById(cleanId) }.getOrNull()
        if (local != null) {
            return local.userId.trim().ifBlank { null }
        }

        var token = authService.getAccessToken() ?: return null
        return runCatching {
            var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/video_comments") {
                header("Authorization", "Bearer $token")
                header("apikey", supabaseConfig.supabaseAnonKey)
                parameter("id", "eq.$cleanId")
                parameter("select", "user_id")
                parameter("limit", "1")
            }
            if (!response.status.isSuccess()) return@runCatching null
            val jsonArray = Json.parseToJsonElement(response.bodyAsText()) as? JsonArray ?: return@runCatching null
            jsonArray.firstOrNull()
                ?.jsonObject
                ?.get("user_id")
                ?.jsonPrimitive
                ?.contentOrNull
                ?.trim()
                ?.ifBlank { null }
        }.getOrNull()
    }

    private fun extractMentionUsernames(content: String): Set<String> {
        val mentionRegex = conectate.com.data.model.publicMentionPattern
        return mentionRegex.findAll(content)
            .map { it.groupValues[1].trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()
    }

    private fun sanitizeDownloadFilePart(value: String): String {
        return value
            .trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .ifBlank { "usuario" }
    }

    fun getUserVideos(userId: String): Flow<List<Video>> = flow {
        var cleanUserId = userId.trim().lowercase()
        if (cleanUserId.isBlank()) {
            emit(emptyList<Video>())
            return@flow
        }

        try {
            if (shouldUseUbuntuBackend()) {
                val token = authService.getAccessToken()
                if (token.isNullOrBlank()) {
                    emit(emptyList<Video>())
                    return@flow
                }
                val videos = localFallbackApiClient.loadVideos(
                    accessToken = token,
                    limit = 100,
                    offset = 0,
                    userId = cleanUserId
                ).getOrThrow()
                val normalized = videos.map { it.normalizedStorageUrls() }
                normalized.forEach { video ->
                    updateLocalVideoStats(
                        video.id,
                        video.views,
                        video.likeCount,
                        video.commentCount,
                        video.shareCount
                    )
                }
                emit(normalized.map { mergeWithLocalVideoStats(it) })
                return@flow
            }

            var currentUserId = authService.getCurrentUserId()?.trim()?.lowercase()
            val canViewPrivate = currentUserId == cleanUserId

            var response = supabaseConfig.client.from("videos").select {
                filter {
                    eq("user_id", cleanUserId)
                    if (!canViewPrivate) {
                        eq("is_public", true)
                    }
                }
                order("created_at", Order.DESCENDING)
            }

            val videos: List<Video> = response.decodeList<Video>().map { it.normalizedStorageUrls() }
            emit(videos)
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error loading user videos for $cleanUserId", e)
            emit(emptyList<Video>())
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Loads a bounded page of videos owned by one profile. The profile feed uses
     * this instead of fetching an unbounded catalog so paging remains predictable
     * on accounts with a large video history.
     */
    suspend fun getUserVideosPage(
        userId: String,
        offset: Int,
        limit: Int
    ): Result<List<Video>> = withContext(Dispatchers.IO) {
        val cleanUserId = userId.trim().lowercase()
        if (cleanUserId.isBlank()) {
            return@withContext Result.success(emptyList())
        }

        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, 100)

        try {
            val accessToken = authService.getAccessTokenAwait()
                ?: return@withContext Result.failure(
                    IllegalStateException("Debes iniciar sesión para cargar los videos del perfil")
                )
            val rawVideos = if (shouldUseUbuntuBackend()) {
                localFallbackApiClient.loadVideos(
                    accessToken = accessToken,
                    limit = safeLimit,
                    offset = safeOffset,
                    userId = cleanUserId
                ).getOrThrow()
            } else {
                val currentUserId = authService.getCurrentUserId()?.trim()?.lowercase()
                val response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
                    header("apikey", supabaseConfig.supabaseAnonKey)
                    header("Authorization", "Bearer $accessToken")
                    parameter("select", "*")
                    parameter("user_id", "eq.$cleanUserId")
                    if (currentUserId != cleanUserId) {
                        parameter("is_public", "eq.true")
                    }
                    parameter("order", "created_at.desc")
                    parameter("limit", safeLimit)
                    parameter("offset", safeOffset)
                }

                if (!response.status.isSuccess()) {
                    throw IllegalStateException("No se pudo cargar la página de videos del perfil")
                }
                response.body<List<Video>>()
            }

            val videos = rawVideos.map { it.normalizedStorageUrls() }
            videos.forEach { video ->
                updateLocalVideoStats(
                    video.id,
                    video.views,
                    video.likeCount,
                    video.commentCount,
                    video.shareCount
                )
            }
            Result.success(videos.map { mergeWithLocalVideoStats(it) })
        } catch (error: Exception) {
            android.util.Log.e("VideoRepository", "No se pudo cargar una página del perfil", error)
            Result.failure(error)
        }
    }

    private suspend fun <T> libraryCall(
        lease: conectate.com.data.supabase.AuthSessionLease,
        action: suspend (String) -> Result<T>,
    ): Result<T> = accountScopedCall(lease, authService::getAccessTokenForAccountAwait) { _, token ->
        if (!shouldUseUbuntuBackend()) Result.failure(IllegalStateException("La biblioteca requiere el servidor Novvin."))
        else action(token)
    }

    suspend fun getVideoWatchLater(cursor: String = "", sort: String = "newest"): Result<VideoWatchLaterPage> =
        getVideoWatchLater(authService.captureAccountLease(), cursor, sort)

    internal suspend fun getVideoWatchLater(lease: conectate.com.data.supabase.AuthSessionLease,
        cursor: String = "", sort: String = "newest"): Result<VideoWatchLaterPage> = libraryCall(lease) {
        localFallbackApiClient.getVideoWatchLater(it, cursor, sort)
    }

    suspend fun setVideoWatchLater(videoId: String, saved: Boolean): Result<Unit> =
        setVideoWatchLater(authService.captureAccountLease(), videoId, saved)

    internal suspend fun setVideoWatchLater(lease: conectate.com.data.supabase.AuthSessionLease,
        videoId: String, saved: Boolean): Result<Unit> = libraryCall(lease) {
        localFallbackApiClient.setVideoWatchLater(it, videoId, saved)
    }

    suspend fun getVideoHistory(cursor: String = ""): Result<VideoHistoryPage> =
        getVideoHistory(authService.captureAccountLease(), cursor)

    internal suspend fun getVideoHistory(lease: conectate.com.data.supabase.AuthSessionLease,
        cursor: String = ""): Result<VideoHistoryPage> = libraryCall(lease) {
        localFallbackApiClient.getVideoHistory(it, cursor)
    }

    suspend fun recordVideoHistory(videoId: String, positionMs: Long, durationMs: Long): Result<Unit> =
        recordVideoHistory(authService.captureAccountLease(), videoId, positionMs, durationMs)

    internal suspend fun recordVideoHistory(lease: conectate.com.data.supabase.AuthSessionLease,
        videoId: String, positionMs: Long, durationMs: Long): Result<Unit> = libraryCall(lease) {
        localFallbackApiClient.recordVideoHistory(it, videoId, positionMs, durationMs)
    }

    suspend fun deleteVideoHistory(videoId: String? = null): Result<Unit> =
        deleteVideoHistory(authService.captureAccountLease(), videoId)

    internal suspend fun deleteVideoHistory(lease: conectate.com.data.supabase.AuthSessionLease,
        videoId: String? = null): Result<Unit> = libraryCall(lease) {
        localFallbackApiClient.deleteVideoHistory(it, videoId)
    }

    suspend fun getVideoCollections(): Result<VideoCollectionCatalog> = getVideoCollections(authService.captureAccountLease())

    internal suspend fun getVideoCollections(lease: conectate.com.data.supabase.AuthSessionLease): Result<VideoCollectionCatalog> = libraryCall(lease) {
        localFallbackApiClient.getVideoCollections(it)
    }

    suspend fun saveVideoCollection(name: String, collectionId: String? = null): Result<VideoCollection> =
        saveVideoCollection(authService.captureAccountLease(), name, collectionId)

    internal suspend fun saveVideoCollection(lease: conectate.com.data.supabase.AuthSessionLease,
        name: String, collectionId: String? = null): Result<VideoCollection> = libraryCall(lease) {
        localFallbackApiClient.saveVideoCollection(it, name, collectionId)
    }

    suspend fun deleteVideoCollection(collectionId: String): Result<Unit> =
        deleteVideoCollection(authService.captureAccountLease(), collectionId)

    internal suspend fun deleteVideoCollection(lease: conectate.com.data.supabase.AuthSessionLease,
        collectionId: String): Result<Unit> = libraryCall(lease) {
        localFallbackApiClient.deleteVideoCollection(it, collectionId)
    }

    suspend fun getVideoCollectionItems(collectionId: String, search: String = "", offset: Int = 0): Result<VideoCollectionPage> =
        getVideoCollectionItems(authService.captureAccountLease(), collectionId, search, offset)

    internal suspend fun getVideoCollectionItems(lease: conectate.com.data.supabase.AuthSessionLease,
        collectionId: String, search: String = "", offset: Int = 0): Result<VideoCollectionPage> = libraryCall(lease) {
        localFallbackApiClient.getVideoCollectionItems(it, collectionId, search, offset)
    }

    suspend fun setVideoCollectionItem(collectionId: String, videoId: String, add: Boolean): Result<Unit> =
        setVideoCollectionItem(authService.captureAccountLease(), collectionId, videoId, add)

    internal suspend fun setVideoCollectionItem(lease: conectate.com.data.supabase.AuthSessionLease,
        collectionId: String, videoId: String, add: Boolean): Result<Unit> = libraryCall(lease) {
        localFallbackApiClient.setVideoCollectionItem(it, collectionId, videoId, add)
    }

    suspend fun moveVideoCollectionItem(collectionId: String, videoId: String, direction: String): Result<Unit> =
        moveVideoCollectionItem(authService.captureAccountLease(), collectionId, videoId, direction)

    internal suspend fun moveVideoCollectionItem(lease: conectate.com.data.supabase.AuthSessionLease,
        collectionId: String, videoId: String, direction: String): Result<Unit> = libraryCall(lease) {
        localFallbackApiClient.moveVideoCollectionItem(it, collectionId, videoId, direction)
    }

    suspend fun getVideosBySound(soundId: String): Result<List<Video>> = withContext(Dispatchers.IO) {
        val cleanSoundId = soundId.trim().lowercase().takeIf { it.isNotBlank() }
            ?: return@withContext Result.failure(IllegalArgumentException("Sound id is blank"))
        try {
            val token = authService.getAccessTokenAwait()
                ?: return@withContext Result.failure(Exception("No access token available"))
            if (shouldUseUbuntuBackend()) {
                return@withContext localFallbackApiClient.loadVideos(
                    accessToken = token,
                    limit = 100,
                    offset = 0,
                    soundId = cleanSoundId,
                ).map { videos -> videos.map { it.normalizedStorageUrls() } }
            }
            val response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
                header("Authorization", "Bearer $token")
                header("apikey", supabaseConfig.supabaseAnonKey)
                parameter("sound_id", "eq.$cleanSoundId")
                parameter("is_public", "eq.true")
                parameter("order", "created_at.desc")
                parameter("limit", "100")
                parameter("select", "*")
            }
            if (!response.status.isSuccess()) {
                return@withContext Result.failure(Exception("Failed to load sound videos: ${response.status}"))
            }
            Result.success(response.body<List<Video>>().map { it.normalizedStorageUrls() })
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    fun getSharedVideos(userId: String): Flow<List<Video>> = flow {
        var cleanUserId = userId.trim().lowercase()
        if (cleanUserId.isBlank()) {
            emit(emptyList<Video>())
            return@flow
        }

        var token = authService.getAccessToken()
        if (token.isNullOrBlank()) {
            emit(emptyList<Video>())
            return@flow
        }

        try {
            if (shouldUseUbuntuBackend()) {
                val videos = localFallbackApiClient.loadVideos(
                    accessToken = token,
                    limit = 100,
                    offset = 0,
                    sharedBy = cleanUserId
                ).getOrThrow()
                val normalized = videos.map {
                    it.copy(sharedByMe = cleanUserId == authService.getCurrentUserId()?.trim()?.lowercase())
                        .normalizedStorageUrls()
                }
                normalized.forEach { video ->
                    updateLocalVideoStats(
                        video.id,
                        video.views,
                        video.likeCount,
                        video.commentCount,
                        video.shareCount
                    )
                }
                emit(normalized.map { mergeWithLocalVideoStats(it) })
                return@flow
            }

            var sharedIds = getUserSharedContentIds(cleanUserId, "video", token)
            if (sharedIds.isEmpty()) {
                emit(emptyList<Video>())
                return@flow
            }

            var response = supabaseConfig.client.from("videos").select {
                filter {
                    isIn("id", sharedIds.toList())
                    eq("is_public", true)
                }
                order("created_at", Order.DESCENDING)
            }

            val videos: List<Video> = response.decodeList()
            emit(videos.map {
                it.copy(sharedByMe = cleanUserId == authService.getCurrentUserId()?.trim()?.lowercase())
                    .normalizedStorageUrls()
            })
        } catch (e: Exception) {
            android.util.Log.e("VideoRepository", "Error loading shared videos for $cleanUserId", e)
            emit(emptyList<Video>())
        }
    }.flowOn(Dispatchers.IO)

    suspend fun hasPublicVideos(): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/videos") {
                header("apikey", supabaseConfig.supabaseAnonKey)
                authService.getAccessToken()?.let { header("Authorization", "Bearer $it") }
                parameter("select", "id")
                parameter("is_public", "eq.true")
                parameter("limit", "1")
            }

            if (!response.status.isSuccess()) {
                return@withContext Result.failure(Exception("Failed to check public videos: ${response.status}"))
            }

            val rows: List<JsonObject> = response.body()
            Result.success(rows.isNotEmpty())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun getFavoriteVideos(userId: String): Flow<List<Video>> = flow {
        val cleanUserId = userId.trim().lowercase()
        if (cleanUserId.isBlank()) {
            emit(emptyList())
            return@flow
        }

        if (!shouldUseUbuntuBackend()) {
            emit(emptyList())
            return@flow
        }

        val token = authService.getAccessToken()
        if (token.isNullOrBlank()) {
            emit(emptyList())
            return@flow
        }

        emit(
            localFallbackApiClient.loadVideos(
                accessToken = token,
                limit = 100,
                offset = 0,
                favoritedBy = cleanUserId
            ).getOrThrow().map { it.normalizedStorageUrls() }
        )
    }

    private fun Video.normalizedStorageUrls(): Video = copy(
        userProfileImage = UbuntuStorageUrl.rewrite(userProfileImage).orEmpty(),
        videoUrl = UbuntuStorageUrl.rewrite(videoUrl).orEmpty(),
        thumbnailUrl = UbuntuStorageUrl.rewrite(thumbnailUrl).orEmpty(),
        soundUrl = UbuntuStorageUrl.rewrite(soundUrl)
    )

    private fun VideoComment.normalizedStorageUrls(): VideoComment = copy(
        userProfileImage = UbuntuStorageUrl.rewrite(userProfileImage),
        mediaUrl = UbuntuStorageUrl.rewrite(mediaUrl),
        profiles = profiles?.copy(avatarUrl = UbuntuStorageUrl.rewrite(profiles.avatarUrl))
    )

    private suspend fun getUserLikedVideoIds(accessToken: String, userId: String): Set<String> {
        if (accessToken.isBlank() || userId.isBlank()) return emptySet()

        return try {
            var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/video_likes") {
                header("Authorization", "Bearer $accessToken")
                header("apikey", supabaseConfig.supabaseAnonKey)
                parameter("user_id", "eq.${userId.trim().lowercase()}")
                parameter("select", "video_id")
            }

            if (!response.status.isSuccess()) {
                emptySet()
            } else {
                val data: List<JsonObject> = response.body()
                data.mapNotNull { it["video_id"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase() }
                    .filter { it.isNotBlank() }
                    .toSet()
            }
        } catch (_: Exception) {
            emptySet()
        }
    }

    private suspend fun getUserSharedContentIds(
        userId: String,
        contentType: String,
        accessToken: String? = authService.getAccessToken()
    ): Set<String> {
        var cleanUserId = userId.trim().lowercase()
        var token = accessToken?.trim().orEmpty()
        if (cleanUserId.isBlank() || token.isBlank()) return emptySet()

        return try {
            var response = supabaseConfig.httpClient.get("${supabaseConfig.supabaseUrl}/rest/v1/shares") {
                header("Authorization", "Bearer $token")
                header("apikey", supabaseConfig.supabaseAnonKey)
                parameter("user_id", "eq.$cleanUserId")
                parameter("select", "post_id,video_id")
            }

            if (!response.status.isSuccess()) {
                emptySet()
            } else {
                val data: List<JsonObject> = response.body()
                data.mapNotNull { row ->
                    if (contentType == "post") {
                        row["post_id"]?.jsonPrimitive?.contentOrNull
                    } else {
                        row["video_id"]?.jsonPrimitive?.contentOrNull
                    }?.trim()?.lowercase()
                }.filter { it.isNotBlank() }.toSet()
            }
        } catch (_: Exception) {
            emptySet()
        }
    }
}

internal class VideoViewSessionRegistry {
    private data class Key(val accountId: String, val videoId: String)

    private val lock = Any()
    private val recorded = mutableSetOf<Key>()
    private val inFlight = mutableSetOf<Key>()

    fun tryStart(accountId: String, videoId: String): Boolean = synchronized(lock) {
        val key = Key(accountId.canonicalSessionPart(), videoId.canonicalSessionPart())
        if (key in recorded || key in inFlight) {
            false
        } else {
            inFlight += key
            true
        }
    }

    fun finish(accountId: String, videoId: String, succeeded: Boolean) = synchronized(lock) {
        val key = Key(accountId.canonicalSessionPart(), videoId.canonicalSessionPart())
        inFlight -= key
        if (succeeded) recorded += key
    }

    private fun String.canonicalSessionPart(): String = trim().lowercase()

    companion object {
        const val ANONYMOUS_ACCOUNT = "anonymous"
    }
}
