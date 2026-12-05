package conectate.com.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import conectate.com.data.model.Comment

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun CommentItem(
    comment: Comment,
    isPostOwner: Boolean = false,
    level: Int = 0,
    replyingToUserName: String? = null,
    onReplyClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onEditClick: () -> Unit,
    onProfileClick: () -> Unit,
    onMentionClick: (String) -> Unit,
    onLikeClick: () -> Unit,
    onDislikeClick: () -> Unit,
    onReportClick: () -> Unit = {},
    showReportAction: Boolean = false
) {
    val isReply = level > 0
    var showActions by remember(comment.id) { mutableStateOf(false) }
    val showActionsMenu = comment.isMine || isPostOwner || showReportAction
    val canEdit = remember(comment.createdAt) {
        runCatching {
            val created = java.time.OffsetDateTime.parse(comment.createdAt).toInstant()
            java.time.Duration.between(created, java.time.Instant.now()).toHours() < 5
        }.getOrDefault(false)
    }
    Row(modifier = Modifier.fillMaxWidth().padding(start = (level.coerceIn(0, 2) * 16 + 16).dp, end = 16.dp, top = 6.dp, bottom = 6.dp)) {
        Box(Modifier.clickable(onClick = onProfileClick)) {
            CircularProfileImage(ownerId = comment.userId,
                imageUrl = comment.userAvatar ?: "",
                size = if (isReply) 32.dp else 40.dp,
                fallbackName = comment.userName)
        }

        Spacer(modifier = Modifier.width(8.dp))

        Column(Modifier.weight(1f)) {
            if (!replyingToUserName.isNullOrBlank()) {
                Text(
                    text = "En respuesta a $replyingToUserName",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
                )
            }
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .background(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(16.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Column {
                        Text(
                            text = comment.userName ?: "Usuario",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { onProfileClick() }
                        )

                        if (comment.mediaType != "sticker" && (comment.audioUrl.isNullOrEmpty() || comment.content != "[Audio]")) {
                            MentionText(comment.content, onMentionClick)
                        }

                        // Audio Player for Comments
                        if (comment.mediaType in setOf("sticker", "image", "gif") && !comment.audioUrl.isNullOrEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            coil.compose.AsyncImage(
                                model = comment.audioUrl,
                                contentDescription = if (comment.mediaType == "sticker") "Sticker" else "Imagen del comentario",
                                modifier = Modifier.size(120.dp),
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit
                            )
                        } else if (!comment.audioUrl.isNullOrEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            CommentAudioPlayer(
                                audioUrl = comment.audioUrl,
                                modifier = Modifier.fillMaxWidth().height(40.dp)
                            )
                        }
                    }
                }
                if (showActionsMenu) {
                    Box {
                        IconButton(onClick = { showActions = true }) {
                            Icon(Icons.Default.MoreVert, "Más opciones del comentario",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        DropdownMenu(expanded = showActions, onDismissRequest = { showActions = false }) {
                            if (comment.isMine && canEdit) {
                                DropdownMenuItem(text = { Text("Editar") },
                                    leadingIcon = { Icon(Icons.Default.Edit, null) },
                                    onClick = { showActions = false; onEditClick() })
                            }
                            if (comment.isMine || isPostOwner) {
                                DropdownMenuItem(text = { Text("Eliminar") },
                                    leadingIcon = { Icon(Icons.Default.Delete, null) },
                                    onClick = { showActions = false; onDeleteClick() })
                            } else if (showReportAction) {
                                DropdownMenuItem(text = { Text("Reportar") },
                                    leadingIcon = { Icon(Icons.Default.Report, null) },
                                    onClick = { showActions = false; onReportClick() })
                            }
                        }
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = conectate.com.util.DateUtils.formatRelativeDate(comment.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                )
                TextButton(onClick = onReplyClick, contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Responder", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                CommentReactionAction(Icons.Default.ThumbUp, "Me gusta",
                    comment.reactionCounts["LIKE"] ?: 0, comment.myReaction == "LIKE", onLikeClick)
                CommentReactionAction(
                    Icons.Default.ThumbDown,
                    "No me gusta",
                    comment.reactionCounts["DISLIKE"] ?: 0,
                    comment.myReaction == "DISLIKE",
                    onDislikeClick,
                    activeColor = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun CommentReactionAction(
    icon: ImageVector,
    label: String,
    count: Int,
    active: Boolean,
    onClick: () -> Unit,
    activeColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { selected = active },
        contentPadding = PaddingValues(horizontal = 8.dp),
        colors = ButtonDefaults.textButtonColors(
            contentColor = if (active) activeColor else MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Icon(icon, label, modifier = Modifier.size(18.dp))
        if (count > 0) {
            Spacer(Modifier.width(4.dp))
            Text(count.toString(), style = MaterialTheme.typography.labelMedium)
        }
    }
}
