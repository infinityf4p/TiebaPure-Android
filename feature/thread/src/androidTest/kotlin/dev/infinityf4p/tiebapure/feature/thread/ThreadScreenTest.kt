package dev.infinityf4p.tiebapure.feature.thread

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.ContentBlock
import dev.infinityf4p.tiebapure.core.model.Forum
import dev.infinityf4p.tiebapure.core.model.ImageContent
import dev.infinityf4p.tiebapure.core.model.Post
import dev.infinityf4p.tiebapure.core.model.Subpost
import dev.infinityf4p.tiebapure.core.model.ThreadPage
import dev.infinityf4p.tiebapure.core.model.ThreadSummary
import dev.infinityf4p.tiebapure.core.model.UserSummary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ThreadScreenTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun disabledCapabilitiesRemoveWriteEntrancesButKeepReadOnlyMetadata() {
        val parent = replyPost(
            id = 2uL,
            floor = 2,
            previewSubposts = listOf(subpost(21uL)),
            subpostCount = 2,
        )
        val state = threadState(
            posts = listOf(parent),
            subposts = SubpostUiState(
                parent = parent,
                items = listOf(subpost(21uL)),
                hasMore = false,
                isLoading = false,
            ),
        )

        composeRule.setContent {
            TiebaPureTheme {
                TestThreadScreen(
                    state = state,
                    capabilities = ThreadCapabilities(
                        canReply = false,
                        canLike = false,
                        canCollect = false,
                    ),
                )
            }
        }

        composeRule.onNodeWithTag("thread-reply-bar").assertDoesNotExist()
        composeRule.onNodeWithTag("thread-collect-action").assertDoesNotExist()
        composeRule.onNodeWithTag("thread-reply-settings").assertDoesNotExist()
        composeRule.onNodeWithText("回帖设置").assertDoesNotExist()
        composeRule.onAllNodesWithTag("thread-metadata-reply", useUnmergedTree = true)
            .assertCountEquals(0)
        composeRule.onAllNodesWithTag("thread-like-action", useUnmergedTree = true)
            .assertAll(hasClickAction().not())
        composeRule.onAllNodesWithTag("thread-post-body-${parent.id}", useUnmergedTree = true)
            .assertAll(hasClickAction().not())
        composeRule.onAllNodesWithTag("thread-subpost-body-21", useUnmergedTree = true)
            .assertAll(hasClickAction().not())
        composeRule.onAllNodesWithText("北京", substring = true)
            .assertCountEquals(4)
    }

    @Test
    fun unnumberedRepliesCanReachTheLastChildAfterAShortFirstPage() {
        val children = (1..35).map { subpost((4_000 - it).toULong()).copy(floor = 0) }
        val parent = replyPost(9uL, 9, children.take(4), subpostCount = 35)
        val loaded = mutableStateOf(false)
        composeRule.setContent {
            TiebaPureTheme {
                val nested = SubpostUiState(
                    parent = parent,
                    items = if (loaded.value) children else children.take(29),
                    currentPage = if (loaded.value) 2 else 1,
                    hasMore = !loaded.value,
                    isLoading = false,
                )
                TestThreadScreen(
                    state = threadState(posts = listOf(parent), subposts = nested),
                    onLoadMoreSubposts = { loaded.value = true },
                )
            }
        }
        composeRule.onNodeWithText("9楼的回复（35条）").assertIsDisplayed()
        val list = composeRule.onNode(
            hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("thread-content")).not(),
        )
        // Expand the initially half-height sheet before jumping to its end.
        list.performTouchInput { swipeUp() }
        list.performScrollToKey("nested-footer")
        composeRule.onNodeWithText("加载更多回复").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(true, loaded.value) }
        list.performScrollToKey("nested-footer")
        composeRule.onNodeWithTag("thread-subpost-body-3965", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("加载更多回复").assertDoesNotExist()
    }

    @Test
    fun onlineThreadCanOpenSettingsWithoutEnablingRepliesOrShowingComposer() {
        var visits = 0
        composeRule.setContent {
            TiebaPureTheme {
                TestThreadScreen(
                    state = threadState(),
                    capabilities = ThreadCapabilities(canReply = false),
                    onOpenReplySettings = { visits++ },
                )
            }
        }
        composeRule.onNodeWithTag("thread-reply-bar").assertDoesNotExist()
        composeRule.onNodeWithTag("thread-reply-settings").performScrollTo().performClick()
        composeRule.onNodeWithText("回帖设置").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(2, visits) }
    }

    @Test
    fun forumTitleUsesForumAvatarAndInvokesNavigationCallback() {
        var selectedForum: Forum? = null
        val state = threadState()
        composeRule.setContent {
            TiebaPureTheme {
                TestThreadScreen(state = state, onForumClick = { selectedForum = it })
            }
        }

        composeRule.onNodeWithTag("thread-forum-title")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(48.dp)
            .performClick()

        composeRule.runOnIdle { assertEquals(state.page?.forum, selectedForum) }
    }

    @Test
    fun shareActionRemainsAvailableInReadOnlyModeAndInvokesCallback() {
        var shareCalls = 0
        composeRule.setContent {
            TiebaPureTheme {
                TestThreadScreen(
                    state = threadState(),
                    capabilities = ThreadCapabilities(
                        canReply = false,
                        canLike = false,
                        canCollect = false,
                    ),
                    onShare = { shareCalls += 1 },
                )
            }
        }

        composeRule.onNodeWithTag("thread-share-action")
            .assertIsDisplayed()
            .performClick()

        composeRule.runOnIdle { assertEquals(1, shareCalls) }
    }

    @Test
    fun localSaveActionUsesDedicatedToolbarControl() {
        var saveCalls = 0
        composeRule.setContent {
            TiebaPureTheme {
                TestThreadScreen(
                    state = threadState(),
                    onSave = { saveCalls += 1 },
                )
            }
        }

        composeRule.onNodeWithTag("thread-save-action")
            .assertIsDisplayed()
            .performClick()

        composeRule.runOnIdle { assertEquals(1, saveCalls) }
    }

    @Test
    fun resolvedEmptyReplyListShowsTerminalMessage() {
        composeRule.setContent {
            TiebaPureTheme { TestThreadScreen(state = threadState(posts = emptyList())) }
        }

        composeRule.onNodeWithText("没有更多回复了")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun cachedErrorFooterUsesRetryInsteadOfPagination() {
        var retryCalls = 0
        var loadMoreCalls = 0
        composeRule.setContent {
            TiebaPureTheme {
                TestThreadScreen(
                    state = threadState().copy(errorMessage = "刷新失败"),
                    onLoadMore = { loadMoreCalls += 1 },
                    onRetry = { retryCalls += 1 },
                )
            }
        }

        composeRule.onNodeWithText("加载失败，点击重试")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.runOnIdle {
            assertEquals(1, retryCalls)
            assertEquals(0, loadMoreCalls)
        }
    }

    @Test
    fun openAllRepliesKeepsCompactVisualWithinFortyEightDpTouchTarget() {
        val parent = replyPost(
            id = 2uL,
            floor = 2,
            previewSubposts = listOf(subpost(21uL)),
            subpostCount = 2,
        )
        composeRule.setContent {
            TiebaPureTheme { TestThreadScreen(state = threadState(posts = listOf(parent))) }
        }

        composeRule.onNodeWithTag("thread-subpost-open-all", useUnmergedTree = true)
            .performScrollTo()
            .assertHeightIsEqualTo(48.dp)
        composeRule.onNodeWithTag("thread-subpost-open-all-visual", useUnmergedTree = true)
            .assertHeightIsEqualTo(30.dp)
    }

    @Test
    fun nestedImageWithMissingCountStillShowsPreviewAndAction() {
        val image = ContentBlock.Image(ImageContent(null, null, 100, 100, false))
        val parent = replyPost(2uL, 2, listOf(subpost(21uL).copy(blocks = listOf(image))), subpostCount = 0)
        composeRule.setContent {
            TiebaPureTheme { TestThreadScreen(state = threadState(posts = listOf(parent))) }
        }
        composeRule.onNodeWithTag("thread-subpost-preview-media", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("查看全部1条回复").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun opensRepliesEvenIfTheServerOmittedPreviews() {
        val parent = replyPost(2uL, 2, subpostCount = 7)
        var opened: ULong? = null
        composeRule.setContent {
            TiebaPureTheme {
                TestThreadScreen(state = threadState(posts = listOf(parent)), onOpenSubposts = { opened = it.id })
            }
        }
        composeRule.onNodeWithText("查看全部7条回复").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(parent.id, opened) }
    }

    @Test
    fun oneNestedReplyCanOpenDetails() = assertNestedRepliesCanOpenDetails(1)

    @Test
    fun twoNestedRepliesCanOpenDetails() = assertNestedRepliesCanOpenDetails(2)

    @Test
    fun threeNestedRepliesCanOpenDetails() = assertNestedRepliesCanOpenDetails(3)

    private fun assertNestedRepliesCanOpenDetails(count: Int) {
        val parent = replyPost(
            id = 2uL,
            floor = 2,
            previewSubposts = (1..count).map { index -> subpost(index.toULong()) },
        )
        var openedPostId: ULong? = null
        composeRule.setContent {
            TiebaPureTheme {
                TestThreadScreen(
                    state = threadState(posts = listOf(parent)),
                    onOpenSubposts = { openedPostId = it.id },
                )
            }
        }

        composeRule.onNodeWithText("查看全部${count}条回复")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.runOnIdle { assertEquals(parent.id, openedPostId) }
    }

    @Test
    fun replyDisabledContentReachesThreadSafeAreaBottomWithoutGrayInsetStrip() {
        composeRule.setContent {
            TiebaPureTheme {
                TestThreadScreen(
                    state = threadState(),
                    capabilities = ThreadCapabilities(canReply = false),
                )
            }
        }

        val screenBottom = composeRule.onNodeWithTag("thread-screen")
            .fetchSemanticsNode().boundsInRoot.bottom
        val contentBottom = composeRule.onNodeWithTag("thread-content")
            .fetchSemanticsNode().boundsInRoot.bottom

        assertEquals(screenBottom, contentBottom, 0.5f)
        composeRule.onNodeWithTag("thread-bottom-bar").assertDoesNotExist()
    }

    @Test
    fun replyEnabledBottomBarOwnsTheSafeAreaBottomWithoutExtraInset() {
        composeRule.setContent {
            TiebaPureTheme {
                TestThreadScreen(
                    state = threadState(),
                    capabilities = ThreadCapabilities(canReply = true),
                )
            }
        }

        val screenBottom = composeRule.onNodeWithTag("thread-screen")
            .fetchSemanticsNode().boundsInRoot.bottom
        val contentBottom = composeRule.onNodeWithTag("thread-content")
            .fetchSemanticsNode().boundsInRoot.bottom
        val bottomBarBounds = composeRule.onNodeWithTag("thread-bottom-bar")
            .fetchSemanticsNode().boundsInRoot

        assertEquals(screenBottom, bottomBarBounds.bottom, 0.5f)
        assertEquals(contentBottom, bottomBarBounds.top, 0.5f)
    }
}

@androidx.compose.runtime.Composable
private fun TestThreadScreen(
    state: ThreadUiState,
    capabilities: ThreadCapabilities = ThreadCapabilities(),
    onForumClick: ((Forum) -> Unit)? = null,
    onLoadMore: () -> Unit = {},
    onRetry: () -> Unit = {},
    onShare: () -> Unit = {},
    onOpenReplySettings: (() -> Unit)? = null,
    onSave: (() -> Unit)? = null,
    onOpenSubposts: (Post) -> Unit = {},
    onLoadMoreSubposts: () -> Unit = {},
) {
    ThreadScreen(
        state = state,
        capabilities = capabilities,
        onBack = {},
        onForumClick = onForumClick,
        onRefresh = {},
        onLoadMore = onLoadMore,
        onRetry = onRetry,
        onSort = {},
        onOnlyAuthor = {},
        onReply = {},
        onUserClick = {},
        onLinkClick = {},
        onShare = onShare,
        onOpenReplySettings = onOpenReplySettings,
        onSave = onSave,
        onOpenSubposts = onOpenSubposts,
        onCloseSubposts = {},
        onLoadMoreSubposts = onLoadMoreSubposts,
        onRetrySubposts = {},
        onToggleThreadLike = {},
        onTogglePostLike = {},
        onToggleSubpostLike = {},
        onToggleCollection = {},
        onReadingPositionChanged = {},
        onReadingPositionRestored = {},
        onActionErrorShown = {},
        onDownloadImage = {},
    )
}

private val author = UserSummary(
    id = 1,
    name = "author",
    displayName = "作者",
    portrait = "",
    ipAddress = "IP属地：北京",
)

private fun threadState(
    posts: List<Post> = emptyList(),
    subposts: SubpostUiState? = null,
): ThreadUiState {
    val mainPost = replyPost(id = 1uL, floor = 1)
    val thread = ThreadSummary(
        id = 7,
        forumId = 8,
        title = "测试帖子",
        author = author,
        forumName = "测试",
        replyCount = posts.size,
        viewCount = 10,
        likeCount = 3,
        firstPostId = mainPost.id,
        blocks = mainPost.blocks,
    )
    val page = ThreadPage(
        thread = thread,
        forum = Forum(8, "测试", "测试吧"),
        mainPost = mainPost,
        posts = posts,
        currentPage = 1,
        totalPage = 1,
        hasMore = false,
    )
    return ThreadUiState(
        page = page,
        posts = posts,
        isInitialLoading = false,
        subposts = subposts,
    )
}

private fun replyPost(
    id: ULong,
    floor: Int,
    previewSubposts: List<Subpost> = emptyList(),
    subpostCount: Int = previewSubposts.size,
) = Post(
    id = id,
    threadId = 7,
    floor = floor,
    author = author,
    ipAddress = "IP属地：北京",
    createdAtEpochSeconds = 1_700_000_000,
    blocks = listOf(ContentBlock.Text("正文")),
    subpostCount = subpostCount,
    likeCount = 2,
    previewSubposts = previewSubposts,
)

private fun subpost(id: ULong) = Subpost(
    id = id,
    floor = 1,
    author = author,
    ipAddress = "IP属地：北京",
    blocks = listOf(ContentBlock.Text("楼中楼正文")),
    createdAtEpochSeconds = 1_700_000_000,
    likeCount = 1,
)
