package dev.infinityf4p.tiebapure.feature.search

import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.ContentBlock
import dev.infinityf4p.tiebapure.core.model.Forum
import dev.infinityf4p.tiebapure.core.model.ImageContent
import dev.infinityf4p.tiebapure.core.model.SearchForumResult
import dev.infinityf4p.tiebapure.core.model.ThreadSummary
import dev.infinityf4p.tiebapure.core.model.UserSummary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SearchScreenTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun unreadableHistoryDoesNotShowAnEmptySuccessMessage() {
        composeRule.setContent {
            TiebaPureTheme {
                SearchScreen(
                    SearchUiState(historyError = "无法读取搜索历史"), SearchCallbacks(), {}, {}, {}, {}, {}, {}, {}, {}, {}, {},
                )
            }
        }
        composeRule.onNodeWithText("无法读取搜索历史").assertIsDisplayed()
        composeRule.onNodeWithText("暂无搜索历史").assertDoesNotExist()
    }

    @Test
    fun emptyQueryShowsHistory() {
        composeRule.setContent {
            TiebaPureTheme {
                SearchScreen(
                    SearchUiState(history = listOf("历史词")), SearchCallbacks(), {}, {}, {}, {}, {}, {}, {}, {}, {}, {},
                )
            }
        }
        composeRule.onNodeWithText("搜索历史").assertIsDisplayed()
        composeRule.onNodeWithText("历史词").assertIsDisplayed()
    }

    @Test
    fun emptyFilteredPageOffersStableContinueCommand() {
        var loadMoreCalls = 0
        composeRule.setContent {
            TiebaPureTheme {
                SearchScreen(
                    uiState = SearchUiState(
                        input = "测试",
                        submittedKeyword = "测试",
                        items = emptyList(),
                        hasMore = true,
                        nextPage = 2,
                    ),
                    callbacks = SearchCallbacks(),
                    onInputChanged = {},
                    onSubmit = {},
                    onClearQuery = {},
                    onSelectHistory = {},
                    onRemoveHistory = {},
                    onClearHistory = {},
                    onSelectFilter = {},
                    onSelectSort = {},
                    onRefresh = {},
                    onLoadMore = { loadMoreCalls += 1 },
                )
            }
        }

        composeRule.onNodeWithTag("search-empty-page-load-more")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(48.dp)
            .performClick()
        composeRule.runOnIdle { assertEquals(1, loadMoreCalls) }
    }

    @Test
    fun cachedErrorUsesRetryInsteadOfLoadMore() {
        var retryCalls = 0
        var loadMoreCalls = 0
        val thread = ThreadSummary(
            id = 11,
            title = "缓存搜索结果",
            author = UserSummary(1, "u", "作者", ""),
            replyCount = 0,
            viewCount = 0,
            blocks = emptyList(),
        )
        composeRule.setContent {
            TiebaPureTheme {
                SearchScreen(
                    uiState = SearchUiState(
                        input = "测试",
                        submittedKeyword = "测试",
                        items = listOf(SearchItem.ThreadResult(thread)),
                        hasMore = false,
                        errorMessage = "刷新失败",
                    ),
                    callbacks = SearchCallbacks(),
                    onInputChanged = {},
                    onSubmit = {},
                    onClearQuery = {},
                    onSelectHistory = {},
                    onRemoveHistory = {},
                    onClearHistory = {},
                    onSelectFilter = {},
                    onSelectSort = {},
                    onRefresh = {},
                    onLoadMore = { loadMoreCalls += 1 },
                    onRetry = { retryCalls += 1 },
                )
            }
        }

        composeRule.onNodeWithText("加载失败，点击重试").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(1, retryCalls)
            assertEquals(0, loadMoreCalls)
        }
    }

    @Test
    fun emptySearchErrorIsReadableAndRenderedOnce() {
        var retryCalls = 0
        composeRule.setContent {
            TiebaPureTheme {
                SearchScreen(
                    uiState = SearchUiState(
                        input = "测试",
                        submittedKeyword = "测试",
                        items = emptyList(),
                        hasMore = true,
                        errorMessage = SEARCH_FAILURE_MESSAGE,
                    ),
                    callbacks = SearchCallbacks(),
                    onInputChanged = {},
                    onSubmit = {},
                    onClearQuery = {},
                    onSelectHistory = {},
                    onRemoveHistory = {},
                    onClearHistory = {},
                    onSelectFilter = {},
                    onSelectSort = {},
                    onRefresh = {},
                    onLoadMore = {},
                    onRetry = { retryCalls += 1 },
                )
            }
        }

        composeRule.onAllNodesWithText(SEARCH_FAILURE_MESSAGE).assertCountEquals(1)
        composeRule.onNodeWithTag("search-empty-page-load-more").assertDoesNotExist()
        composeRule.onNodeWithText("重试").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, retryCalls) }
    }

    @Test
    fun searchResultShowsMediaPreview() {
        val thread = ThreadSummary(
            id = 12,
            title = "搜索媒体主题",
            author = UserSummary(1, "u", "作者", ""),
            forumName = "测试",
            forumAvatarUrl = "https://tb1.bdstatic.com/search-forum.jpg",
            replyCount = 0,
            viewCount = 0,
            likeCount = 6,
            blocks = listOf(ContentBlock.Image(ImageContent("https://tiebapic.baidu.com/search.jpg", null, 1, 1, false))),
        )
        composeRule.setContent {
            TiebaPureTheme {
                SearchScreen(
                    uiState = SearchUiState(
                        input = "媒体",
                        submittedKeyword = "媒体",
                        items = listOf(SearchItem.ThreadResult(thread)),
                        hasMore = false,
                    ),
                    callbacks = SearchCallbacks(),
                    onInputChanged = {}, onSubmit = {}, onClearQuery = {}, onSelectHistory = {},
                    onRemoveHistory = {}, onClearHistory = {}, onSelectFilter = {}, onSelectSort = {},
                    onRefresh = {}, onLoadMore = {},
                )
            }
        }

        composeRule.onNodeWithText("搜索媒体主题").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("thread-media-preview-0", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("测试吧").assertIsDisplayed()
        composeRule.onNodeWithText("作者").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("点赞，当前6个赞", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun forumSearchShowsMetadataOpensForumAndHidesThreadSort() {
        var openedForum: Forum? = null
        val forum = Forum(
            id = 7160,
            name = "同济大学",
            displayName = "同济大学吧",
            avatarUrl = "https://example.com/tongji.jpg",
        )
        composeRule.setContent {
            TiebaPureTheme {
                SearchScreen(
                    uiState = SearchUiState(
                        input = "同济",
                        submittedKeyword = "同济",
                        filter = SearchFilter.Forums,
                        items = listOf(
                            SearchItem.ForumResult(
                                SearchForumResult(
                                    forum = forum,
                                    memberCount = 536_000,
                                    postCount = 1_284_000,
                                    introduction = "同济学子和谐有爱的网络大家庭",
                                    isExactMatch = false,
                                ),
                            ),
                        ),
                        hasMore = false,
                    ),
                    callbacks = SearchCallbacks(onOpenForum = { openedForum = it }),
                    onInputChanged = {}, onSubmit = {}, onClearQuery = {}, onSelectHistory = {},
                    onRemoveHistory = {}, onClearHistory = {}, onSelectFilter = {}, onSelectSort = {},
                    onRefresh = {}, onLoadMore = {},
                )
            }
        }

        composeRule.onNodeWithText("主题").assertIsDisplayed()
        composeRule.onNodeWithText("吧").assertIsDisplayed()
        composeRule.onNodeWithText("全部").assertIsDisplayed()
        composeRule.onNodeWithText("最新").assertDoesNotExist()
        composeRule.onNodeWithText("同济大学吧").assertIsDisplayed()
        composeRule.onNodeWithText("53.6 万关注 · 128.4 万帖子").assertIsDisplayed()
        composeRule.onNodeWithText("同济学子和谐有爱的网络大家庭").assertIsDisplayed()
        composeRule.onNodeWithTag("search-forum-7160").performClick()
        composeRule.runOnIdle { assertEquals(forum, openedForum) }
    }

    @Test
    fun forumOnlySearchDoesNotExposeForumFilter() {
        composeRule.setContent {
            TiebaPureTheme {
                SearchScreen(
                    uiState = SearchUiState(
                        scope = SearchScope.ForumOnly(Forum(1, "测试", "测试吧")),
                        input = "关键词",
                        submittedKeyword = "关键词",
                        items = emptyList(),
                        hasMore = false,
                    ),
                    callbacks = SearchCallbacks(),
                    onInputChanged = {}, onSubmit = {}, onClearQuery = {}, onSelectHistory = {},
                    onRemoveHistory = {}, onClearHistory = {}, onSelectFilter = {}, onSelectSort = {},
                    onRefresh = {}, onLoadMore = {},
                )
            }
        }

        composeRule.onNodeWithText("全部").assertIsDisplayed()
        composeRule.onNodeWithText("主题").assertIsDisplayed()
        composeRule.onNodeWithText("吧").assertDoesNotExist()
        composeRule.onNodeWithText("最新").assertIsDisplayed()
    }
}
