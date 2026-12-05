package conectate.com.presentation.posts

import conectate.com.data.model.Comment
import org.junit.Assert.*
import org.junit.Test

class PostCommentWindowTest {
    private fun comments(count: Int) = List(count) { i ->
        Comment("c$i", "post", "author", "Comment $i", "2026-10-31T00:00:00Z")
    }
    @Test fun fiftyOneCommentsRemainReachableThroughTheNextPage() {
        val comments = comments(51)
        val first = postCommentWindow(comments, POST_COMMENT_PAGE_SIZE)
        assertEquals(50, first.rows.size)
        assertTrue(first.hasMore)
        val next = postCommentWindow(comments, first.nextLimit)
        assertEquals(51, next.rows.size)
        assertEquals("c50", next.rows.last().comment.id)
        assertFalse(next.hasMore)
    }
    @Test fun notificationTargetPastTheFirstPageIsVisibleImmediatelyAndPagingStillAdvances() {
        val comments = comments(250)
        val focused = postCommentWindow(comments, 50, "C179")
        assertEquals(180, focused.rows.size)
        assertEquals("c179", focused.rows.last().comment.id)
        assertEquals(230, postCommentWindow(comments, focused.nextLimit, "c179").rows.size)
    }
    @Test fun repliesAcrossThePageBoundaryKeepTheirParentAndBecomeReachable() {
        val comments = comments(51).mapIndexed { i, comment ->
            when (i) {
                49 -> comment.copy(userName = "María")
                50 -> comment.copy(parentId = "c49")
                else -> comment
            }
        }
        val first = postCommentWindow(comments, 50)
        val next = postCommentWindow(comments, first.nextLimit)
        assertEquals("c49", next.rows[49].comment.id)
        assertEquals("c50", next.rows[50].comment.id)
        assertEquals(1, next.rows[50].depth)
        assertEquals("María", next.rows[50].replyingToUserName)
    }
    @Test fun usesTheDirectParentAndOmitsUnavailableNames() {
        val original = comments(6).mapIndexed { index, comment ->
            when (index) {
                0 -> comment.copy(userName = "Abuelo")
                1 -> comment.copy(parentId = "c0", userName = "Padre")
                2 -> comment.copy(parentId = "c1")
                3 -> comment.copy(parentId = "deleted")
                4 -> comment.copy(userName = " ")
                5 -> comment.copy(parentId = "c4")
                else -> comment
            }
        }

        val rows = postCommentWindow(original, 50).rows.associateBy { it.comment.id }
        assertEquals("Abuelo", rows.getValue("c1").replyingToUserName)
        assertEquals("Padre", rows.getValue("c2").replyingToUserName)
        assertNull(rows.getValue("c3").replyingToUserName)
        assertNull(rows.getValue("c5").replyingToUserName)
    }
    @Test fun missingFocusDoesNotFabricateACommentOrAnotherPage() {
        val window = postCommentWindow(comments(2), 50, "deleted")
        assertEquals(2, window.rows.size)
        assertFalse(window.hasMore)
        assertEquals(0, postCommentWindow(emptyList(), 50).rows.size)
    }
}
