package conectate.com.presentation.social

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import conectate.com.data.model.User
import conectate.com.data.model.activeMentionAt
import conectate.com.data.model.insertMention
import conectate.com.data.model.profilePublicHandle
import conectate.com.presentation.components.MentionSuggestions
import conectate.com.presentation.components.mentionInputTransformation

internal fun TextMomentBackground.brush(): Brush =
    Brush.linearGradient(listOf(Color(start), Color(end)))

private fun TextMomentFont.style(): Pair<FontFamily, Pair<FontWeight, FontStyle>> = when (this) {
    TextMomentFont.CLASSIC -> FontFamily.SansSerif to (FontWeight.Normal to FontStyle.Normal)
    TextMomentFont.ELEGANT -> FontFamily.Serif to (FontWeight.Normal to FontStyle.Italic)
    TextMomentFont.TYPEWRITER -> FontFamily.Monospace to (FontWeight.Normal to FontStyle.Normal)
    TextMomentFont.BOLD -> FontFamily.SansSerif to (FontWeight.Bold to FontStyle.Normal)
}

/**
 * Full-screen editor for a written Moment: text on a coloured background, with a choice of
 * background and font and @mention suggestions. "Siguiente" hands the text to the regular
 * Moment editor (music, audience, duration and replies).
 */
@Composable
internal fun TextMomentComposer(
    initialText: String,
    initialBackground: TextMomentBackground,
    initialFont: TextMomentFont,
    mentionSuggestions: List<User>,
    isPreparing: Boolean,
    onMentionQuery: (String?) -> Unit,
    onClose: () -> Unit,
    onNext: (text: String, background: TextMomentBackground, font: TextMomentFont) -> Unit,
) {
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length)))
    }
    var background by rememberSaveable { mutableStateOf(initialBackground) }
    var font by rememberSaveable { mutableStateOf(initialFont) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val activeMention = activeMentionAt(value.text, value.selection.end)
    LaunchedEffect(activeMention?.query) { onMentionQuery(activeMention?.query) }
    val length = value.text.codePointCount(0, value.text.length)
    val (family, weightAndStyle) = font.style()

    Box(
        Modifier.fillMaxSize().background(background.brush()).testTag("text_moment_composer"),
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose, enabled = !isPreparing) {
                    Icon(Icons.Default.Close, "Cerrar", tint = Color.White)
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { font = TextMomentFont.entries[(font.ordinal + 1) % TextMomentFont.entries.size] },
                    enabled = !isPreparing,
                    modifier = Modifier.semantics { contentDescription = "Cambiar letra: ${font.label}" },
                ) { Text("Aa · ${font.label}", color = Color.White, fontWeight = FontWeight.SemiBold) }
                IconButton(
                    onClick = { background = TextMomentBackground.entries[(background.ordinal + 1) % TextMomentBackground.entries.size] },
                    enabled = !isPreparing,
                ) { Icon(Icons.Default.Palette, "Cambiar fondo: ${background.label}", tint = Color.White) }
            }

            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
                BasicTextField(
                    value = value,
                    onValueChange = { next ->
                        // Count characters as the server does (emoji are one character).
                        if (next.text.codePointCount(0, next.text.length) <= MAX_TEXT_MOMENT_LENGTH) value = next
                    },
                    enabled = !isPreparing,
                    textStyle = TextStyle(
                        color = Color.White,
                        fontSize = textMomentFontSizeSp(value.text.length).sp,
                        lineHeight = (textMomentFontSizeSp(value.text.length) * 1.15f).sp,
                        fontFamily = family,
                        fontWeight = weightAndStyle.first,
                        fontStyle = weightAndStyle.second,
                        textAlign = TextAlign.Center,
                    ),
                    cursorBrush = SolidColor(Color.White),
                    visualTransformation = mentionInputTransformation,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("text_moment_input")
                        .semantics { contentDescription = "Texto del momento" },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.Center) {
                            if (value.text.isEmpty()) Text(
                                "Escribe algo…\nUsa @ para mencionar",
                                color = Color.White.copy(alpha = .7f),
                                fontSize = 28.sp,
                                textAlign = TextAlign.Center,
                            )
                            inner()
                        }
                    },
                )
            }

            MentionSuggestions(
                users = if (activeMention != null) mentionSuggestions else emptyList(),
                onSelected = { user ->
                    activeMentionAt(value.text, value.selection.end)?.let { active ->
                        val (text, cursor) = insertMention(value.text, active, profilePublicHandle(user))
                        if (text.codePointCount(0, text.length) <= MAX_TEXT_MOMENT_LENGTH) {
                            value = TextFieldValue(text, TextRange(cursor))
                        }
                    }
                    onMentionQuery(null)
                },
                modifier = Modifier.padding(horizontal = 12.dp),
            )

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextMomentBackground.entries.forEach { option ->
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(option.brush())
                            .border(if (option == background) 3.dp else 1.dp, Color.White, CircleShape)
                            .clickable(enabled = !isPreparing) { background = option }
                            .semantics {
                                contentDescription = "Fondo ${option.label}"
                                selected = option == background
                            },
                    )
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("$length/$MAX_TEXT_MOMENT_LENGTH", color = Color.White.copy(alpha = .85f))
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onNext(value.text.trim(), background, font) },
                    enabled = !isPreparing && isPublishableTextMoment(value.text.trim()),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                    modifier = Modifier.testTag("text_moment_next"),
                ) {
                    if (isPreparing) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = Color.Black, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("Siguiente")
                }
            }
        }
    }
}
