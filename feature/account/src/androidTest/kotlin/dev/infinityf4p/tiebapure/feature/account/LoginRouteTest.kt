package dev.infinityf4p.tiebapure.feature.account

import android.webkit.CookieManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.platform.app.InstrumentationRegistry
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.Account
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

class LoginRouteTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val cookies = BaiduLoginCookies("fixture-id", "fixture-token", "fixture-browser")
    private val account = Account("1", "user", "name", "", "fixture-id", "fixture-token", null, "token")

    @Test
    fun changingMethodsAndRefreshingIgnoreAllPreviousAttempts() {
        var validations = 0
        val model = LoginViewModel(LoginRepository {
            validations++
            account
        })
        composeRule.setContent {
            TiebaPureTheme {
                val state = model.uiState.collectAsState().value
                Column { LoginMethodPicker(state.attempt.method, model::startLogin) }
            }
        }
        val accountButton = composeRule.onNodeWithText("账号登录")
        val qrButton = composeRule.onNodeWithText("扫码登录")
        val refresh = composeRule.onNodeWithText("刷新二维码")
        accountButton.assertIsSelected()
        refresh.assertDoesNotExist()
        val original = model.uiState.value.attempt
        qrButton.performClick()
        qrButton.assertIsSelected()
        val firstScan = model.uiState.value.attempt
        qrButton.performClick()
        composeRule.runOnIdle { assertSame(firstScan, model.uiState.value.attempt) }
        refresh.assertIsDisplayed().performClick()
        val refreshed = composeRule.runOnIdle { model.uiState.value.attempt }
        assertNotSame(firstScan, refreshed)
        accountButton.performClick()
        accountButton.assertIsSelected()
        refresh.assertDoesNotExist()
        val active = model.uiState.value.attempt
        composeRule.runOnIdle {
            for (obsolete in listOf(original, firstScan, refreshed)) {
                model.reportWebError(obsolete, "过期回调")
                model.complete(obsolete, cookies)
            }
            assertSame(active, model.uiState.value.attempt)
            assertNull(model.uiState.value.errorMessage)
            assertEquals(0, validations)
            model.complete(active, cookies)
        }
        composeRule.waitUntil { model.uiState.value.account != null }
        assertEquals(1, validations)
    }

    @Test
    fun compactLayoutKeepsAnAccessibleRefreshButton() {
        var refreshes = 0
        composeRule.setContent {
            TiebaPureTheme {
                LoginMethodPicker(LoginMethod.QrCode, onStart = {
                    assertEquals(LoginMethod.QrCode, it)
                    refreshes++
                }, compact = true)
            }
        }
        composeRule.onNodeWithText("扫码登录").assertIsSelected()
        composeRule.onNodeWithContentDescription("刷新二维码").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, refreshes) }
    }

    @Test
    fun qrWebViewWaitsForTiebaCompletionBeforeValidatingOnce() {
        val pageHeight = mutableStateOf(164.dp)
        val loaded = AtomicInteger()
        val validated = AtomicInteger()
        var error: String? = null
        var result: BaiduLoginCookies? = null
        lateinit var page: IsolatedLoginWebView
        // Local documents with synthetic cookies exercise WebView callbacks.
        // Block network loads before the first document is installed.
        fun loadFixture(url: String) {
            val html = """
                <!doctype html><html><head></head><body><style>
                    body { margin:0 }
                    #wrapper, #content, .login-container { width:980px }
                    .login-form { width:356px; height:431px; float:right }
                    .tang-pass-qrcode-img { width:138px; height:138px; margin:107px auto }
                </style>
                <div id="wrapper"><div id="content"><div class="login-container">
                    <div class="login-form"><div class="tang-pass-qrcode-img"></div></div>
                </div></div></div></body></html>
            """.trimIndent()
            page.loadDataWithBaseURL(url, html, "text/html", "UTF-8", null)
        }
        composeRule.setContent {
            AndroidView(
                modifier = Modifier.requiredSize(320.dp, pageHeight.value),
                factory = { context ->
                    page = secureLoginWebView(
                        context = context,
                        method = LoginMethod.QrCode,
                        onLoading = { loading -> if (!loading) loaded.incrementAndGet() },
                        onCookiesReady = {
                            result = it
                            validated.incrementAndGet()
                        },
                        onError = { error = it },
                    )
                    page.settings.blockNetworkLoads = true
                    page
                },
                onRelease = { it.destroy() },
            )
        }
        try {
            composeRule.runOnIdle {
                val manager = CookieManager.getInstance()
                manager.removeAllCookies {
                    val url = LoginBoundary.completionUrl
                    manager.setCookie(url, "BDUSS=fixture-id; Secure; HttpOnly; Path=/") {
                        manager.setCookie(url, "STOKEN=fixture-token; Secure; HttpOnly; Path=/") {
                            loadFixture(LoginBoundary.qrLoginUrl)
                        }
                    }
                }
            }
            composeRule.waitUntil(10_000) { loaded.get() > 0 }
            // Reproduce a landscape WebView on a 320 dp phone. Read only
            // the dimensions of the local placeholder, with networking off.
            fun awaitLayout(script: String) {
                val fits = AtomicBoolean()
                composeRule.waitUntil(5_000) {
                    composeRule.runOnUiThread {
                        page.evaluateJavascript(script) { fits.set(it == "true") }
                    }
                    fits.get()
                }
            }
            val compactLayout = """
                (function () {
                  var r = document.querySelector('.tang-pass-qrcode-img').getBoundingClientRect();
                  return r.left >= 4 && r.right <= 316 && r.top >= 4 && r.bottom <= 160;
                })();
            """.trimIndent()
            awaitLayout(compactLayout)
            composeRule.runOnIdle { pageHeight.value = 640.dp }
            awaitLayout(
                """
                (function () {
                  var r = document.querySelector('.login-form').getBoundingClientRect();
                  var h = window.visualViewport ? visualViewport.height : innerHeight;
                  return h > 600 && Math.abs(r.top + r.bottom - h) < 4;
                })();
                """.trimIndent(),
            )
            composeRule.runOnIdle { pageHeight.value = 164.dp }
            awaitLayout(compactLayout)
            composeRule.runOnIdle {
                assertEquals(0, validated.get())
                assertNull(error)
                loadFixture(LoginBoundary.completionUrl)
            }
            composeRule.waitUntil(10_000) { validated.get() > 0 }
            composeRule.runOnIdle {
                assertEquals(1, validated.get())
                assertEquals(BaiduLoginCookies("fixture-id", "fixture-token", null), result)
                assertEquals(false, page.acceptsCallbacks)
                assertNull(error)
            }
        } finally {
            composeRule.runOnUiThread { clearBaiduWebSession() }
        }
    }

    @Test
    fun failedScanKeepsMethodButRejectsLateConfirmationAfterRetry() {
        var validations = 0
        val gate = CompletableDeferred<Account>()
        val model = LoginViewModel(LoginRepository {
            validations++
            if (validations == 1) gate.await() else account
        })
        model.startLogin(LoginMethod.QrCode)
        val first = model.uiState.value.attempt
        composeRule.runOnUiThread {
            model.complete(first, cookies)
            model.startLogin(LoginMethod.Account)
            assertSame(first, model.uiState.value.attempt)
            gate.completeExceptionally(IllegalArgumentException("验证失败"))
        }
        composeRule.waitUntil { model.uiState.value.validationError != null }
        composeRule.runOnUiThread {
            model.retryLogin(first.method)
            val current = model.uiState.value.attempt
            assertNotSame(first, current)
            assertEquals(LoginMethod.QrCode, current.method)
            model.complete(first, cookies)
            assertEquals(1, validations)
            model.complete(current, cookies)
        }
        composeRule.waitUntil { model.uiState.value.account != null }
        assertEquals(2, validations)
    }

    @Test
    fun failedScanCanSwitchToAccountLoginWithoutLeavingTheRoute() {
        var validations = 0
        val model = LoginViewModel(LoginRepository {
            if (++validations == 1) error("登录验证失败")
            account
        })
        model.startLogin(LoginMethod.QrCode)
        val first = model.uiState.value.attempt
        composeRule.runOnUiThread { model.complete(first, cookies) }
        composeRule.waitUntil { model.uiState.value.validationError != null }
        composeRule.setContent { TiebaPureTheme { LoginRoute(model, onLoggedIn = {}, onError = {}) } }
        val fallback = composeRule.onNodeWithText("改用账号登录").assertIsDisplayed()
        val click = checkNotNull(fallback.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        composeRule.runOnUiThread {
            check(click())
            val next = model.uiState.value.attempt
            assertEquals(LoginMethod.Account, next.method)
            model.complete(first, cookies)
            model.complete(next, cookies)
        }
        composeRule.waitUntil { model.uiState.value.account != null }
        assertEquals(2, validations)
    }

    @Test
    fun rejectedLoginNeedsAnExplicitRetryBeforeAcceptingMoreCallbacks() {
        var validations = 0
        val model = LoginViewModel(LoginRepository {
            validations += 1
            if (validations == 1) error("登录验证失败")
            account
        })
        composeRule.runOnUiThread { model.complete(model.uiState.value.attempt, cookies) }
        composeRule.waitUntil { model.uiState.value.isValidating.not() }
        composeRule.runOnUiThread { model.complete(model.uiState.value.attempt, cookies) }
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
            model.complete(model.uiState.value.attempt, cookies)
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
            model.complete(model.uiState.value.attempt, cookies)
            model.complete(model.uiState.value.attempt, cookies)
            gate.complete(account)
        }
        composeRule.waitUntil { model.uiState.value.account != null }
        composeRule.runOnUiThread {
            model.reportWebError(model.uiState.value.attempt, "过期回调")
            model.complete(model.uiState.value.attempt, cookies)
        }
        composeRule.runOnIdle {
            assertEquals(1, validations)
            assertEquals(account, model.uiState.value.account)
            assertNull(model.uiState.value.errorMessage)
        }
    }
}
