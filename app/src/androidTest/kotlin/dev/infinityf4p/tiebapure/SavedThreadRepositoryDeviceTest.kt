package dev.infinityf4p.tiebapure

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.infinityf4p.tiebapure.core.data.ThreadRepository
import dev.infinityf4p.tiebapure.core.data.TiebaPureDatabase
import dev.infinityf4p.tiebapure.core.model.Account
import dev.infinityf4p.tiebapure.core.model.ContentBlock
import dev.infinityf4p.tiebapure.core.model.Forum
import dev.infinityf4p.tiebapure.core.model.Post
import dev.infinityf4p.tiebapure.core.model.SubpostPage
import dev.infinityf4p.tiebapure.core.model.ThreadPage
import dev.infinityf4p.tiebapure.core.model.ThreadReplySort
import dev.infinityf4p.tiebapure.core.model.ThreadSummary
import dev.infinityf4p.tiebapure.core.model.UserSummary
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SavedThreadRepositoryDeviceTest {
    private val user = UserSummary(7, "name", "昵称", "")
    private val page = ThreadPage(
        thread = ThreadSummary(id = 42, title = "长帖", author = user, replyCount = 1, viewCount = 1, blocks = emptyList()),
        forum = Forum(9, "测试", "测试吧"),
        mainPost = Post(11u, 42, 1, user, null, null, listOf(ContentBlock.Text("正文")), 0, 0, previewSubposts = emptyList()),
        posts = emptyList(), currentPage = 1, totalPage = 1, hasMore = false,
    )
    private val source = SavedThreadSaveSource(page, emptyList())

    private inner class Pages : ThreadRepository {
        var response: suspend () -> ThreadPage = { this@SavedThreadRepositoryDeviceTest.page }
        override suspend fun page(
            threadId: Long, page: Int, forumId: Long?, postId: ULong?, onlyThreadAuthor: Boolean,
            sort: ThreadReplySort, account: Account?,
        ) = response()

        override suspend fun subposts(
            threadId: Long, postId: ULong, forumId: Long, page: Int, subpostId: ULong, account: Account?,
        ): SubpostPage = error("No nested replies requested")
    }

    private fun withStore(
        block: suspend CoroutineScope.(AppSavedThreadRepository, Pages, File) -> Unit,
    ) = runBlocking {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(target.cacheDir, "offline-test-${UUID.randomUUID()}").apply { check(mkdir()) }
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
            override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
        }
        val database = Room.inMemoryDatabaseBuilder(context, TiebaPureDatabase::class.java).build()
        try {
            val pages = Pages()
            val store = AppSavedThreadRepository(
                database, pages, { null }, AppSavedThreadMediaStore(context), context, AtomicLong(100)::incrementAndGet,
            )
            withTimeout(30_000) { block(store, pages, root) }
        } finally {
            database.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun deletingWhileFetchingDoesNotRestoreTheDeletedThread() = withStore { store, pages, _ ->
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<ThreadPage>()
        pages.response = {
            started.complete(Unit)
            release.await()
        }
        val earlier = async { store.save(source) }
        started.await()
        store.remove(42)
        release.complete(page)
        earlier.join()
        assertNull(store.load(42))
    }

    @Test
    fun clearWhileFetchingLeavesTheLibraryEmpty() = withStore { store, pages, _ ->
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<ThreadPage>()
        pages.response = {
            started.complete(Unit)
            release.await()
        }
        val earlier = async { store.save(source) }
        started.await()
        store.clearAll()
        release.complete(page)
        earlier.join()
        assertNull(store.load(42))
    }

    @Test
    fun lateResponseCannotReplaceNewerSaveOfSameThread() = withStore { store, pages, _ ->
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<ThreadPage>()
        pages.response = {
            started.complete(Unit)
            release.await()
        }
        val earlier = async { store.save(source) }
        started.await()
        pages.response = { page.copy(thread = page.thread.copy(title = "最新内容")) }
        store.save(source)
        release.complete(page)
        earlier.join()
        assertEquals("最新内容", store.load(42)?.thread?.title)
    }

    @Test
    fun replacingFromBackupInvalidatesPendingSaves() = withStore { store, pages, root ->
        store.save(source)
        val uri = Uri.fromFile(File(root, "backup.zip")).toString()
        assertEquals(1, store.exportBackup(uri))
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<ThreadPage>()
        pages.response = {
            started.complete(Unit)
            release.await()
        }
        val earlier = async { store.save(source) }
        started.await()
        store.importBackup(uri, SavedThreadImportMode.Replace)
        release.complete(page.copy(thread = page.thread.copy(title = "过期响应")))
        earlier.join()
        assertEquals(page.thread.title, store.load(42)?.thread?.title)
    }

    @Test
    fun removingAnotherThreadDoesNotStopCurrentSave() = withStore { store, pages, _ ->
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<ThreadPage>()
        pages.response = {
            started.complete(Unit)
            release.await()
        }
        val saving = async { store.save(source) }
        started.await()
        store.remove(123L)
        release.complete(page.copy(thread = page.thread.copy(title = "新内容")))
        assertEquals("新内容", saving.await().snapshot.thread.title)
        assertEquals("新内容", store.load(42)?.thread?.title)
    }

    @Test
    fun staleUpdateCheckCannotMarkAReplacementSnapshotOutdated() = withStore { store, pages, _ ->
        store.save(source)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<ThreadPage>()
        pages.response = {
            started.complete(Unit)
            release.await()
        }
        val check = async { store.checkForUpdates(42) }
        started.await()
        pages.response = { page }
        store.save(source)
        release.complete(page.copy(thread = page.thread.copy(replyCount = 100)))
        assertEquals(0, check.await().checkedThreads)
        val latest = checkNotNull(store.load(42))
        assertEquals(0, latest.newReplyCount)
        assertNull(latest.lastCheckedAtMilliseconds)
    }

    @Test
    fun currentUpdateCanBeReadAfterReopening() = withStore { store, pages, _ ->
        store.save(source)
        pages.response = { page.copy(thread = page.thread.copy(replyCount = 7)) }
        assertEquals(SavedThreadUpdateCheckResult(1, 1, 6), store.checkForUpdates())
        assertEquals(6, store.load(42)?.newReplyCount)
    }

    @Test
    fun titlelessLongPostKeepsItsFullBodyAndACompactListEntry() = withStore { store, pages, _ ->
        val blocks = listOf(ContentBlock.Text("无标题的长帖".repeat(150_000)))
        val titleless = page.copy(thread = page.thread.copy(title = "", blocks = blocks))
        pages.response = { titleless }
        store.save(SavedThreadSaveSource(titleless, emptyList()))
        val entry = store.entries.first().single()
        assertTrue(entry.title.startsWith("无标题的长帖"))
        assertTrue(entry.title.length <= 512)
        assertEquals(blocks, store.load(42)?.thread?.blocks)
    }

    @Test
    fun damagedBackupCannotClearLibrary() = withStore { store, _, root ->
        store.save(source)
        val invalid = File(root, "broken.zip").apply { writeText("损坏数据") }
        val result = runCatching { store.importBackup(Uri.fromFile(invalid).toString(), SavedThreadImportMode.Replace) }
        assertTrue(result.isFailure)
        assertEquals(page.thread.title, store.load(42)?.thread?.title)
    }

    @Test
    fun realCodecLargePostSurvivesExportDeleteAndImport() = withStore { store, pages, root ->
        val text = "完整的长回复".repeat(160_000)
        val blocks = listOf(ContentBlock.Text(text))
        val large = page.copy(mainPost = checkNotNull(page.mainPost).copy(blocks = blocks))
        pages.response = { large }
        store.save(SavedThreadSaveSource(large, emptyList()))
        assertEquals(blocks, store.load(42)?.mainPost?.post?.blocks)
        val uri = Uri.fromFile(File(root, "backup.zip")).toString()
        assertEquals(1, store.exportBackup(uri))
        store.clearAll()
        assertNull(store.load(42))
        assertEquals(1, store.importBackup(uri, SavedThreadImportMode.Replace).importedThreads)
        assertEquals(blocks, store.load(42)?.mainPost?.post?.blocks)
    }
}
