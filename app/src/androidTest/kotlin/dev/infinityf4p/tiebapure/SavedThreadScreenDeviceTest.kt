package dev.infinityf4p.tiebapure

import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.ContentBlock
import dev.infinityf4p.tiebapure.core.model.ReadingPreferences
import dev.infinityf4p.tiebapure.core.model.Subpost
import dev.infinityf4p.tiebapure.core.model.SubpostPage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SavedThreadScreenDeviceTest : SavedThreadTestFixture() {
    @get:Rule val compose = createComposeRule()

    private suspend fun display(content: @Composable () -> Unit, check: suspend () -> Unit) {
        val active = mutableStateOf(true)
        compose.setContent { if (active.value) TiebaPureTheme { content() } }
        try {
            check()
        } finally {
            // Stop collecting the Room flow before the test database closes.
            compose.runOnIdle { active.value = false }
            compose.waitForIdle()
        }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    private fun choose(action: String) {
        compose.onNodeWithContentDescription("本地保存操作").performClick()
        compose.onNodeWithText(action).performClick()
    }

    @Test
    fun updateErrorsRemainVisibleAboveAFullListAndClearRequiresConfirmation() = withStore { store, pages, _ ->
        for (id in 1L..8L) savePage(store, pages, id, "帖子$id")
        pages.response = { error("更新中断") }
        display({ SavedThreadsRoute(store, {}, {}, Modifier.height(380.dp)) }) {
            awaitText("帖子8")
            choose("检查新回复")
            awaitText("更新中断")
            compose.onNodeWithText("帖子8").assertIsDisplayed()
            choose("清空本地保存")
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithText("帖子8").assertIsDisplayed()
        }
    }

    @Test
    fun confirmedClearShowsSuccessWithTheEmptyLibrary() = withStore { store, _, _ ->
        store.save(source)
        display({ SavedThreadsRoute(store, {}, {}) }) {
            awaitText("长帖")
            choose("清空本地保存")
            compose.onNodeWithText("清空").performClick()
            awaitText("还没有本地保存")
            awaitText("已清空本地保存。")
        }
    }

    @Test
    fun failureAfterSuccessfulCheckReplacesOldMessage() = withStore { store, pages, _ ->
        store.save(source)
        display({ SavedThreadsRoute(store, {}, {}) }) {
            awaitText("长帖")
            choose("检查新回复")
            awaitText("已检查 1 个帖子，没有新回复。")
            pages.response = { error("检查中断") }
            choose("检查新回复")
            awaitText("检查中断")
            compose.onNodeWithText("已检查 1 个帖子，没有新回复。").assertDoesNotExist()
            pages.response = { page.copy(thread = page.thread.copy(replyCount = 3)) }
            choose("检查新回复")
            awaitText("1 个帖子共有 2 条新回复。")
            compose.onNodeWithText("检查中断").assertDoesNotExist()
        }
    }

    @Test
    fun searchingAndCancellingDeletePreservesTheSelectedLocalThread() = withStore { store, pages, _ ->
        savePage(store, pages, 51, "旧帖")
        savePage(store, pages, 52, "新帖")
        var selected = 0L
        display({ SavedThreadsRoute(store, {}, { selected = it }) }) {
            awaitText("新帖")
            compose.onNode(hasSetTextAction()).performTextInput("旧")
            compose.onNodeWithText("新帖").assertDoesNotExist()
            compose.onNodeWithContentDescription("删除本地保存").performClick()
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithText("旧帖").performClick()
            compose.runOnIdle { assertEquals(51L, selected) }
        }
        assertEquals("旧帖", store.load(51)?.thread?.title)
    }

    @Composable
    private fun localDetail(store: AppSavedThreadRepository) {
        SavedThreadDetailRoute(
            threadId = 42,
            repository = store,
            readingPreferences = ReadingPreferences(),
            onBack = {},
            onForumClick = {},
            onUserClick = {},
            onLinkClick = {},
            onShare = {},
            onDownloadImage = {},
            onSaveImage = null,
        )
    }

    @Test
    fun savedNinthFloorReopensWithEveryChildAndNoNetworkOrPagination() = withStore { store, pages, _ ->
        val children = (1..35).map {
            Subpost((4_000 - it).toULong(), 0, user, null, listOf(ContentBlock.Text("回复$it")), null, 0)
        }
        val parent = checkNotNull(page.mainPost).copy(
            id = 19uL, floor = 9, subpostCount = 35, previewSubposts = children.takeLast(3),
            blocks = listOf(ContentBlock.Text("楼主的长回复")),
        )
        val remote = page.copy(thread = page.thread.copy(replyCount = 36), posts = listOf(parent))
        val requests = mutableListOf<Int>()
        pages.response = { remote }
        pages.nested = { number ->
            requests += number
            val items = if (number == 1) children.take(29) else children.drop(29)
            SubpostPage(parent, items, number, totalPage = 2, hasMore = false)
        }
        store.save(SavedThreadSaveSource(remote, remote.posts))
        assertEquals(listOf(1, 2), requests)
        val snapshot = checkNotNull(store.load(42))
        assertEquals(false, snapshot.isPartial)
        assertEquals(children.map { it.id }, snapshot.posts.single { it.post.floor == 9 }.subposts.map { it.id })
        pages.response = { error("不应联网") }
        display({ localDetail(store) }) {
            awaitText("查看全部35条回复")
            compose.onNodeWithText("查看全部35条回复").performClick()
            awaitText("9楼的回复（35条）")
            val list = compose.onNode(
                hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("thread-content")).not(),
            )
            list.performTouchInput { swipeUp() }
            list.performScrollToKey("nested-footer")
            compose.onNodeWithTag("thread-subpost-body-3965", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("加载更多回复").assertDoesNotExist()
            list.performScrollToIndex(0)
            compose.onNodeWithContentDescription("关闭楼中楼").performClick()
            compose.onNodeWithText("9楼的回复（35条）").assertDoesNotExist()
            awaitText("楼主的长回复")
        }
        assertEquals(listOf(1, 2), requests)
    }

    @Test
    fun missingLocalDetailCanRetryWhenABackgroundSaveFinishes() = withStore { store, _, _ ->
        display({ localDetail(store) }) {
            awaitText("无法打开本地保存")
            store.save(source)
            compose.onNodeWithText("重试").performClick()
            awaitText("长帖")
            compose.onNodeWithText("无法打开本地保存").assertDoesNotExist()
        }
    }

    @Test
    fun localDetailOpensReadOnlyWithoutAnOnlineRequest() = withStore { store, pages, _ ->
        store.save(source)
        pages.response = { error("不应联网") }
        display({ localDetail(store) }) {
            awaitText("长帖")
            compose.onNodeWithText("正文").assertIsDisplayed()
            compose.onNodeWithContentDescription("刷新").assertDoesNotExist()
            compose.onNodeWithContentDescription("保存到本地").assertDoesNotExist()
        }
    }
}
