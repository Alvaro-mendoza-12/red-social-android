package conectate.com.presentation.components

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/** Site and path of the first external web link in a message. */
internal data class MessageLinkSummary(val url: String, val site: String, val detail: String)

/**
 * Summarises the first external link the way Novvin Web does: from the address alone, without
 * fetching the page, so neither the sender nor the reader reveals anything to the linked site.
 * Links to Novvin content are left out; they already open as in-app content.
 */
internal fun messageLinkSummary(text: String): MessageLinkSummary? {
    val link = findWebTextLinks(text).firstOrNull { link ->
        conectate.com.presentation.navigation.sharedContentDestination(link.url) == null
    } ?: return null
    val uri = Uri.parse(link.url)
    val site = uri.host?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: return null
    val path = uri.path.orEmpty()
    val detail = if (path.isBlank() || path == "/") "Abrir enlace" else Uri.decode(path).take(160)
    return MessageLinkSummary(link.url, site, detail)
}

/** Changes only presentation; copying, replying and forwarding retain the full message. */
@Composable
fun ExpandableMessageText(
    text: String,
    backgroundColor: Color = Color.Unspecified,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    onUrlClick: ((String) -> Unit)? = null,
    onMentionClick: ((String) -> Unit)? = null,
    onCollectionInvitationClick: ((String) -> Unit)? = null,
) {
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var overflowing by remember(text) { mutableStateOf(false) }
    val linkSummary = remember(text, onUrlClick != null) { if (onUrlClick != null) messageLinkSummary(text) else null }
    val tint = if (color == Color.Unspecified) LocalContentColor.current else color
    Column {
        if (linkSummary != null && onUrlClick != null) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = tint.copy(alpha = 0.1f),
                modifier = Modifier.padding(bottom = 6.dp).widthIn(max = 280.dp)
                    .clickable { onUrlClick(linkSummary.url) }
                    .semantics { contentDescription = "Abrir enlace de ${linkSummary.site}" },
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Link, null, tint = tint, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(linkSummary.site, color = tint, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text(linkSummary.detail, color = tint.copy(alpha = 0.75f), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = tint.copy(alpha = 0.75f), modifier = Modifier.size(16.dp))
                }
            }
        }
        LinkText(
            text = text, backgroundColor = backgroundColor, color = color, fontSize = fontSize,
            maxLines = if (expanded) Int.MAX_VALUE else 8, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflowing = it.hasVisualOverflow },
            onUrlClick = onUrlClick, onMentionClick = onMentionClick,
            onCollectionInvitationClick = onCollectionInvitationClick,
        )
        if (overflowing || expanded) TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Ver menos" else "Leer más", color = color)
        }
    }
}
