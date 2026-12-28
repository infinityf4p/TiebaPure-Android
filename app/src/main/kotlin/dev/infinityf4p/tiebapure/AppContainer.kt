package dev.infinityf4p.tiebapure

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import dev.infinityf4p.tiebapure.core.data.AccountCredentialVault
import dev.infinityf4p.tiebapure.core.data.AppSettings
import dev.infinityf4p.tiebapure.core.data.AppSettingsStore
import dev.infinityf4p.tiebapure.core.data.NetworkAccountMutationRepository
import dev.infinityf4p.tiebapure.core.data.NetworkAccountRepository
import dev.infinityf4p.tiebapure.core.data.NetworkAuthenticationRepository
import dev.infinityf4p.tiebapure.core.data.TiebaPureDatabase
import dev.infinityf4p.tiebapure.core.data.TiebaRepositories
import dev.infinityf4p.tiebapure.core.model.Account
import dev.infinityf4p.tiebapure.core.model.ReaderFontFamily
import dev.infinityf4p.tiebapure.core.model.UserProfile
import dev.infinityf4p.tiebapure.core.network.DefaultTiebaAccountService
import dev.infinityf4p.tiebapure.core.network.DefaultTiebaReadService
import dev.infinityf4p.tiebapure.core.network.DefaultTiebaWriteService
import dev.infinityf4p.tiebapure.core.network.TiebaDeviceProfile
import dev.infinityf4p.tiebapure.core.network.TiebaHttpClientFactory
import dev.infinityf4p.tiebapure.core.network.TiebaRequestBuilder
import dev.infinityf4p.tiebapure.core.network.TiebaTransport
import dev.infinityf4p.tiebapure.feature.account.clearBaiduWebSession
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppContainer internal constructor(context: Context, transport: TiebaTransport) {
    constructor(context: Context) : this(context, TiebaTransport(TiebaHttpClientFactory.create()))

    private val appContext = context.applicationContext
    private val credentialVault = AccountCredentialVault(appContext)
    val settings = AppSettingsStore(appContext)
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val currentSettings = settings.values.stateIn(
        scope = applicationScope,
        started = SharingStarted.Eagerly,
        initialValue = AppSettings(),
    )
    val database = TiebaPureDatabase.getInstance(appContext)
    val readerFonts = AppReaderFontStore(appContext)

    private val requestBuilder = TiebaRequestBuilder(deviceProfile(appContext))
    private val readService = DefaultTiebaReadService(
        transport = transport,
        requestBuilder = requestBuilder,
    )
    private val accountService = DefaultTiebaAccountService(transport, requestBuilder)
    private val writeService = DefaultTiebaWriteService(transport, accountService, requestBuilder)
    private val accountSessions = AppAccountSessionController(
        initialState = credentialVault.load(),
        saveState = { withContext(Dispatchers.IO) { credentialVault.save(it) } },
        clearState = { withContext(Dispatchers.IO) { credentialVault.clear() } },
        activateSession = writeService::activateSession,
        invalidateAndDrain = writeService::invalidateAndDrain,
    )
    val account: StateFlow<Account?> = accountSessions.account
    val accounts: StateFlow<List<Account>> = accountSessions.accounts
    val sessionExpiration = SessionExpirationCoordinator(
        currentAccount = { account.value },
        logOut = ::removeCurrentAccount,
    )
    val authenticationRepository = NetworkAuthenticationRepository(accountService)
    val accountRepository = NetworkAccountRepository(accountService)
        .monitorSessions(sessionExpiration::report)
    val mutationRepository = NetworkAccountMutationRepository(writeService)
        .monitorSessions(sessionExpiration::report)
    val repositories = TiebaRepositories.network(readService)
        .monitorSessions(sessionExpiration::report)
    val savedThreadMedia = AppSavedThreadMediaStore(appContext)
    val savedThreads = AppSavedThreadRepository(
        database = database,
        threadRepository = repositories.thread,
        account = { account.value },
        mediaStore = savedThreadMedia,
        context = appContext,
    )
    val featureRepositories = AppFeatureRepositories(
        repositories = repositories,
        database = database,
        account = { account.value },
        accountRepository = accountRepository,
        mutationRepository = mutationRepository,
        settings = { currentSettings.value },
        applicationScope = applicationScope,
    )
    val accountFeatures = AppAccountFeatureRepositories(
        account = account,
        accounts = accounts,
        saveAccount = ::replaceAccount,
        clearAccount = ::logOut,
        activateSavedAccount = ::switchAccount,
        removeSavedAccount = ::removeAccount,
        database = database,
        repositories = repositories,
        authenticationRepository = authenticationRepository,
        accountRepository = accountRepository,
        mutationRepository = mutationRepository,
    )
    val settingsRepository = AppSettingsRepository(settings, database, readerFonts)
    val settingsAccountActions = AppSettingsAccountActions(
        account = account,
        accountRepository = accountRepository,
        mutationRepository = mutationRepository,
        onLogout = ::removeCurrentAccount,
        automaticSignStore = AutomaticSignStore(appContext),
    )
    val composerRepository = AppComposerRepository(
        account,
        database,
        mutationRepository,
        AppDraftFileStore(appContext),
        submissionAllowed = { kind ->
            val current = currentSettings.value
            contentSubmissionEnabled(kind, current.postingEnabled, current.replyingEnabled)
        },
    )
    var profilePendingEdit: UserProfile? = null
        private set

    init {
        launchMaintenance("reader fonts") {
            readerFonts.load()
            val persisted = settings.values.first()
            val selected = persisted.reading.fontFamily
            if (selected.importedId != null && readerFonts.entries.value.none { it.id == selected.importedId }) {
                settings.setReadingPreferences(persisted.reading.copy(fontFamily = ReaderFontFamily.System))
            }
        }
        launchMaintenance("drafts") { composerRepository.repairStorage() }
        launchMaintenance("saved threads") { savedThreads.repairStorage() }
        applicationScope.launch {
            collectAutomaticSign(account, currentSettings) { settingsAccountActions.signAutomaticallyIfNeeded(it) }
        }
    }

    private fun launchMaintenance(name: String, task: suspend () -> Unit) {
        applicationScope.launch {
            try {
                task()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // An optional repair must not crash the process or expose private filenames.
                Log.w("TiebaPure", "Startup maintenance failed for $name (${failure.javaClass.simpleName})")
            }
        }
    }

    fun stageProfileEdit(profile: UserProfile?) {
        profilePendingEdit = profile
    }

    private suspend fun replaceAccount(expectedCurrent: Account?, value: Account) {
        if (accountSessions.addOrReplace(value, expectedCurrent)) resetSessionState()
    }

    suspend fun logOut() {
        account.value?.let { removeCurrentAccount(it) }
    }

    suspend fun switchAccount(accountId: String) {
        if (accountSessions.switchTo(accountId)) resetSessionState()
    }

    suspend fun removeAccount(accountId: String) {
        val sessionChanged = accountSessions.remove(accountId)
        if (sessionChanged) resetSessionState(clearWebSession = true)
    }

    private suspend fun removeCurrentAccount(expected: Account): Boolean {
        if (!accountSessions.removeCurrent(expected)) return false
        resetSessionState(clearWebSession = true)
        return true
    }

    private suspend fun resetSessionState(clearWebSession: Boolean = false) {
        // Expiry may be reported by a background fetch. CookieManager's
        // callback and the UI caches must be accessed from the main looper.
        withContext(NonCancellable + Dispatchers.Main.immediate) {
            profilePendingEdit = null
            featureRepositories.clearSessionCaches()
            sessionExpiration.dismissNotice()
            if (clearWebSession) clearBaiduWebSession()
        }
    }

    private fun deviceProfile(context: Context): TiebaDeviceProfile {
        val preferences = context.getSharedPreferences("installation", Context.MODE_PRIVATE)
        val clientId = installationClientId(preferences)
        val metrics = context.resources.displayMetrics
        return TiebaDeviceProfile(
            clientId = clientId,
            osVersion = Build.VERSION.RELEASE,
            model = Build.MODEL.ifBlank { "Android" },
            brand = Build.BRAND.ifBlank { "Android" },
            screenWidthPixels = metrics.widthPixels.coerceAtLeast(1),
            screenHeightPixels = metrics.heightPixels.coerceAtLeast(1),
            screenDensity = metrics.density.toDouble().coerceAtLeast(0.1),
        )
    }
}

private const val CLIENT_ID_KEY = "tieba_client_id_v1"

internal fun installationClientId(preferences: SharedPreferences): String =
    (preferences.all[CLIENT_ID_KEY] as? String)?.takeIf(String::isNotBlank)
        ?: UUID.randomUUID().toString().also { id -> preferences.edit { putString(CLIENT_ID_KEY, id) } }

internal suspend fun collectAutomaticSign(
    account: StateFlow<Account?>,
    settings: StateFlow<AppSettings>,
    sign: suspend (Account) -> Unit,
) {
    combine(account, settings) { activeAccount, activeSettings ->
        activeAccount?.takeIf { activeSettings.autoSignEnabled }
    }
        .distinctUntilChangedBy { it?.sessionIdentity() }
        .collectLatest { current ->
            if (current == null) return@collectLatest
            try {
                sign(current)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Do not retry automatically. The manual action reports per-forum errors.
            }
        }
}
