package dev.infinityf4p.tiebapure.core.network

import dev.infinityf4p.tiebapure.core.model.ContentBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import okio.ByteString.Companion.decodeHex
import tieba.MediaOuterClass.Media
import tieba.PageOuterClass.Page
import tieba.PostOuterClass.Post
import tieba.SubPostListOuterClass.SubPostList
import tieba.pbFloor.PbFloorResponseOuterClass.PbFloorResponse
import tieba.pbFloor.PbFloorResponseOuterClass.PbFloorResponseData
import tieba.PbContentOuterClass.PbContent
import tieba.ThreadInfoOuterClass.ThreadInfo
import tieba.UserOuterClass.User
import tieba.pbPage.PbPageResponseOuterClass.PbPageResponse

class TiebaProtoMapperTest {
    @Test
    fun subpostsRespectReportedPagesEvenIfFirstPageIsShortAndHasMoreIsZero() {
        val page = Page.newBuilder().setPageSize(30).setCurrentPage(1).setTotalPage(2)
        val data = PbFloorResponseData.newBuilder().setPost(Post.newBuilder().setId(100))
        repeat(29) { data.addSubpostList(SubPostList.newBuilder().setId(it + 1L)) }
        fun mapped(requested: Int) = TiebaProtoMapper.subposts(
            PbFloorResponse.newBuilder().setData(data.setPage(page)).build(), 7, 100u, requested,
        )
        assertEquals(29, mapped(1).subposts.size)
        assertTrue(mapped(1).hasMore)
        assertEquals(false, mapped(1).pageNumberInferred)
        page.clearCurrentPage()
        assertEquals(2, mapped(2).currentPage)
        assertTrue(mapped(2).pageNumberInferred)
        assertEquals(false, mapped(2).hasMore)
    }

    @Test
    fun conflictingParentsCannotSupplyRepliesToAnotherThreadOrFloor() {
        fun mapped(id: Long, tid: Long, thread: Long) = TiebaProtoMapper.subposts(
            PbFloorResponse.newBuilder().setData(
                PbFloorResponseData.newBuilder()
                    .setPost(Post.newBuilder().setId(id).setTid(tid))
                    .setThread(ThreadInfo.newBuilder().setId(thread)),
            ).build(), 7, 100u, 1,
        )
        assertEquals(100uL, mapped(100, 0, 7).parentPost.id)
        assertFailsWith<TiebaApiException.MismatchedParent> { mapped(99, 0, 7) }
        assertFailsWith<TiebaApiException.MismatchedParent> { mapped(100, 8, 7) }
        assertFailsWith<TiebaApiException.MismatchedParent> { mapped(100, 7, 9) }
    }

    @Test
    fun resolvesStructuredAndSplitRepliesWithoutGuessingAmbiguousNames() {
        fun user(id: Long, name: String, display: String) =
            User.newBuilder().setId(id).setName(name).setNameShow(display).build()
        val authors = ReplyAuthors(listOf(
            user(1, "alice", "ALICE"), user(2, "bob", "BOB"), user(3, "Alice3", "Ａｌｉｃｅ"),
        ).associateBy { it.id })
        val blocks = listOf(
            ContentBlock.Text("回"), ContentBlock.Text("复 @Bo"), ContentBlock.Text("b：正文"),
            ContentBlock.Mention(null, "alice"), ContentBlock.Mention(null, "BOB"),
            ContentBlock.Mention(9, "bob"),
        )
        assertEquals(listOf(
            ContentBlock.Text("回复 "), ContentBlock.Mention(2, "@Bob"), ContentBlock.Text("：正文"),
            ContentBlock.Mention(null, "alice"), ContentBlock.Mention(2, "BOB"),
            ContentBlock.Mention(9, "bob"),
        ), authors.resolve(blocks))
        val unrelated = listOf(ContentBlock.Text("前文"), ContentBlock.Text("回复 bob：后文"))
        assertEquals(unrelated, authors.resolve(unrelated))
    }

    @Test
    fun mediaDeduplicationHandlesThumbnailOriginalOverlapAndRepeatedItems() {
        val small = "https://tiebapic.baidu.com/thumbnail.jpg"
        val full = "https://tiebapic.baidu.com/original.jpg"
        val next = "https://tiebapic.baidu.com/other.jpg"
        val thread = ThreadInfo.newBuilder().setId(42)
            .addFirstPostContent(PbContent.newBuilder().setType(3).setCdnSrc(small).setOriginSrc(full))
            .addMedia(Media.newBuilder().setBigPic(full))
            .addMedia(Media.newBuilder().setBigPic(next))
            .addMedia(Media.newBuilder().setBigPic(next)).build()
        val mapped = TiebaProtoMapper.thread(thread, emptyMap())
        assertEquals(listOf(small, next), mapped.blocks.filterIsInstance<ContentBlock.Image>().map { it.value.thumbnailUrl })
    }

    @Test
    fun replyMetadataKeepsNormalFloorsAndNestedRepliesButNotFoldedFloors() {
        // Hand-encoded PbPageResponse, mirrored by iOS FixtureDecodingTests.
        // Floors 9 and 52 have field 55, 18 has an empty marker, 38 is folded.
        val wire = "12a501323f080918092a0712057265706c7968237a10120e0864120812066e65737465643001" +
            "ba031b088489c5d8062a136164766572746973656d656e745f74657374313210081218122a07" +
            "12057265706c79ba03003210082618262a0712057265706c79d80201320d083218322a071205" +
            "7265706c79322b083418342a0712057265706c79ba031b088489c5d8062a1361647665727469" +
            "73656d656e745f74657374314202082a"
        val response = PbPageResponse.parseFrom(wire.decodeHex().toByteArray())
        assertEquals("advertisement_test1", response.data.getPostList(0).advertisement.advertisementId)
        assertTrue(response.data.getPostList(1).hasAdvertisement())
        val posts = TiebaProtoMapper.threadPage(response, requestedPage = 1).posts
        assertEquals(listOf(9, 18, 50, 52), posts.map { it.floor })
        val ninth = posts.single { it.floor == 9 }
        assertEquals("reply", ninth.contentPreview)
        assertEquals(35, ninth.subpostCount)
        assertEquals(listOf<ContentBlock>(ContentBlock.Text("nested")), ninth.previewSubposts.single().blocks)
    }
}
