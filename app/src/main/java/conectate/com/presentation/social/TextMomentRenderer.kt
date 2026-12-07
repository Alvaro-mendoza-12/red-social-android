package conectate.com.presentation.social

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import conectate.com.data.model.publicMentionPattern
import java.io.File
import java.util.UUID

/** The longest written Moment; the server applies the same limit. */
internal const val MAX_TEXT_MOMENT_LENGTH = 300

/** Backgrounds for written Moments: two-colour diagonal gradients with white text on top. */
internal enum class TextMomentBackground(val label: String, val start: Long, val end: Long) {
    NOVVIN("Novvin", 0xFF4F46E5, 0xFF06B6D4),
    AURORA("Aurora", 0xFF5B21B6, 0xFFDB2777),
    SUNSET("Atardecer", 0xFFF97316, 0xFFE11D48),
    OCEAN("Océano", 0xFF0EA5E9, 0xFF1E3A8A),
    FOREST("Bosque", 0xFF10B981, 0xFF065F46),
    CANDY("Caramelo", 0xFFF472B6, 0xFF8B5CF6),
    GOLD("Dorado", 0xFFF59E0B, 0xFFB45309),
    NIGHT("Noche", 0xFF111827, 0xFF374151),
}

internal enum class TextMomentFont(val label: String) {
    CLASSIC("Clásica"), ELEGANT("Elegante"), TYPEWRITER("Máquina"), BOLD("Impacto");

    val typeface: Typeface get() = when (this) {
        CLASSIC -> Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        ELEGANT -> Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        TYPEWRITER -> Typeface.MONOSPACE
        BOLD -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
}

/** Short texts are shown large; longer ones get smaller so the whole text fits on screen. */
internal fun textMomentFontSizeSp(length: Int): Float = when {
    length <= 20 -> 40f
    length <= 60 -> 34f
    length <= 120 -> 28f
    length <= 200 -> 24f
    else -> 21f
}

/** Character ranges of @mentions, highlighted in the editor and in the published image. */
internal fun textMomentMentionRanges(text: String): List<IntRange> =
    publicMentionPattern.findAll(text).map { it.range }.toList()

/** Distinct @handles in a Moment's text or caption, in order, at most eight (the server's limit). */
internal fun momentMentionHandles(text: String?): List<String> =
    publicMentionPattern.findAll(text.orEmpty()).map { it.groupValues[1] }.distinctBy { it.lowercase() }.take(8).toList()

internal fun isPublishableTextMoment(text: String): Boolean =
    text.isNotBlank() && text.codePointCount(0, text.length) <= MAX_TEXT_MOMENT_LENGTH

private const val TEXT_MOMENT_WIDTH = 1080
private const val TEXT_MOMENT_HEIGHT = 1920
private const val TEXT_MOMENT_MARGIN = 96
// The editor is roughly 400 dp wide; the published image is 1080 px wide.
private const val SP_TO_IMAGE_PX = TEXT_MOMENT_WIDTH / 400f
private const val MIN_TEXT_PX = 34f
private const val MENTION_COLOR = 0xFFBFDBFE.toInt()

/**
 * Draws the written Moment as a portrait JPEG, so every screen that shows image Moments (viewer,
 * highlights, profile rings, web, older app versions) shows it without any change.
 */
internal fun renderTextMomentImage(
    context: Context,
    text: String,
    background: TextMomentBackground,
    font: TextMomentFont,
    previous: File? = null,
): File {
    require(isPublishableTextMoment(text)) { "El texto del momento está vacío o es demasiado largo." }
    val bitmap = Bitmap.createBitmap(TEXT_MOMENT_WIDTH, TEXT_MOMENT_HEIGHT, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        canvas.drawRect(0f, 0f, TEXT_MOMENT_WIDTH.toFloat(), TEXT_MOMENT_HEIGHT.toFloat(), Paint().apply {
            shader = LinearGradient(
                0f, 0f, TEXT_MOMENT_WIDTH.toFloat(), TEXT_MOMENT_HEIGHT.toFloat(),
                background.start.toInt(), background.end.toInt(), Shader.TileMode.CLAMP,
            )
        })
        val styled = SpannableString(text).apply {
            textMomentMentionRanges(text).forEach { range ->
                setSpan(ForegroundColorSpan(MENTION_COLOR), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(Typeface.BOLD), range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = font.typeface
            setShadowLayer(6f, 0f, 2f, 0x55000000)
        }
        val width = TEXT_MOMENT_WIDTH - TEXT_MOMENT_MARGIN * 2
        var size = textMomentFontSizeSp(text.length) * SP_TO_IMAGE_PX
        fun layout(textSize: Float): StaticLayout {
            paint.textSize = textSize
            return StaticLayout.Builder.obtain(styled, 0, styled.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, 1.12f)
                .setIncludePad(false)
                .build()
        }
        var textLayout = layout(size)
        // Keep the whole text inside the safe area, leaving room for the viewer's header and replies.
        while (textLayout.height > TEXT_MOMENT_HEIGHT * 0.72f && size > MIN_TEXT_PX) {
            size = (size * 0.9f).coerceAtLeast(MIN_TEXT_PX)
            textLayout = layout(size)
        }
        canvas.save()
        canvas.translate(TEXT_MOMENT_MARGIN.toFloat(), (TEXT_MOMENT_HEIGHT - textLayout.height) / 2f)
        textLayout.draw(canvas)
        canvas.restore()

        val directory = File(context.cacheDir, "text-moments").apply { mkdirs() }
        previous?.takeIf { it.parentFile == directory }?.delete()
        val output = File(directory, "text-moment-${UUID.randomUUID()}.jpg")
        try {
            output.outputStream().use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream)) { "No se pudo crear la imagen del momento." }
            }
        } catch (error: Exception) {
            output.delete()
            throw error
        }
        return output
    } finally {
        bitmap.recycle()
    }
}
