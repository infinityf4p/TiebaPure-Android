package dev.infinityf4p.tiebapure

import dev.infinityf4p.tiebapure.core.data.AccountCredentialState
import dev.infinityf4p.tiebapure.core.model.Account
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class AppAccountSessionController(
    initialState: AccountCredentialState,
    private val saveState: suspend (AccountCredentialState) -> Unit,
    private val clearState: suspend () -> Unit,
    private val activateSession: suspend (Account) -> Unit,
    private val invalidateAndDrain: suspend (Account) -> Unit,
) {
    private val mutex = Mutex()
    private var state = initialState
    private val mutableAccount = MutableStateFlow(initialState.activeAccount)
    private val mutableAccounts = MutableStateFlow(initialState.accounts)

    val account: StateFlow<Account?> = mutableAccount.asStateFlow()
    val accounts: StateFlow<List<Account>> = mutableAccounts.asStateFlow()

    suspend fun addOrReplace(account: Account, expectedCurrent: Account?): Boolean = mutex.withLock {
        check(state.activeAccount?.sessionIdentity() == expectedCurrent?.sessionIdentity()) {
            "登录状态已变化，请重试。"
        }
        transitionTo(state.addOrReplace(account))
    }

    suspend fun switchTo(accountId: String): Boolean = mutex.withLock {
        transitionTo(state.switchTo(accountId))
    }

    suspend fun remove(accountId: String): Boolean = mutex.withLock {
        transitionTo(state.remove(accountId))
    }

    suspend fun removeCurrent(expected: Account): Boolean = mutex.withLock {
        if (state.activeAccount?.sessionIdentity() != expected.sessionIdentity()) return@withLock false
        transitionTo(state.remove(expected.id))
        true
    }

    private suspend fun transitionTo(nextState: AccountCredentialState): Boolean {
        currentCoroutineContext().ensureActive()
        if (nextState == state) return false
        val previousAccount = state.activeAccount
        val nextAccount = nextState.activeAccount
        val sessionChanged = previousAccount?.sessionIdentity() != nextAccount?.sessionIdentity()
        if (!sessionChanged) {
            persistAndPublish(nextState)
            return false
        }

        var previousInvalidated = false
        var nextActivated = false
        try {
            // Invalidation closes admission before it waits for writers. Do
            // not leave the selected account disabled if this caller goes away.
            previousAccount?.let {
                withContext(NonCancellable) {
                    invalidateAndDrain(it)
                    previousInvalidated = true
                }
                currentCoroutineContext().ensureActive()
            }
            nextAccount?.let {
                withContext(NonCancellable) {
                    activateSession(it)
                    nextActivated = true
                }
                currentCoroutineContext().ensureActive()
            }
            persistAndPublish(nextState)
            return true
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                if (nextActivated && nextAccount != null) {
                    runCatching { invalidateAndDrain(nextAccount) }
                        .exceptionOrNull()
                        ?.let(error::addSuppressed)
                }
                if (previousInvalidated && previousAccount != null) {
                    runCatching { activateSession(previousAccount) }
                        .exceptionOrNull()
                        ?.let(error::addSuppressed)
                }
            }
            throw error
        }
    }

    // Once the disk write has begun, publish its result even if the UI
    // disappears while waiting for the keystore or SharedPreferences.
    private suspend fun persistAndPublish(nextState: AccountCredentialState) = withContext(NonCancellable) {
        if (nextState.accounts.isEmpty()) clearState() else saveState(nextState)
        state = nextState
        mutableAccounts.value = nextState.accounts
        mutableAccount.value = nextState.activeAccount
    }
}
