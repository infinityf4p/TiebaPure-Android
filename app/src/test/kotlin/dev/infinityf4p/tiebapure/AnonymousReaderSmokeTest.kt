package dev.infinityf4p.tiebapure

import dev.infinityf4p.tiebapure.core.data.NetworkThreadRepository
import dev.infinityf4p.tiebapure.core.model.Subpost
import dev.infinityf4p.tiebapure.core.network.DefaultTiebaReadService
import dev.infinityf4p.tiebapure.core.network.TiebaDeviceProfile
import dev.infinityf4p.tiebapure.core.network.TiebaHttpClientFactory
import dev.infinityf4p.tiebapure.core.network.TiebaRequestBuilder
import dev.infinityf4p.tiebapure.core.network.TiebaTransport
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Public reads only. The ordinary offline suite uses SavedThreadCaptureTest. */
class AnonymousReaderSmokeTest {
    @Test
    fun targetAndNestedRepliesRoundTripInServiceOrder() {
        assumeTrue(System.getenv("RUN_ANONYMOUS_LIVE_SMOKE") == "1")
        val device = TiebaDeviceProfile(UUID.randomUUID().toString(), "16", "Android", "Android", 1080, 2400, 2.625)
        val repository = NetworkThreadRepository(
            DefaultTiebaReadService(TiebaTransport(TiebaHttpClientFactory.create()), TiebaRequestBuilder(device)),
        )
        val threadId = 9_734_562_888L
        val postId = 152_136_707_565uL
        val sample = runBlocking {
            val page = repository.page(threadId, 1, postId = postId)
            val main = checkNotNull(page.mainPostResolved())
            val target = page.posts.single { it.id == postId }
            assertEquals(9, target.floor)
            assertEquals(page.thread.author.id, target.author.id)
            val replies = linkedMapOf<ULong, Subpost>()
            val sizes = mutableListOf<Int>()
            var number = 1
            do {
                check(number in 1..10)
                val nested = repository.subposts(threadId, postId, page.forum.id, number)
                check(nested.parentPost.id == postId && nested.parentPost.threadId == threadId)
                sizes += nested.subposts.size
                for (item in nested.subposts) if (item.id !in replies) replies[item.id] = item
                number = nested.currentPage + 1
            } while (nested.hasMore)
            assertTrue(sizes.size > 1)
            assertTrue(replies.size >= target.subpostCount)
            val unnumbered = replies.values.count { it.floor == 0 }
            println("Public nested pages $sizes, unique=" + replies.size + ", unnumbered=$unnumbered")
            // Limit the sample to the requested floor. Avoid saving an entire public thread.
            SavedThreadSnapshot(
                thread = page.thread,
                forum = page.forum,
                posts = listOf(
                    SavedThreadPostSnapshot(main, emptyList()),
                    SavedThreadPostSnapshot(target, replies.values.inSavedOrder()),
                ),
                savedAtMilliseconds = System.currentTimeMillis(),
                replyCaptureComplete = false,
            ).validated()
        }
        val temporary = File.createTempFile("reply-roundtrip-", ".bin")
        try {
            temporary.writeBytes(SavedThreadBlobCodec.encode(sample))
            val restored = SavedThreadBlobCodec.decode(temporary.readBytes()).validated()
            assertEquals(sample.posts.last().subposts.map(Subpost::id), restored.posts.last().subposts.map(Subpost::id))
            println("Reopened " + restored.subpostCount + " children")
        } finally {
            temporary.delete()
        }
    }
}
