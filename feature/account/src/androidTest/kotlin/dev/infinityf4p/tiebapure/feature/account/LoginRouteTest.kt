package dev.infinityf4p.tiebapure.feature.account

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.Account
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class LoginRouteTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val cookies = BaiduLoginCookies("fixture-id", "fixture-token", "fixture-browser")
    private val account = Account("1", "user", "name", "", "fixture-id", "fixture-token", null, "token")

    @Test
    fun rejectedLoginNeedsAnExplicitRetryBeforeAcceptingMoreCallbacks() {
        var validations = 0
        val model = LoginViewModel(LoginRepository {
            validations += 1
            if (validations == 1) error("登录验证失败")
            account
        })
        composeRule.runOnUiThread { model.complete(cookies) }
        composeRule.waitUntil { model.uiState.value.isValidating.not() }
        composeRule.runOnUiThread { model.complete(cookies) }
        composeRule.runOnIdle { assertEquals(1, validations) }
        composeRule.setContent {
            TiebaPureTheme {
                LoginRoute(model, onLoggedIn = {}, onError = {})
            }
        }
        composeRule.onNodeWithText("登录验证失败").assertIsDisplayed()
        val retry = composeRule.onNodeWithText("重新登录").assertIsDisplayed()
        val click = checkNotNull(retry.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        // Complete the next attempt on the same UI tick, without loading the real login URL.
        composeRule.runOnUiThread {
            check(click())
            model.complete(cookies)
        }
        composeRule.waitUntil { model.uiState.value.account != null }
        assertEquals(2, validations)
        assertEquals(account, model.uiState.value.account)
        composeRule.onNodeWithText("重新登录").assertDoesNotExist()
    }

    @Test
    fun completionAndReleaseBothInvalidatePendingPageWork() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var calls = 0
        composeRule.runOnUiThread {
            val completed = IsolatedLoginWebView(context)
            completed.schedule(0) { calls++ }
            completed.finishAttempt()
            completed.schedule(0) { calls++ }
            completed.destroy()

            val closed = IsolatedLoginWebView(context)
            closed.schedule(0) { calls++ }
            closed.destroy()
            closed.schedule(0) { calls++ }
        }
        composeRule.runOnIdle { assertEquals(0, calls) }
    }

    @Test
    fun lateWebErrorsAndDuplicateCompletionCannotReplaceTheSuccessfulResult() {
        val gate = CompletableDeferred<Account>()
        var validations = 0
        val model = LoginViewModel(LoginRepository {
            validations += 1
            gate.await()
        })
        composeRule.runOnUiThread {
            model.complete(cookies)
            model.complete(cookies)
            gate.complete(account)
        }
        composeRule.waitUntil { model.uiState.value.account != null }
        composeRule.runOnUiThread {
            model.reportWebError("过期回调")
            model.complete(cookies)
        }
        composeRule.runOnIdle {
            assertEquals(1, validations)
            assertEquals(account, model.uiState.value.account)
            assertNull(model.uiState.value.errorMessage)
        }
    }
}
