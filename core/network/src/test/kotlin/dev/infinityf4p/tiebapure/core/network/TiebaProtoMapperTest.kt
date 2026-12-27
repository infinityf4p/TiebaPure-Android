package dev.infinityf4p.tiebapure.core.network

import dev.infinityf4p.tiebapure.core.model.ContentBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import okio.ByteString.Companion.decodeHex
import tieba.pbPage.PbPageResponseOuterClass.PbPageResponse

class TiebaProtoMapperTest {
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
        val posts = TiebaProtoMapper.threadPage(response).posts
        assertEquals(listOf(9, 18, 50, 52), posts.map { it.floor })
        val ninth = posts.single { it.floor == 9 }
        assertEquals("reply", ninth.contentPreview)
        assertEquals(35, ninth.subpostCount)
        assertEquals(listOf<ContentBlock>(ContentBlock.Text("nested")), ninth.previewSubposts.single().blocks)
    }
}
