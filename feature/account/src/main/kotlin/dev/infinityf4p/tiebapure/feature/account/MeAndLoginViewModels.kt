package dev.infinityf4p.tiebapure.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.infinityf4p.tiebapure.core.model.Account
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface AccountLoginStatus {
    data object Loading : AccountLoginStatus
    data object LoggedOut : AccountLoginStatus
    data class LoggedIn(val account: Account) : AccountLoginStatus
    data class Failed(val message: String) : AccountLoginStatus
}

data class MeUiState(
    val loginStatus: AccountLoginStatus = AccountLoginStatus.Loading,
    val savedAccounts: List<SavedAccountSummary> = emptyList(),
    val maximumSavedAccountCount: Int = 0,
    val visibleHistoryCount: Int = 0,
    val isLoggingOut: Boolean = false,
    val switchingAccountId: String? = null,
    val removingAccountId: String? = null,
    val accountActionErrorMessage: String? = null,
) {
    val account: Account?
        get() = (loginStatus as? AccountLoginStatus.LoggedIn)?.account

    val isAccountActionInProgress: Boolean
        get() = isLoggingOut || switchingAccountId != null || removingAccountId != null

    val canAddAccount: Boolean
        get() = maximumSavedAccountCount > 0 && savedAccounts.size < maximumSavedAccountCount
}

class MeViewModel internal constructor(
    private val repository: MeRepository,
    coroutineScope: CoroutineScope?,
) : ViewModel() {
    constructor(repository: MeRepository) : this(repository, coroutineScope = null)

    private val _uiState = MutableStateFlow(MeUiState())
    val uiState: StateFlow<MeUiState> = _uiState.asStateFlow()
    private val modelScope = coroutineScope ?: viewModelScope

    init {
        modelScope.launch {
            repository.session.catch { error ->
                if (error is CancellationException) throw error
                _uiState.update {
                    it.copy(
                        loginStatus = AccountLoginStatus.Failed(error.accountReadableMessage()),
                        savedAccounts = emptyList(),
                        maximumSavedAccountCount = 0,
                    )
                }
            }.collect { session ->
                _uiState.update {
                    it.copy(
                        loginStatus = session.activeAccount
                            ?.let(AccountLoginStatus::LoggedIn)
                            ?: AccountLoginStatus.LoggedOut,
                        savedAccounts = session.savedAccounts,
                        maximumSavedAccountCount = session.maximumSavedAccountCount,
                    )
                }
            }
        }
        // History is an optional badge. A delayed or broken Room query must
        // never hide the account switcher or terminate session observation.
        modelScope.launch {
            repository.browsingHistory.catch { error ->
                if (error is CancellationException) throw error
                emit(emptyList())
            }.collect { history ->
                _uiState.update { it.copy(visibleHistoryCount = history.size) }
            }
        }
    }

    fun logout() = runAccountAction(loggingOut = true) { repository.logout() }

    fun switchAccount(accountId: String) {
        if (_uiState.value.savedAccounts.none { it.id == accountId && !it.isActive }) return
        runAccountAction(switchingId = accountId) { repository.switchAccount(accountId) }
    }

    fun removeAccount(accountId: String) {
        if (_uiState.value.savedAccounts.none { it.id == accountId }) return
        runAccountAction(removingId = accountId) { repository.removeAccount(accountId) }
    }

    private fun runAccountAction(
        loggingOut: Boolean = false,
        switchingId: String? = null,
        removingId: String? = null,
        action: suspend () -> Unit,
    ) {
        _uiState.update {
            if (it.isAccountActionInProgress) return
            it.copy(
                isLoggingOut = loggingOut,
                switchingAccountId = switchingId,
                removingAccountId = removingId,
                accountActionErrorMessage = null,
            )
        }
        modelScope.launch {
            var failure: String? = null
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failure = error.accountReadableMessage()
            } finally {
                _uiState.update {
                    it.copy(
                        isLoggingOut = false,
                        switchingAccountId = null,
                        removingAccountId = null,
                        accountActionErrorMessage = failure,
                    )
                }
            }
        }
    }

    fun consumeAccountActionError() {
        _uiState.update { it.copy(accountActionErrorMessage = null) }
    }
}

data class LoginUiState(
    val attempt: LoginAttempt = LoginAttempt(),
    val isValidating: Boolean = false,
    val errorMessage: String? = null,
    val account: Account? = null,
    val validationError: String? = null,
) {
    val acceptsWebCallbacks: Boolean
        get() = !isValidating && account == null && validationError == null
}

class LoginViewModel(
    private val repository: LoginRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    fun startLogin(method: LoginMethod) {
        _uiState.update {
            if (it.acceptsWebCallbacks) LoginUiState(attempt = LoginAttempt(method)) else it
        }
    }

    fun complete(attempt: LoginAttempt, cookies: BaiduLoginCookies) {
        val current = _uiState.value
        if (!current.acceptsWebCallbacks || current.attempt !== attempt) return
        val validating = LoginUiState(attempt = attempt, isValidating = true)
        if (!_uiState.compareAndSet(current, validating)) return
        viewModelScope.launch {
            try {
                _uiState.value = LoginUiState(attempt = attempt, account = repository.completeLogin(cookies))
            } catch (error: CancellationException) {
                _uiState.value = LoginUiState(attempt = LoginAttempt(attempt.method))
                throw error
            } catch (error: Exception) {
                _uiState.value = LoginUiState(attempt = attempt, validationError = error.accountReadableMessage())
            }
        }
    }

    fun retryLogin(method: LoginMethod) {
        _uiState.update {
            if (it.validationError != null) LoginUiState(attempt = LoginAttempt(method)) else it
        }
    }

    fun reportWebError(attempt: LoginAttempt, message: String) {
        _uiState.update {
            if (it.acceptsWebCallbacks && it.attempt === attempt) it.copy(errorMessage = message) else it
        }
    }

    fun consumeError() {
        _uiState.update { it.copy(errorMessage = null) }
    }
}
