package conectate.com.data.repository.moment

import conectate.com.presentation.social.asMoment
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class MomentHighlightMapperTest {
    private val item = Json.parseToJsonElement("""{"id":"item","highlight_id":"highlight",
        "moment_id":"moment","created_at":"2026-09-17T13:00:00Z","sort_order":2}""").jsonObject

    @Test fun `publication time and author belong to original moment not highlight or viewer`() {
        val original = Json.parseToJsonElement("""{"id":"moment","user_id":"author",
            "media_url":"https://example.test/video.mp4","media_type":"video",
            "created_at":"2026-09-16T13:00:00Z"}""").jsonObject
        val preview = requireNotNull(item.toHighlightItemPreview(original))
        assertEquals("author", preview.userId)
        assertEquals("2026-09-16T13:00:00Z", preview.createdAt)
        assertEquals(2, preview.sortOrder)
        val moment = preview.copy(userDisplayName = "Author", userAvatarUrl = "avatar").asMoment()
        assertEquals(preview.createdAt, moment.createdAt)
        assertEquals("Author", moment.userDisplayName)
        assertEquals("avatar", moment.userAvatarUrl)
        assertEquals("author", moment.userId)
    }

    @Test fun `an expired moment stays in its highlight from the stored snapshot`() {
        val snapshot = Json.parseToJsonElement("""{"id":"item-1","highlight_id":"highlight","moment_id":"Gone",
            "user_id":"author","media_url":"https://example.test/old.jpg","media_type":"image",
            "caption":"Recuerdo","sort_order":1}""").jsonObject
        val live = Json.parseToJsonElement("""{"id":"item-2","highlight_id":"highlight","moment_id":"live",
            "sort_order":0,"media_url":"https://example.test/stale.jpg"}""").jsonObject
        val liveMoment = Json.parseToJsonElement("""{"id":"live","user_id":"author",
            "media_url":"https://example.test/now.jpg","media_type":"image"}""").jsonObject
        val previews = highlightItemPreviews(listOf(snapshot, live), mapOf("live" to liveMoment))
        assertEquals(listOf("item-2", "item-1"), previews.map { it.id })
        assertEquals("https://example.test/now.jpg", previews[0].mediaUrl)
        assertEquals("https://example.test/old.jpg", previews[1].mediaUrl)
        assertEquals("Recuerdo", previews[1].caption)
        assertEquals("author", previews[1].userId)
        assertNull(previews[1].expiresAt)
    }

    @Test fun `items without a moment or any media are left out`() {
        val noMoment = Json.parseToJsonElement("""{"id":"a","media_url":"https://example.test/a.jpg"}""").jsonObject
        val noMedia = Json.parseToJsonElement("""{"id":"b","moment_id":"m"}""").jsonObject
        assertTrue(highlightItemPreviews(listOf(noMoment, noMedia), emptyMap()).isEmpty())
    }

    @Test fun `missing original timestamp is not replaced with highlight creation`() {
        val original = Json.parseToJsonElement("""{"media_url":"media"}""").jsonObject
        assertNull(requireNotNull(item.toHighlightItemPreview(original)).createdAt)
        assertNull(item.toHighlightItemPreview(Json.parseToJsonElement("{}").jsonObject))
    }

    @Test fun `timed lyrics and separate music placement survive highlighted moment`() {
        val original = Json.parseToJsonElement("""{"media_url":"media","music_presentation":"lyrics",
            "music_lyrics":"[00:00]QA A\n[00:02]QA B","music_overlay_x":0.8,"music_overlay_y":0.6,
            "music_overlay_scale":1.4,"music_overlay_rotation":-32,"overlay_x":0.1,"overlay_y":0.2}""").jsonObject
        val moment = requireNotNull(item.toHighlightItemPreview(original)).asMoment()
        assertEquals("lyrics", moment.musicPresentation)
        assertEquals("[00:00]QA A\n[00:02]QA B", moment.musicLyrics)
        assertEquals(.8f, moment.musicOverlayX, 0f)
        assertEquals(.6f, moment.musicOverlayY, 0f)
        assertEquals(1.4f, moment.musicOverlayScale, 0f)
        assertEquals(-32f, moment.musicOverlayRotation, 0f)
        assertEquals(.1f, moment.overlayX, 0f)
        assertEquals(.2f, moment.overlayY, 0f)
    }

    @Test fun `soundtrack mix attribution overlay and expiry survive both mappings`() {
        val original = Json.parseToJsonElement("""{"media_url":"video","media_type":"video",
            "music_audio_url":"song","music_url":"legacy","music_id":"song-id","music_title":"Title",
            "music_artist":"Artist","music_presentation":"label","music_artwork_url":"https://example.test/cover.jpg",
            "music_source":"community","music_source_url":"source",
            "music_license":"CC","music_license_url":"license","music_start_ms":30000,
            "music_duration_ms":25000,"music_end_ms":55000,"music_volume":0.8,"original_audio_volume":0.3,
            "music_fade_in_ms":500,"music_fade_out_ms":600,"duck_original_audio":true,"music_embedded":true,
            "overlay_text":"Text","overlay_color":"#FF000000","overlay_font":"serif",
            "overlay_scale":1.5,"overlay_x":0.4,"overlay_y":0.3,"display_duration_ms":25000,
            "expires_at":"2026-09-18T12:00:00Z"}""").jsonObject
        val moment = requireNotNull(item.toHighlightItemPreview(original)).asMoment()
        assertEquals("song", moment.musicAudioUrl)
        assertEquals("legacy", moment.musicUrl)
        assertEquals("song-id", moment.musicId)
        assertEquals("Title", moment.musicTitle)
        assertEquals("Artist", moment.musicArtist)
        assertEquals("label", moment.musicPresentation)
        assertEquals("https://example.test/cover.jpg", moment.musicArtworkUrl)
        assertEquals("community", moment.musicSource)
        assertEquals("source", moment.musicSourceUrl)
        assertEquals("CC", moment.musicLicense)
        assertEquals("license", moment.musicLicenseUrl)
        assertEquals(30000L, moment.musicStartMs)
        assertEquals(25000L, moment.musicDurationMs)
        assertEquals(55000L, moment.musicEndMs)
        assertEquals(0.8f, moment.musicVolume, 0f)
        assertEquals(0.3f, moment.originalAudioVolume, 0f)
        assertEquals(500L, moment.musicFadeInMs)
        assertEquals(600L, moment.musicFadeOutMs)
        assertTrue(moment.duckOriginalAudio)
        assertTrue(moment.musicEmbedded)
        assertEquals("Text", moment.overlayText)
        assertEquals("#FF000000", moment.overlayColor)
        assertEquals("serif", moment.overlayFont)
        assertEquals(1.5f, moment.overlayScale, 0f)
        assertEquals(0.4f, moment.overlayX, 0f)
        assertEquals(0.3f, moment.overlayY, 0f)
        assertEquals(25000L, moment.displayDurationMs)
        assertEquals("2026-09-18T12:00:00Z", moment.expiresAt)
    }
}
