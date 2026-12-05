package conectate.com.data.repository

import android.util.Log
import conectate.com.core.observability.AppMetrics
import conectate.com.data.local.dao.HashtagDao
import conectate.com.data.local.entity.HashtagEntity
import conectate.com.data.local.entity.PostHashtagEntity
import conectate.com.data.local.entity.VideoHashtagEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

// Letters of any script with their accents: "#[a-zA-Z0-9_]+" cut "#fútbol" to "#f" and
// stored "#canción" as "canci", which is wrong for a Spanish-speaking community.
private val HASHTAG_PATTERN = Regex("#[\\p{L}\\p{M}\\p{N}_]+")

/** Composed (NFC) and lower-cased so "Canción", "canción" and a decomposed "canción" are one tag. */
internal fun normalizeHashtagName(raw: String?): String =
    Normalizer.normalize(raw?.trim()?.removePrefix("#").orEmpty(), Normalizer.Form.NFC)
        .lowercase(Locale.ROOT)
        .filter { it.isLetterOrDigit() || it == '_' }

internal fun extractHashtagNames(text: String, max: Int): List<String> {
    if (text.isBlank()) return emptyList()
    return HASHTAG_PATTERN.findAll(text)
        .map { normalizeHashtagName(it.value) }
        .filter { it.length in 2..50 }
        .distinct()
        .take(max.coerceAtLeast(0))
        .toList()
}

@Singleton
class HashtagRepository @Inject constructor(
    private val hashtagDao: HashtagDao,
    private val appMetrics: AppMetrics
) {
    companion object {
        private const val TAG = "HashtagRepository"
        private const val MAX_HASHTAGS_PER_POST = 5
    }

    fun extractHashtagsFromText(text: String): List<String> = extractHashtagNames(text, MAX_HASHTAGS_PER_POST)

    suspend fun attachHashtagsToPost(postId: String, hashtags: List<String>) = withContext(Dispatchers.IO) {
        val normalizedTags = hashtags.map(::normalizeHashtag).filter { it.isNotBlank() }.distinct()
        if (normalizedTags.isEmpty()) return@withContext
        runCatching {
            normalizedTags.forEachIndexed { index, tagName ->
                val tag = upsertHashtag(tagName = tagName, incrementPostCount = true)
                hashtagDao.insertPostHashtag(
                    PostHashtagEntity(
                        postId = postId,
                        hashtagId = tag.id,
                        position = index
                    )
                )
            }
            appMetrics.incrementCounter("hashtags_attached_to_post")
        }.onFailure {
            Log.e(TAG, "Error attaching hashtags to post=$postId", it)
        }
    }

    suspend fun attachHashtagsToVideo(videoId: String, hashtags: List<String>) = withContext(Dispatchers.IO) {
        val normalizedTags = hashtags.map(::normalizeHashtag).filter { it.isNotBlank() }.distinct()
        if (normalizedTags.isEmpty()) return@withContext
        runCatching {
            normalizedTags.forEachIndexed { index, tagName ->
                val tag = upsertHashtag(tagName = tagName, incrementVideoCount = true)
                hashtagDao.insertVideoHashtag(
                    VideoHashtagEntity(
                        videoId = videoId,
                        hashtagId = tag.id,
                        position = index
                    )
                )
            }
            appMetrics.incrementCounter("hashtags_attached_to_video")
        }.onFailure {
            Log.e(TAG, "Error attaching hashtags to video=$videoId", it)
        }
    }

    private suspend fun upsertHashtag(
        tagName: String,
        incrementPostCount: Boolean = false,
        incrementVideoCount: Boolean = false
    ): HashtagEntity {
        val normalized = normalizeHashtag(tagName)
        val existing = hashtagDao.getHashtagByName(normalized)
        return if (existing == null) {
            HashtagEntity(
                id = UUID.randomUUID().toString(),
                name = normalized,
                postCount = if (incrementPostCount) 1 else 0,
                videoCount = if (incrementVideoCount) 1 else 0
            ).also { hashtagDao.insertHashtag(it) }
        } else {
            if (incrementPostCount) hashtagDao.incrementPostCount(existing.id)
            if (incrementVideoCount) hashtagDao.incrementVideoCount(existing.id)
            existing.copy(
                postCount = existing.postCount + if (incrementPostCount) 1 else 0,
                videoCount = existing.videoCount + if (incrementVideoCount) 1 else 0
            )
        }
    }

    private fun normalizeHashtag(raw: String?): String = normalizeHashtagName(raw)
}
