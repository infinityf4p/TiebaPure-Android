package dev.infinityf4p.tiebapure.feature.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun LoginRoute(
    viewModel: LoginViewModel,
    onLoggedIn: (dev.infinityf4p.tiebapure.core.model.Account) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    state.account?.let { account -> LaunchedEffect(account) { onLoggedIn(account) } }
    state.errorMessage?.let { message ->
        LaunchedEffect(message) {
            onError(message)
            viewModel.consumeError()
        }
    }
    if (!state.acceptsWebCallbacks) {
        Column(
            modifier = modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            val failure = state.validationError
            if (failure != null) {
                Text(failure)
                Button(onClick = { viewModel.retryLogin(state.attempt.method) }) { Text("重新登录") }
                if (state.attempt.method == LoginMethod.QrCode) {
                    TextButton(onClick = { viewModel.retryLogin(LoginMethod.Account) }) { Text("改用账号登录") }
                }
            } else {
                CircularProgressIndicator()
                Text("正在验证登录")
            }
        }
        return
    }
    val attempt = state.attempt
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compact = maxHeight < 320.dp
        Column(Modifier.fillMaxSize()) {
            LoginMethodPicker(attempt.method, viewModel::startLogin, compact)
            key(attempt) {
                LoginWebPage(
                    method = attempt.method,
                    onCookiesReady = { viewModel.complete(attempt, it) },
                    onError = { viewModel.reportWebError(attempt, it) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
    // CookieManager is shared. Each new page clears it before loading.
    // Clear on leaving the screen, never from a replaced WebView's onRelease.
    DisposableEffect(Unit) {
        onDispose { clearBaiduWebSession() }
    }
}

@Composable
internal fun LoginMethodPicker(
    selected: LoginMethod,
    onStart: (LoginMethod) -> Unit,
    compact: Boolean = false,
) {
    val methods = LoginMethod.entries
    val showQr = selected == LoginMethod.QrCode
    Row(
        Modifier.fillMaxWidth().padding(
            horizontal = if (compact) 8.dp else 16.dp,
            vertical = if (compact) 2.dp else 8.dp,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
            methods.forEachIndexed { index, method ->
                SegmentedButton(
                    selected = selected == method,
                    onClick = { if (selected != method) onStart(method) },
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = SegmentedButtonDefaults.itemShape(index, methods.size),
                ) { Text(method.title) }
            }
        }
        if (showQr && compact) {
            IconButton(onClick = { onStart(LoginMethod.QrCode) }) {
                Icon(Icons.Outlined.Refresh, contentDescription = "刷新二维码")
            }
        }
    }
    if (showQr && !compact) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "用另一台设备的百度 App 扫码",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { onStart(LoginMethod.QrCode) }) { Text("刷新二维码") }
        }
    }
}

@Composable
private fun LoginWebPage(
    method: LoginMethod,
    onCookiesReady: (BaiduLoginCookies) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier,
) {
    var isLoading by remember { mutableStateOf(true) }
    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                secureLoginWebView(
                    context = context,
                    method = method,
                    onLoading = { isLoading = it },
                    onCookiesReady = onCookiesReady,
                    onError = onError,
                ).apply { loadLoginPage(method) }
            },
            onRelease = { view -> view.destroy() },
        )
        if (isLoading) CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
    }
}
