package conectate.com.data.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class GroupMessage(
    val id: String = UUID.randomUUID().toString(),
    val group_id: String = "",
    val sender_id: String = "",
    val content: String = "",
    val content_type: String = "text",
    val media_url: String? = null,
    val poll_id: String? = null,
    val created_at: String = "",
    val status: String = "sent",
    val delivered_at: String? = null,
    val read_at: String? = null,
    val sender_name: String? = null,
    val sender_image: String? = null,
    val reply_to_id: String? = null,
    val is_edited: Boolean = false,
    val deleted_for_all: Boolean = false,
    val deleted_by: List<String> = emptyList(),
    val reactions: Map<String, List<String>> = emptyMap(),
    val is_forwarded: Boolean = false,
    val forwarded_from_message_id: String? = null,
    val forwarded_from_user_id: String? = null,
    @kotlinx.serialization.SerialName("reply_to") val reply_to: GroupMessage? = null,
    val mentioned_user_ids: List<String> = emptyList()
) {
    // Imported rows keep PostgreSQL text such as "2025-03-01 12:00:00.123456+00", and
    // Instant.parse rejects offsets on Android 8-13; the shared message parser accepts both.
    val timestampMillis: Long
        get() = created_at.takeIf { it.isNotBlank() }
            ?.let { parseMessageInstant(it)?.toEpochMilli() }
            ?: System.currentTimeMillis()

    val sortKey: String
        get() = created_at.trim().replace(" ", "T")
}


