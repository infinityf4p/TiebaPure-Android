package dev.infinityf4p.tiebapure

import dev.infinityf4p.tiebapure.core.data.ThreadRepository
import dev.infinityf4p.tiebapure.core.model.Account
import dev.infinityf4p.tiebapure.core.model.ContentBlock
import dev.infinityf4p.tiebapure.core.model.Forum
import dev.infinityf4p.tiebapure.core.model.Post
import dev.infinityf4p.tiebapure.core.model.Subpost
import dev.infinityf4p.tiebapure.core.model.SubpostPage
import dev.infinityf4p.tiebapure.core.model.ThreadPage
import dev.infinityf4p.tiebapure.core.model.ThreadReplySort
import dev.infinityf4p.tiebapure.core.model.ThreadSummary
import dev.infinityf4p.tiebapure.core.model.UserSummary
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedThreadCaptureTest {
    private val author = UserSummary(7, "user", "昵称", "")
    private val text = listOf(ContentBlock.Text("正文"))
    private val main = Post(11u, 42, 1, author, null, null, text, 0, 0, previewSubposts = emptyList())
    private val ninth = main.copy(id = 19u, floor = 9, subpostCount = 35)
    private val first = ThreadPage(
        thread = ThreadSummary(id = 42, title = "测试", author = author, replyCount = 1, viewCount = 1, blocks = text),
        forum = Forum(9, "测试", "测试吧"),
        mainPost = main,
        posts = listOf(ninth),
        currentPage = 1, totalPage = 1, hasMore = false,
    )

    private fun nested(numbers: IntRange) = numbers.map {
        Subpost(it.toULong() + 100u, it, author, null, text, null, 0)
    }

    private inner class Pages : ThreadRepository {
        val pages = mutableMapOf(1 to first)
        val children = mutableMapOf(
            1 to SubpostPage(ninth, nested(1..29), 1, 2, true),
            2 to SubpostPage(ninth, nested(30..35), 2, 2, false),
        )
        val requested = mutableListOf<Int>()
        val nestedRequested = mutableListOf<Int>()
        var cancelAt: Int? = null

        suspend fun capture(): SavedThreadSnapshot {
            val source = SavedThreadSaveSource(first, listOf(ninth))
            val baseline = savedThreadBaseline(source, 1, SavedThreadMediaMode.TextOnly)
            return SavedThreadCapture(this, null).capture(baseline).validated()
        }

        override suspend fun page(
            threadId: Long, page: Int, forumId: Long?, postId: ULong?, onlyThreadAuthor: Boolean,
            sort: ThreadReplySort, account: Account?,
        ): ThreadPage {
            requested += page
            if (cancelAt == page) throw CancellationException()
            return pages[page] ?: throw IOException("offline")
        }

        override suspend fun subposts(
            threadId: Long, postId: ULong, forumId: Long, page: Int, subpostId: ULong, account: Account?,
        ): SubpostPage {
            assertEquals(ninth.id, postId)
            nestedRequested += page
            return children[page] ?: throw IOException("offline")
        }
    }

    @Test
    fun capturesAll35ChildrenOfShortFirstPageAndDeduplicatesOverlaps() = runTest {
        val source = Pages()
        source.children[2] = source.children.getValue(2).copy(subposts = nested(29..35))
        val snapshot = source.capture()
        assertEquals(nested(1..35), snapshot.posts.last().subposts)
        assertTrue(snapshot.subpostCaptureComplete)
        assertFalse(snapshot.isPartial)
    }

    @Test
    fun reportedTotalIncludesMainPostAndChildrenButMissingFloorsStillMatter() = runTest {
        val source = Pages()
        // pb/page counts 1 main post + 1 reply + 35 children.
        source.pages[1] = first.copy(thread = first.thread.copy(replyCount = 37))
        assertFalse(source.capture().isPartial)

        source.pages[1] = first.copy(thread = first.thread.copy(replyCount = 38))
        val missing = source.capture()
        assertFalse(missing.replyCaptureComplete)
        assertTrue(missing.subpostCaptureComplete)
    }

    @Test
    fun missingChildrenDoNotDoubleReportMissingParentFloors() = runTest {
        val source = Pages()
        source.pages[1] = first.copy(thread = first.thread.copy(replyCount = 37))
        source.children.remove(2)
        val snapshot = source.capture()
        assertEquals(29, snapshot.subpostCount)
        assertTrue(snapshot.replyCaptureComplete)
        assertFalse(snapshot.subpostCaptureComplete)
        assertEquals("部分楼中楼未保存", savedThreadIncompleteContent(snapshot))
    }

    @Test
    fun savesUnnumberedRepliesInPageOrderEvenIfPreviewsAreRankedDifferently() = runTest {
        val source = Pages()
        val all = nested(1..35).reversed().map { it.copy(floor = 0) }
        source.pages[1] = first.copy(posts = listOf(ninth.copy(previewSubposts = all.take(4).reversed())))
        source.children[1] = SubpostPage(ninth, all.take(29), 1, 2, true)
        source.children[2] = SubpostPage(ninth, all.drop(29), 2, 2, false)
        val snapshot = source.capture()
        val reopened = SavedThreadBlobCodec.decode(SavedThreadBlobCodec.encode(snapshot)).validated()
        assertEquals(35, reopened.subpostCount)
        assertEquals(all, reopened.posts.last().subposts)
        assertTrue(reopened.subpostCaptureComplete)
    }

    @Test
    fun keepsUnnumberedPreviewWhenDetailIsUnavailable() = runTest {
        val source = Pages()
        val preview = nested(1..3).reversed().map { it.copy(floor = 0) }
        source.pages[1] = first.copy(posts = listOf(ninth.copy(previewSubposts = preview)))
        source.children.clear()
        val snapshot = source.capture()
        assertEquals(preview, snapshot.posts.last().subposts)
        assertFalse(snapshot.subpostCaptureComplete)
    }

    @Test
    fun followsHasMoreForBothLevelsWhenPageCountsAreUnavailable() = runTest {
        val source = Pages()
        source.pages[1] = first.copy(totalPage = 0, hasMore = true)
        source.pages[2] = first.copy(currentPage = 2, totalPage = 0, posts = listOf(main.copy(id = 25u, floor = 11)))
        source.children.replaceAll { _, page -> page.copy(totalPage = 0) }
        val snapshot = source.capture()
        assertEquals(listOf(1, 2), source.requested)
        assertEquals(listOf(1, 2), source.nestedRequested)
        assertEquals(listOf(1, 9, 11), snapshot.posts.map { it.post.floor })
        assertEquals(35, snapshot.subpostCount)
        assertTrue(snapshot.isPartial)
    }

    @Test
    fun missingSubpostCountWithAPreviewStillFetchesTheFullPage() = runTest {
        val source = Pages()
        val previewOnly = ninth.copy(subpostCount = 0, previewSubposts = nested(1..3))
        source.pages[1] = first.copy(posts = listOf(previewOnly))
        val snapshot = source.capture()
        assertEquals(listOf(1, 2), source.nestedRequested)
        assertEquals(35, snapshot.subpostCount)
        assertTrue(snapshot.subpostCaptureComplete)
    }

    @Test
    fun inferredPagesKeepUsableContentWithoutClaimingCompleteness() = runTest {
        val source = Pages()
        source.pages[1] = first.copy(pageNumberInferred = true)
        source.children[2] = source.children.getValue(2).copy(pageNumberInferred = true)
        val snapshot = source.capture()
        assertEquals(35, snapshot.subpostCount)
        assertFalse(snapshot.replyCaptureComplete)
        assertFalse(snapshot.subpostCaptureComplete)
    }

    @Test
    fun stopsOnRepeatedPagesWithoutAnEndMarker() = runTest {
        val source = Pages()
        source.children[1] = source.children.getValue(1).copy(totalPage = 0)
        source.children[2] = source.children.getValue(1).copy(currentPage = 2)
        val snapshot = source.capture()
        assertEquals(listOf(1, 2), source.nestedRequested)
        assertEquals(29, snapshot.subpostCount)
        assertFalse(snapshot.subpostCaptureComplete)
    }

    @Test
    fun keepsLaterKnownPagesAfterNetworkFailureAndRejectsWrongParent() = runTest {
        val source = Pages()
        source.pages[1] = first.copy(totalPage = 3, hasMore = true)
        source.pages[3] = first.copy(currentPage = 3, totalPage = 3, posts = listOf(main.copy(id = 25u, floor = 11)))
        source.children[2] = source.children.getValue(2).copy(parentPost = main)
        val snapshot = source.capture()
        assertEquals(listOf(1, 2, 3), source.requested)
        assertEquals(listOf(1, 9, 11), snapshot.posts.map { it.post.floor })
        assertFalse(snapshot.replyCaptureComplete)
        assertFalse(snapshot.subpostCaptureComplete)
        assertEquals(29, snapshot.subpostCount)
    }

    @Test(expected = CancellationException::class)
    fun cancellationStopsTheWholeCapture() = runTest {
        val source = Pages()
        source.pages[1] = first.copy(totalPage = 3, hasMore = true)
        source.cancelAt = 2
        source.capture()
        Unit
    }
}
