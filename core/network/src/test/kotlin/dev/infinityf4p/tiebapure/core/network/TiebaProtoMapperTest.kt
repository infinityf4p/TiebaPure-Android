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
import tieba.SubPostOuterClass.SubPost
import tieba.pbPage.PbPageResponseOuterClass.PbPageResponseData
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
    fun onlyPreviewDecorationIsRemovedBeforeTheReplyBody() {
        fun text(value: String) = PbContent.newBuilder().setType(0).setText(value).build()
        fun reply(vararg content: PbContent) = SubPostList.newBuilder()
            .setId(99).addAllContent(content.toList()).build()
        fun preview(vararg content: PbContent): List<ContentBlock> {
            val post = Post.newBuilder().setId(9).setFloor(9).addContent(text("main"))
                .setSubPostList(SubPost.newBuilder().addSubPostList(reply(*content)))
            val data = PbPageResponseData.newBuilder().setThread(ThreadInfo.newBuilder().setId(12)).addPostList(post)
            val page = TiebaProtoMapper.threadPage(PbPageResponse.newBuilder().setData(data).build(), 1)
            return page.posts.single().previewSubposts.single().blocks
        }
        val separator = text(" : ")
        val body = text(": 正文")
        val mention = PbContent.newBuilder().setType(4).setUid(37).setText("小明").build()
        assertEquals(listOf<ContentBlock>(ContentBlock.Text(": 正文")), preview(separator, body))
        assertEquals(listOf(
            ContentBlock.Text("回复 "), ContentBlock.Mention(37, "小明"), ContentBlock.Text(": 正文"),
        ), preview(text(" 回复 "), mention, body))
        assertEquals(listOf<ContentBlock>(ContentBlock.Text(" : 用户输入")), preview(text(" : 用户输入")))
        assertEquals(listOf<ContentBlock>(ContentBlock.Text(" : ")), preview(separator))
        val detail = PbFloorResponseData.newBuilder().setPost(Post.newBuilder().setId(9))
            .addSubpostList(reply(separator, body))
        val full = TiebaProtoMapper.subposts(PbFloorResponse.newBuilder().setData(detail).build(), 12, 9u, 1)
        assertEquals(listOf<ContentBlock>(ContentBlock.Text(" : "), ContentBlock.Text(": 正文")),
            full.subposts.single().blocks)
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
