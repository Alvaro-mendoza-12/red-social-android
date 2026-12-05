package conectate.com.presentation.components

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import conectate.com.data.local.prefs.AppThemeOption
import conectate.com.data.model.Comment
import conectate.com.presentation.theme.RedSocialTheme
import java.io.File
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CommentItemLayoutDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shortCommentKeepsReplyAndReactionsOnOneAccessibleRow() {
        render()
        val reply = compose.onNodeWithText("Responder").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val like = compose.onNodeWithContentDescription("Me gusta").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val dislike = compose.onNodeWithContentDescription("No me gusta").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(reply.center.y, like.center.y, 1f)
        assertEquals(like.center.y, dislike.center.y, 1f)
        val minimumTarget = with(compose.density) { 48.dp.toPx() }
        assertTrue(like.height >= minimumTarget - 1f && like.width >= minimumTarget - 1f)
        assertTrue(dislike.height >= minimumTarget - 1f && dislike.width >= minimumTarget - 1f)
        val height = compose.onNodeWithTag("comment-fixture").fetchSemanticsNode().boundsInRoot.height
        assertTrue("A short comment must keep its controls close to its text", height <= with(compose.density) { 140.dp.toPx() })
        compose.onNodeWithText("0").assertDoesNotExist()
    }

    @Test fun selectedReactionAndAllPrimaryCallbacksRemainAvailable() {
        var likes = 0
        var dislikes = 0
        var replies = 0
        render(comment = sample.copy(myReaction = "LIKE", reactionCounts = mapOf("LIKE" to 12)),
            onLike = { likes++ }, onDislike = { dislikes++ }, onReply = { replies++ })
        compose.onNodeWithContentDescription("Me gusta").assertIsSelected().performClick()
        compose.onNodeWithContentDescription("No me gusta").assertIsNotSelected().performClick()
        compose.onNodeWithText("Responder").performClick()
        compose.onNodeWithText("12").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(1, 1, 1), listOf(likes, dislikes, replies)) }
    }

    @Test fun ownerActionsUseTheMenuAndKeepTheirCallbacks() {
        var edits = 0
        var deletes = 0
        render(onEdit = { edits++ }, onDelete = { deletes++ })
        compose.onNodeWithText("Editar").assertDoesNotExist()
        compose.onNodeWithText("Eliminar").assertDoesNotExist()
        compose.onNodeWithContentDescription("Más opciones del comentario").performClick()
        compose.onNodeWithText("Editar").performClick()
        compose.onNodeWithContentDescription("Más opciones del comentario").performClick()
        compose.onNodeWithText("Eliminar").performClick()
        compose.runOnIdle { assertEquals(1, edits); assertEquals(1, deletes) }
    }

    @Test fun reportingAnotherCommentDoesNotExposeOwnerActions() {
        var reports = 0
        render(comment = sample.copy(isMine = false), onReport = { reports++ })
        compose.onNodeWithContentDescription("Más opciones del comentario").performClick()
        compose.onNodeWithText("Editar").assertDoesNotExist()
        compose.onNodeWithText("Eliminar").assertDoesNotExist()
        compose.onNodeWithText("Reportar").performClick()
        compose.runOnIdle { assertEquals(1, reports) }
    }

    @Test fun deepReplyWithLargeTextKeepsActionsWithinANarrowPhone() {
        render(width = 320, fontScale = 1.5f, level = 20,
            comment = sample.copy(content = "Una respuesta larga con varias palabras para comprobar el ajuste del texto."))
        val outer = compose.onNodeWithTag("comment-fixture").fetchSemanticsNode().boundsInRoot
        for (node in listOf(compose.onNodeWithText("Responder"), compose.onNodeWithContentDescription("Me gusta"),
            compose.onNodeWithContentDescription("No me gusta"))) {
            val bounds = node.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("Actions must fit within the reply width", bounds.left >= outer.left && bounds.right <= outer.right + 1)
        }
    }

    @Test fun lightAndDarkAppThemesRenderTheCommentAndItsReplies() {
        val dark = mutableStateOf(false)
        compose.setContent {
            RedSocialTheme(darkTheme = dark.value, appTheme = AppThemeOption.OCEANO) {
                Column(Modifier.width(360.dp).background(MaterialTheme.colorScheme.background).testTag("comment-preview")) {
                    for ((index, text) in listOf("🤣", "Un comentario con varias palabras.", "Esta es una respuesta al comentario anterior.").withIndex()) {
                        CommentItem(sample.copy(id = "preview-$index", content = text), level = if (index == 2) 1 else 0,
                            onReplyClick = {}, onDeleteClick = {}, onEditClick = {}, onProfileClick = {},
                            onMentionClick = {}, onLikeClick = {}, onDislikeClick = {})
                    }
                }
            }
        }
        for (mode in listOf("light", "dark")) {
            compose.runOnIdle { dark.value = mode == "dark" }
            compose.onAllNodesWithText("Responder").assertCountEquals(3)
            val bitmap = compose.onNodeWithTag("comment-preview").captureToImage().asAndroidBitmap()
            val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "comment-layout")
            assertTrue(directory.isDirectory || directory.mkdirs())
            File(directory, "$mode.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }

    @Test fun commentsSheetDisplaysTheAuthorOfTheImmediateParent() {
        val parent = sample.copy(content = "Comentario original", userName = "María")
        val child = sample.copy(id = "child", parentId = parent.id, content = "Una respuesta")
        compose.setContent {
            MaterialTheme {
                CommentsSheet(
                    comments = listOf(parent, child),
                    onSendComment = { _, _, _ -> },
                    onDeleteComment = {},
                    onReportComment = {},
                    onEditComment = { _, _, _ -> },
                    onReactComment = { _, _ -> },
                    onMentionClick = {},
                    onNavigateToProfile = {},
                    onRetry = {},
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText("En respuesta a María").assertIsDisplayed()
    }

    private val sample = Comment(id = "layout-comment", postId = "fixture", userId = "fixture-user",
        userName = "Alvaro", content = "🤣", createdAt = OffsetDateTime.now().minusHours(2).toString(), isMine = true)

    private fun render(
        comment: Comment = sample, width: Int = 360, fontScale: Float = 1f, level: Int = 0,
        onReply: () -> Unit = {}, onLike: () -> Unit = {}, onDislike: () -> Unit = {},
        onEdit: () -> Unit = {}, onDelete: () -> Unit = {}, onReport: () -> Unit = {},
    ) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                MaterialTheme {
                    Box(Modifier.width(width.dp).testTag("comment-fixture")) {
                        CommentItem(comment = comment, level = level, onReplyClick = onReply,
                            onDeleteClick = onDelete, onEditClick = onEdit, onProfileClick = {}, onMentionClick = {},
                            onLikeClick = onLike, onDislikeClick = onDislike, onReportClick = onReport, showReportAction = true)
                    }
                }
            }
        }
    }
}
