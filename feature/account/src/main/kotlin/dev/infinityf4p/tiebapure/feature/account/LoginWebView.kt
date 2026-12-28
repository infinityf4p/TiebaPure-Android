package dev.infinityf4p.tiebapure.feature.account

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

@SuppressLint("SetJavaScriptEnabled")
internal fun secureLoginWebView(
    context: Context,
    method: LoginMethod,
    onLoading: (Boolean) -> Unit,
    onCookiesReady: (BaiduLoginCookies) -> Unit,
    onError: (String) -> Unit,
): IsolatedLoginWebView {
    val cookies = CookieManager.getInstance().apply { setAcceptCookie(true) }
    return IsolatedLoginWebView(context).apply {
        settings.javaScriptEnabled = true
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setSupportMultipleWindows(false)
        settings.userAgentString = ANDROID_LOGIN_USER_AGENT
        if (method == LoginMethod.QrCode) {
            settings.useWideViewPort = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
        }
        cookies.setAcceptThirdPartyCookies(this, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) settings.safeBrowsingEnabled = true

        webViewClient = object : WebViewClient() {
            private var isRecoveringBlockedNavigation = false
            private var isCompletingTrustedPage = false

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                handleNavigation(view, request.url.toString(), request.isForMainFrame)

            @Deprecated("Compatibility for API 23")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                handleNavigation(view, url, isMainFrame = true)

            private fun handleNavigation(view: WebView, raw: String, isMainFrame: Boolean): Boolean {
                if (!acceptsCallbacks) return true
                if (!isMainFrame) return LoginBoundary.isCompletionUrl(raw) || !LoginBoundary.isAllowedUrl(raw)
                if (LoginBoundary.isCompletionUrl(raw)) {
                    // If STOKEN has not landed yet, let the trusted completion
                    // page load so its own cookie exchange can finish.
                    return complete(view)
                }
                if (LoginBoundary.isAllowedUrl(raw)) return false
                if (LoginBoundary.isExternalAppRedirect(raw)) {
                    if (!isRecoveringBlockedNavigation) {
                        isRecoveringBlockedNavigation = true
                        recoverAfterBlockedRedirect(view, BLOCKED_REDIRECT_COOKIE_RETRIES)
                    }
                } else {
                    onError("登录页面尝试打开不受信任的地址，已阻止。")
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (acceptsCallbacks) onLoading(true)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!acceptsCallbacks) return
                if (method == LoginMethod.QrCode && url == LoginBoundary.qrLoginUrl) {
                    view.evaluateJavascript(qrPageLayout, null)
                }
                onLoading(false)
                if (LoginBoundary.isCompletionUrl(url) && !complete(view) && !isCompletingTrustedPage) {
                    isCompletingTrustedPage = true
                    completeAfterTrustedPage(view, COMPLETION_COOKIE_RETRIES)
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (acceptsCallbacks && request.isForMainFrame) {
                    onLoading(false)
                    onError("登录页面加载失败，请检查网络后重试。")
                }
            }

            private fun complete(view: WebView): Boolean {
                if (!acceptsCallbacks) return true
                val headers = COOKIE_ORIGINS.map(cookies::getCookie)
                val extracted = LoginBoundary.extractCookies(headers) ?: return false
                finishAttempt()
                isRecoveringBlockedNavigation = false
                isCompletingTrustedPage = false
                view.stopLoading()
                onCookiesReady(extracted)
                return true
            }

            private fun completeAfterTrustedPage(view: WebView, remainingRetries: Int) {
                if (complete(view)) return
                if (remainingRetries > 0) {
                    schedule(COMPLETION_COOKIE_RETRY_MILLIS) {
                        completeAfterTrustedPage(view, remainingRetries - 1)
                    }
                } else {
                    isCompletingTrustedPage = false
                    onError("登录页面已返回，但登录凭据不完整，请重试。")
                }
            }

            private fun recoverAfterBlockedRedirect(view: WebView, remainingRetries: Int) {
                val headers = COOKIE_ORIGINS.map(cookies::getCookie)
                if (LoginBoundary.hasPrimaryLoginCookie(headers)) {
                    isRecoveringBlockedNavigation = false
                    view.stopLoading()
                    view.loadUrl(LoginBoundary.completionUrl)
                    return
                }
                if (remainingRetries > 0) {
                    schedule(BLOCKED_REDIRECT_COOKIE_RETRY_MILLIS) {
                        recoverAfterBlockedRedirect(view, remainingRetries - 1)
                    }
                } else {
                    isRecoveringBlockedNavigation = false
                    onError("登录跳转已被拦截，但尚未取得登录凭据，请重试。")
                }
            }
        }
    }
}

internal class IsolatedLoginWebView(context: Context) : WebView(context) {
    private val pending = Handler(Looper.getMainLooper())
    var acceptsCallbacks = true
        private set

    fun loadLoginPage(method: LoginMethod) {
        clearBaiduWebSession {
            schedule(0) { loadUrl(method.url) }
        }
    }

    fun schedule(delayMillis: Long, action: () -> Unit) {
        if (acceptsCallbacks) pending.postDelayed(action, delayMillis)
    }

    fun finishAttempt() {
        acceptsCallbacks = false
        pending.removeCallbacksAndMessages(null)
    }

    override fun destroy() {
        finishAttempt()
        webViewClient = WebViewClient()
        stopLoading()
        clearHistory()
        removeAllViews()
        super.destroy()
    }
}

fun clearBaiduWebSession(onComplete: (() -> Unit)? = null) {
    CookieManager.getInstance().removeAllCookies {
        CookieManager.getInstance().flush()
        onComplete?.invoke()
    }
    WebView.clearClientCertPreferences(null)
}

private const val ANDROID_LOGIN_USER_AGENT = "Mozilla/5.0 (Linux; Android 13; Mobile) " +
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

// Reflow the desktop card without reading the form or QR image. Baidu
// handles expiry and confirmation. Legacy WebView aligns to the top edge,
// so keep a small white margin around the image on short screens.
private val qrPageLayout = """
    (function () {
      if (window !== window.top || location.origin !== 'https://passport.baidu.com' ||
          location.pathname !== '/v2/' || location.search.split('&')[0] !== '?login') return;
      var card = document.querySelector('.login-container .login-form');
      if (!card) return;
      var viewport = document.querySelector('meta[name="viewport"]') || document.createElement('meta');
      viewport.name = 'viewport';
      viewport.content = 'width=device-width, initial-scale=1, shrink-to-fit=no';
      if (!viewport.parentElement) document.head.appendChild(viewport);
      var style = document.createElement('style');
      style.textContent =
        'body #wrapper, #wrapper #head, #wrapper #content, #content .login-container {width:100%; margin:0; left:0}' +
        '#content {background:none; padding:0; order:-1}' +
        '#wrapper {display:flex; flex-direction:column}' +
        '#content .login-container {min-height:100vh; display:flex; justify-content:center; align-items:center}' +
        '#content .login-form {flex:none; float:none}' +
        '#foot {position:static; margin:0 auto}';
      document.head.appendChild(style);
      function center() {
        var height = window.visualViewport ? window.visualViewport.height : window.innerHeight;
        // Android WebView can resolve 100vh to zero when it replaces the desktop viewport.
        card.parentElement.style.minHeight = height > card.offsetHeight ? Math.floor(height) + 'px' : '';
        if (height >= 350) {
          window.scrollTo(0, 0);
          return;
        }
        var code = card.querySelector('.tang-pass-qrcode-img');
        if (!code || !code.offsetHeight) return;
        code.scrollIntoView({block: 'center', inline: 'center'});
        if (!window.visualViewport) {
          window.scrollBy(0, -12);
        } else {
          // Center within the visible area even when the layout viewport is scaled.
          var bounds = code.getBoundingClientRect();
          window.scrollBy(0, Math.round((bounds.top + bounds.bottom - height) / 2));
        }
      }
      requestAnimationFrame(center);
      window.addEventListener('load', center);
      window.addEventListener('resize', center);
    })();
""".trimIndent()

private val COOKIE_ORIGINS = listOf(
    "https://baidu.com/",
    "https://wappass.baidu.com/",
    "https://passport.baidu.com/",
    "https://tieba.baidu.com/",
    "https://tiebac.baidu.com/",
)

private const val BLOCKED_REDIRECT_COOKIE_RETRIES = 4
private const val BLOCKED_REDIRECT_COOKIE_RETRY_MILLIS = 200L
private const val COMPLETION_COOKIE_RETRIES = 4
private const val COMPLETION_COOKIE_RETRY_MILLIS = 200L
