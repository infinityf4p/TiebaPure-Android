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
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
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

abstract class SavedThreadTestFixture {
    protected val user = UserSummary(7, "name", "昵称", "")
    protected val page = ThreadPage(
        thread = ThreadSummary(id = 42, title = "长帖", author = user, replyCount = 1, viewCount = 1, blocks = emptyList()),
        forum = Forum(9, "测试", "测试吧"),
        mainPost = Post(11u, 42, 1, user, null, null, listOf(ContentBlock.Text("正文")), 0, 0, previewSubposts = emptyList()),
        posts = emptyList(), currentPage = 1, totalPage = 1, hasMore = false,
    )
    protected val source = SavedThreadSaveSource(page, emptyList())

    protected inner class Pages : ThreadRepository {
        var response: suspend () -> ThreadPage = { this@SavedThreadTestFixture.page }
        override suspend fun page(
            threadId: Long, page: Int, forumId: Long?, postId: ULong?, onlyThreadAuthor: Boolean,
            sort: ThreadReplySort, account: Account?,
        ) = response()

        var nested: suspend (Int) -> SubpostPage = { error("No nested replies requested") }

        override suspend fun subposts(
            threadId: Long, postId: ULong, forumId: Long, page: Int, subpostId: ULong, account: Account?,
        ): SubpostPage = nested(page)
    }

    protected fun withStore(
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

    protected suspend fun savePage(store: AppSavedThreadRepository, pages: Pages, id: Long, title: String) {
        val value = page.copy(
            thread = page.thread.copy(id = id, title = title),
            mainPost = checkNotNull(page.mainPost).copy(threadId = id),
        )
        pages.response = { value }
        store.save(SavedThreadSaveSource(value, emptyList()))
    }
}

@RunWith(AndroidJUnit4::class)
class SavedThreadRepositoryDeviceTest : SavedThreadTestFixture() {
    @Test
    fun readerQueriesOnlyTheSelectedThreadMembership() = withStore { store, _, _ ->
        val saved = store.observeIsSaved(42)
        assertEquals(false, saved.first())
        store.save(source)
        assertEquals(true, saved.first())
        assertEquals(false, store.observeIsSaved(43).first())
        store.remove(42)
        assertEquals(false, saved.first())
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
    fun mergePreservesNewerLocalRowsAndReplaceRestoresOriginals() = withStore { store, pages, root ->
        val uri = Uri.fromFile(File(root, "archive.zip")).toString()
        savePage(store, pages, 42, "旧版本")
        savePage(store, pages, 43, "第二篇")
        assertEquals(2, store.exportBackup(uri))
        store.remove(43)
        savePage(store, pages, 42, "新版本")
        savePage(store, pages, 44, "仅本地")
        assertEquals(SavedThreadBackupImportResult(1, 1), store.importBackup(uri, SavedThreadImportMode.Merge))
        assertEquals("新版本", store.load(42)?.thread?.title)
        assertEquals("第二篇", store.load(43)?.thread?.title)
        assertEquals("仅本地", store.load(44)?.thread?.title)
        assertEquals(SavedThreadBackupImportResult(0, 2), store.importBackup(uri, SavedThreadImportMode.Merge))
        assertEquals(SavedThreadBackupImportResult(2, 0), store.importBackup(uri, SavedThreadImportMode.Replace))
        assertEquals("旧版本", store.load(42)?.thread?.title)
        assertEquals("第二篇", store.load(43)?.thread?.title)
        assertNull(store.load(44))
    }

    @Test
    fun mergeAtCapacityCountsOnlyTheRowsActuallyKept() = withStore { store, pages, root ->
        val uri = Uri.fromFile(File(root, "old.zip")).toString()
        store.save(source)
        store.exportBackup(uri)
        for (id in 100L..199L) savePage(store, pages, id, "新帖子")
        assertEquals(100, store.entries.first().size)
        assertNull(store.load(42))
        assertEquals(SavedThreadBackupImportResult(0, 1), store.importBackup(uri, SavedThreadImportMode.Merge))
        assertNull(store.load(42))
        assertEquals(100, store.entries.first().size)
        assertEquals("新帖子", store.load(100)?.thread?.title)
    }

    @Test
    fun corruptSecondSnapshotAbortsReplaceWithoutLeavingStagingFiles() = withStore { store, pages, root ->
        savePage(store, pages, 42, "旧版本")
        savePage(store, pages, 43, "第二篇")
        val file = File(root, "valid.zip")
        val damaged = File(root, "invalid.zip")
        store.exportBackup(Uri.fromFile(file).toString())
        ZipInputStream(file.inputStream()).use { input ->
            ZipOutputStream(damaged.outputStream()).use { output ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    output.putNextEntry(ZipEntry(entry.name))
                    val bytes = input.readBytes()
                    if (entry.name == "Threads/42.blob") bytes[0] = bytes[0].inc()
                    output.write(bytes)
                    output.closeEntry()
                }
            }
        }
        store.clearAll()
        savePage(store, pages, 42, "当前内容")
        val error = runCatching {
            store.importBackup(Uri.fromFile(damaged).toString(), SavedThreadImportMode.Replace)
        }.exceptionOrNull()
        assertEquals("备份帖子快照校验失败。", error?.message)
        assertEquals("当前内容", store.load(42)?.thread?.title)
        assertNull(store.load(43))
        assertTrue(root.walkTopDown().none {
            it.name.startsWith(".staging-") || it.name.startsWith(".backup-") || it.name.startsWith("saved-thread-import-")
        })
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
