package dev.infinityf4p.tiebapure.feature.account

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.Account
import dev.infinityf4p.tiebapure.core.model.MessageKind
import dev.infinityf4p.tiebapure.core.model.MessagePage
import dev.infinityf4p.tiebapure.core.model.ThreadSummary
import dev.infinityf4p.tiebapure.core.model.TiebaMessage
import dev.infinityf4p.tiebapure.core.model.UserRelationshipKind
import dev.infinityf4p.tiebapure.core.model.UserRelationshipPage
import dev.infinityf4p.tiebapure.core.model.UserSummary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AccountReaderRoutesTest {
    @get:Rule val rule = createComposeRule()
    private val account = Account("1", "reader", "读者", "", "fixture", "fixture", tbs = "fixture")
    private val user = UserSummary(2, "other", "作者", "")
    private val thread = ThreadSummary(
        id = 99, title = "关注用户的帖子", author = user,
        replyCount = 3, viewCount = 10, blocks = emptyList(),
    )

    @Test
    fun messageRetryAfterFilteredPageKeepsPositionAndTheNextTabStartsAtPageOne() {
        val calls = mutableListOf<Pair<MessageKind, Int>>()
        val message = TiebaMessage("event", MessageKind.Reply, user, 99, 123uL, "回复内容", null, false, isFloorReply = true)
        val model = rule.runOnUiThread {
            MessagesViewModel(account) { kind, page ->
                calls += kind to page
                if (calls.size == 2) error("第二页暂不可用")
                val hidden = kind == MessageKind.Reply && page == 1
                MessagePage(if (hidden || kind == MessageKind.Mention) emptyList() else listOf(message), page, hidden)
            }
        }
        var opened: TiebaMessage? = null
        rule.setContent {
            TiebaPureTheme { MessagesRoute(model, onBack = {}, onLogin = {}, onOpenMessage = { opened = it }) }
        }
        rule.onNodeWithText("继续加载").performClick()
        rule.onNodeWithText("第二页暂不可用").assertIsDisplayed()
        rule.onNodeWithText("重试").performClick()
        rule.runOnIdle { assertEquals(listOf(1, 2, 2), calls.map { it.second }) }
        rule.onNodeWithText("回复内容").performClick()
        rule.runOnIdle { assertEquals(message, opened) }
        rule.onNodeWithText("@我的").performClick()
        rule.onNodeWithText("还没有人@我").assertIsDisplayed()
        rule.onNodeWithText("回复内容").assertDoesNotExist()
        assertEquals(MessageKind.Mention to 1, calls.last())
    }

    @Test
    fun followersRetrySkipsTheAlreadyFilteredPageAndKeepsTheCorrectUser() {
        val calls = mutableListOf<Int>()
        val model = rule.runOnUiThread {
            UserRelationshipsViewModel(user, UserRelationshipKind.Followers) { _, _, page ->
                calls += page
                if (calls.size == 2) error("请求超时")
                UserRelationshipPage(if (page == 1) emptyList() else listOf(user), page, 5, page == 1)
            }
        }
        var opened: UserSummary? = null
        rule.setContent {
            TiebaPureTheme { UserRelationshipsRoute(model, "粉丝", onBack = {}, onOpenUser = { opened = it }) }
        }
        rule.onNodeWithText("继续加载").performClick()
        rule.onNodeWithText("重试").performClick()
        rule.runOnIdle { assertEquals(listOf(1, 2, 2), calls) }
        rule.onNodeWithText("作者").performClick()
        rule.runOnIdle { assertEquals(user, opened) }
        rule.onNodeWithText("已显示 1 位用户").assertIsDisplayed()
    }

    @Test
    fun unavailableUpdatesAreNotReportedAsAnEmptyFeed() {
        val model = rule.runOnUiThread {
            FollowingUpdatesViewModel(account) { page ->
                FollowingUpdatesPage(emptyList(), page, 3, hasMore = false, unavailableUserCount = 3)
            }
        }
        rule.setContent {
            TiebaPureTheme { FollowingUpdatesRoute(model, onBack = {}, onLogin = {}, onOpenThread = {}) }
        }
        rule.onNodeWithText("3 位关注用户的帖子暂时无法加载").assertIsDisplayed()
        rule.onNodeWithText("暂无新帖子").assertDoesNotExist()
        rule.onNodeWithText("刷新").assertIsDisplayed()
    }

    @Test
    fun visibleUpdatesRemainTappableWhileOtherUsersAreUnavailable() {
        var opened: ThreadSummary? = null
        val model = rule.runOnUiThread {
            FollowingUpdatesViewModel(account) { page ->
                FollowingUpdatesPage(listOf(thread), page, 3, hasMore = false, unavailableUserCount = 2)
            }
        }
        rule.setContent {
            TiebaPureTheme { FollowingUpdatesRoute(model, onBack = {}, onLogin = {}, onOpenThread = { opened = it }) }
        }
        rule.onNodeWithText("2 位关注用户的帖子暂时无法加载").assertIsDisplayed()
        rule.onNodeWithText("关注用户的帖子").performClick()
        rule.runOnIdle { assertEquals(thread, opened) }
    }

    @Test
    fun guestCanOpenLoginWithoutSeeingPrivateItems() {
        var loginRequests = 0
        rule.setContent {
            TiebaPureTheme {
                MeScreen(
                    MeUiState(loginStatus = AccountLoginStatus.LoggedOut),
                    onLogin = { loginRequests++ }, onOpen = {}, onSwitchAccount = {},
                    onRemoveAccount = {}, onConsumeAccountActionError = {},
                )
            }
        }
        rule.onNodeWithText("消息").assertDoesNotExist()
        rule.onNodeWithContentDescription("切换或管理账号").assertDoesNotExist()
        rule.onNodeWithText("手机号验证码登录").performClick()
        rule.runOnIdle { assertEquals(1, loginRequests) }
    }

    @Test
    fun removingASecondAccountNeedsConfirmationAndSwitchingWaitsForTheNewIdentity() {
        val saved = listOf(
            SavedAccountSummary("1", "读者", "", true),
            SavedAccountSummary("2", "作者", "", false),
        )
        val state = mutableStateOf(MeUiState(AccountLoginStatus.LoggedIn(account), saved, 2))
        val actions = mutableListOf<String>()
        rule.setContent {
            TiebaPureTheme {
                MeScreen(
                    state.value, onLogin = {}, onOpen = {},
                    onSwitchAccount = { actions.add("switch-$it") },
                    onRemoveAccount = { actions.add("remove-$it") },
                    onConsumeAccountActionError = {},
                )
            }
        }
        rule.onNodeWithContentDescription("切换或管理账号").performClick()
        rule.onNodeWithText("已达到账号上限").assertIsNotEnabled()
        rule.onNodeWithContentDescription("移除作者").performClick()
        rule.onNodeWithText("取消").performClick()
        rule.runOnIdle { assertEquals(emptyList<String>(), actions) }
        rule.onNodeWithText("作者").performClick()
        rule.runOnIdle {
            assertEquals(listOf("switch-2"), actions)
            state.value = state.value.copy(switchingAccountId = "2")
        }
        rule.onNodeWithText("完成").assertIsNotEnabled()
        rule.runOnIdle {
            state.value = state.value.copy(
                switchingAccountId = null,
                loginStatus = AccountLoginStatus.LoggedIn(account.copy(uid = "2", displayName = "作者")),
                savedAccounts = saved.map { it.copy(isActive = it.id == "2") },
            )
        }
        rule.onNodeWithText("切换账号").assertDoesNotExist()
        rule.onNodeWithText("UID 2").assertIsDisplayed()
        rule.onNodeWithContentDescription("切换或管理账号").performClick()
        rule.onNodeWithContentDescription("移除读者").performClick()
        rule.onNodeWithText("移除").performClick()
        rule.runOnIdle { assertEquals(listOf("switch-2", "remove-1"), actions) }
    }
}
