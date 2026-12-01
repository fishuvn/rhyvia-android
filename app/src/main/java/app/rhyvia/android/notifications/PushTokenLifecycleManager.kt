package app.rhyvia.android.notifications

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.PushEnvironment
import app.rhyvia.android.core.model.PushPermissionStatus
import app.rhyvia.android.core.model.PushPlatform
import app.rhyvia.android.core.model.PushProvider
import app.rhyvia.android.core.model.PushTokenRegistrationRequest
import app.rhyvia.android.core.model.PushTokenSecurity
import app.rhyvia.android.core.model.UuidValidator
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.NotificationRemoteDataSource
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

private val Context.pushLifecycleDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "rhyvia_push_lifecycle_prefs",
)

interface PushTokenProvider {
    fun isConfigured(): Boolean

    suspend fun currentToken(): String?
}

interface PushPermissionInspector {
    fun currentStatus(): PushPermissionStatus
}

data class PersistedPushMetadata(
    val installationId: String,
    val permissionRequestedOnce: Boolean = false,
    val lastRegisteredUserId: String? = null,
    val lastRegisteredToken: String? = null,
    val lastRegisteredAppVersion: String? = null,
    val pendingCleanupToken: String? = null,
)

interface PushMetadataStore {
    suspend fun read(): PersistedPushMetadata

    suspend fun update(transform: (PersistedPushMetadata) -> PersistedPushMetadata): PersistedPushMetadata
}

class DataStorePushMetadataStore(
    private val context: Context,
) : PushMetadataStore {
    override suspend fun read(): PersistedPushMetadata {
        val prefs = context.pushLifecycleDataStore.data.first()
        val existingId = prefs[KEY_INSTALL_ID]
        val installId =
            if (!existingId.isNullOrBlank()) {
                existingId
            } else {
                UuidValidator.newId().also { generated ->
                    context.pushLifecycleDataStore.edit { it[KEY_INSTALL_ID] = generated }
                }
            }
        return PersistedPushMetadata(
            installationId = installId,
            permissionRequestedOnce = prefs[KEY_PERMISSION_ASKED] ?: false,
            lastRegisteredUserId = prefs[KEY_LAST_USER_ID],
            lastRegisteredToken = prefs[KEY_LAST_TOKEN],
            lastRegisteredAppVersion = prefs[KEY_LAST_APP_VERSION],
            pendingCleanupToken = prefs[KEY_PENDING_CLEANUP],
        )
    }

    override suspend fun update(transform: (PersistedPushMetadata) -> PersistedPushMetadata): PersistedPushMetadata {
        val updated = transform(read())
        context.pushLifecycleDataStore.edit { prefs ->
            prefs[KEY_INSTALL_ID] = updated.installationId
            prefs[KEY_PERMISSION_ASKED] = updated.permissionRequestedOnce
            setOrRemove(prefs, KEY_LAST_USER_ID, updated.lastRegisteredUserId)
            setOrRemove(prefs, KEY_LAST_TOKEN, updated.lastRegisteredToken)
            setOrRemove(prefs, KEY_LAST_APP_VERSION, updated.lastRegisteredAppVersion)
            setOrRemove(prefs, KEY_PENDING_CLEANUP, updated.pendingCleanupToken)
        }
        return updated
    }

    private fun setOrRemove(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        key: Preferences.Key<String>,
        value: String?,
    ) {
        if (value == null) prefs.remove(key) else prefs[key] = value
    }

    private companion object {
        val KEY_INSTALL_ID = stringPreferencesKey("installation_id")
        val KEY_PERMISSION_ASKED = booleanPreferencesKey("permission_asked_once")
        val KEY_LAST_USER_ID = stringPreferencesKey("last_registered_user_id")
        val KEY_LAST_TOKEN = stringPreferencesKey("last_registered_token")
        val KEY_LAST_APP_VERSION = stringPreferencesKey("last_registered_app_version")
        val KEY_PENDING_CLEANUP = stringPreferencesKey("pending_cleanup_token")
    }
}

class AndroidPushPermissionInspector(
    private val context: Context,
) : PushPermissionInspector {
    override fun currentStatus(): PushPermissionStatus {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return PushPermissionStatus.GRANTED
        }
        val granted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        return if (granted) PushPermissionStatus.GRANTED else PushPermissionStatus.NOT_DETERMINED
    }
}

/**
 * Runtime-safe FCM token provider: checks whether Firebase has been initialized
 * (e.g. via `google-services.json`) before accessing `FirebaseMessaging`.
 * Never crashes in unconfigured dev/staging/CI builds.
 */
class FcmPushTokenProvider(
    private val context: Context,
) : PushTokenProvider {
    override fun isConfigured(): Boolean = runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)

    override suspend fun currentToken(): String? {
        if (!isConfigured()) return null
        return suspendCancellableCoroutine { cont ->
            runCatching {
                FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                    if (cont.isActive) {
                        cont.resume(if (task.isSuccessful) task.result?.takeIf { it.isNotBlank() } else null)
                    }
                }
            }.onFailure {
                if (cont.isActive) cont.resume(null)
            }
        }
    }
}

data class PushLifecycleUiState(
    val permissionStatus: PushPermissionStatus = PushPermissionStatus.NOT_DETERMINED,
    val shouldPromptPermission: Boolean = false,
    val providerConfigured: Boolean = false,
    val isRegisteredForActiveSession: Boolean = false,
    val hasPendingCleanup: Boolean = false,
    val lastError: AppError? = null,
)

/**
 * Coordinates Android FCM push token registration, permission state, account switches,
 * and retryable sign-out cleanup against `rpc/register_push_token` and `device_push_tokens`.
 *
 * Security invariants:
 * - Never logs raw push tokens.
 * - Never uploads raw hardware IDs (uses SHA-256 of app-scoped UUID installation ID).
 * - Never registers before a valid non-expired authenticated session exists.
 * - Never re-prompts permission after explicit denial.
 */
data class PushClientConfig(
    val appVersionName: String,
    val pushEnvironment: PushEnvironment = PushEnvironment.PRODUCTION,
)

class PushTokenLifecycleManager(
    private val remote: NotificationRemoteDataSource,
    private val tokenProvider: PushTokenProvider,
    private val permissionInspector: PushPermissionInspector,
    private val metadataStore: PushMetadataStore,
    private val config: PushClientConfig,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(PushLifecycleUiState(providerConfigured = tokenProvider.isConfigured()))
    val state: StateFlow<PushLifecycleUiState> = _state.asStateFlow()

    private val _inboxInvalidationEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val inboxInvalidationEvents: SharedFlow<Unit> = _inboxInvalidationEvents.asSharedFlow()

    fun onPushMessageReceived() {
        _inboxInvalidationEvents.tryEmit(Unit)
    }

    suspend fun refreshPermissionState(): PushPermissionStatus =
        mutex.withLock {
            val meta = metadataStore.read()
            val rawStatus = permissionInspector.currentStatus()
            val effective = resolveEffectivePermission(rawStatus, meta.permissionRequestedOnce)
            val canPrompt =
                tokenProvider.isConfigured() &&
                    effective == PushPermissionStatus.NOT_DETERMINED &&
                    !meta.permissionRequestedOnce
            _state.value =
                _state.value.copy(
                    permissionStatus = effective,
                    shouldPromptPermission = canPrompt,
                    providerConfigured = tokenProvider.isConfigured(),
                    hasPendingCleanup = meta.pendingCleanupToken != null,
                )
            effective
        }

    suspend fun onPermissionResult(
        granted: Boolean,
        session: StoredAuthSession?,
    ) {
        val status = if (granted) PushPermissionStatus.GRANTED else PushPermissionStatus.DENIED
        mutex.withLock {
            metadataStore.update { it.copy(permissionRequestedOnce = true) }
            _state.value =
                _state.value.copy(
                    permissionStatus = status,
                    shouldPromptPermission = false,
                )
        }
        if (granted && session != null) {
            syncTokenForSession(session = session, explicitToken = null)
        }
    }

    suspend fun syncTokenForSession(
        session: StoredAuthSession?,
        explicitToken: String? = null,
    ): ApiOutcome<Unit> =
        mutex.withLock {
            val meta = metadataStore.read()
            if (session == null || session.isExpired(clockEpochSec())) {
                _state.value = _state.value.copy(isRegisteredForActiveSession = false)
                return ApiOutcome.Success(Unit)
            }
            if (!tokenProvider.isConfigured() && explicitToken.isNullOrBlank()) {
                _state.value =
                    _state.value.copy(
                        providerConfigured = false,
                        permissionStatus = PushPermissionStatus.UNAVAILABLE,
                        isRegisteredForActiveSession = false,
                    )
                return ApiOutcome.Success(Unit)
            }
            val rawPerm = permissionInspector.currentStatus()
            val effectivePerm = resolveEffectivePermission(rawPerm, meta.permissionRequestedOnce)
            if (effectivePerm != PushPermissionStatus.GRANTED) {
                _state.value =
                    _state.value.copy(
                        permissionStatus = effectivePerm,
                        isRegisteredForActiveSession = false,
                    )
                return ApiOutcome.Success(Unit)
            }
            return performRegistrationLocked(session = session, meta = meta, explicitToken = explicitToken)
        }

    /**
     * Unregisters the current device push token BEFORE the caller clears the auth session.
     * If offline or failing, persists `pendingCleanupToken` so cleanup can be retried safely.
     */
    suspend fun cleanupBeforeSignOut(session: StoredAuthSession?): ApiOutcome<Unit> =
        mutex.withLock {
            val meta = metadataStore.read()
            val tokenToDelete = meta.lastRegisteredToken ?: meta.pendingCleanupToken
            if (tokenToDelete.isNullOrBlank()) {
                _state.value = _state.value.copy(isRegisteredForActiveSession = false, hasPendingCleanup = false)
                return ApiOutcome.Success(Unit)
            }
            if (session == null || session.isExpired(clockEpochSec())) {
                metadataStore.update {
                    it.copy(
                        lastRegisteredUserId = null,
                        lastRegisteredToken = null,
                        pendingCleanupToken = tokenToDelete,
                    )
                }
                _state.value = _state.value.copy(isRegisteredForActiveSession = false, hasPendingCleanup = true)
                return ApiOutcome.Success(Unit)
            }
            val unregisterResult = remote.unregisterPushToken(session.accessToken, PushProvider.FCM, tokenToDelete)
            return when (unregisterResult) {
                is ApiOutcome.Success -> {
                    metadataStore.update {
                        it.copy(
                            lastRegisteredUserId = null,
                            lastRegisteredToken = null,
                            pendingCleanupToken = null,
                        )
                    }
                    _state.value =
                        _state.value.copy(
                            isRegisteredForActiveSession = false,
                            hasPendingCleanup = false,
                            lastError = null,
                        )
                    ApiOutcome.Success(Unit)
                }
                is ApiOutcome.Failure -> {
                    metadataStore.update {
                        it.copy(
                            lastRegisteredUserId = null,
                            lastRegisteredToken = null,
                            pendingCleanupToken = tokenToDelete,
                        )
                    }
                    _state.value =
                        _state.value.copy(
                            isRegisteredForActiveSession = false,
                            hasPendingCleanup = true,
                            lastError = unregisterResult.error,
                        )
                    unregisterResult
                }
            }
        }

    private suspend fun performRegistrationLocked(
        session: StoredAuthSession,
        meta: PersistedPushMetadata,
        explicitToken: String?,
    ): ApiOutcome<Unit> {
        val token = explicitToken?.trim()?.takeIf { it.isNotEmpty() } ?: tokenProvider.currentToken()
        if (token.isNullOrBlank()) {
            return ApiOutcome.Success(Unit)
        }
        val alreadyRegistered =
            meta.lastRegisteredUserId == session.userId &&
                meta.lastRegisteredToken == token &&
                meta.lastRegisteredAppVersion == config.appVersionName &&
                meta.pendingCleanupToken == null
        if (alreadyRegistered) {
            _state.value = _state.value.copy(isRegisteredForActiveSession = true, lastError = null)
            return ApiOutcome.Success(Unit)
        }
        val request =
            PushTokenRegistrationRequest(
                platform = PushPlatform.ANDROID,
                provider = PushProvider.FCM,
                environment = config.pushEnvironment,
                token = token,
                deviceIdHash = PushTokenSecurity.sha256Hex(meta.installationId),
                appVersion = config.appVersionName,
            )
        return when (val outcome = remote.registerPushToken(session.accessToken, request)) {
            is ApiOutcome.Success -> {
                metadataStore.update {
                    it.copy(
                        lastRegisteredUserId = session.userId,
                        lastRegisteredToken = token,
                        lastRegisteredAppVersion = config.appVersionName,
                        pendingCleanupToken = null,
                    )
                }
                _state.value =
                    _state.value.copy(
                        isRegisteredForActiveSession = true,
                        hasPendingCleanup = false,
                        lastError = null,
                    )
                ApiOutcome.Success(Unit)
            }
            is ApiOutcome.Failure -> {
                _state.value = _state.value.copy(isRegisteredForActiveSession = false, lastError = outcome.error)
                outcome
            }
        }
    }

    private fun resolveEffectivePermission(
        rawStatus: PushPermissionStatus,
        requestedOnce: Boolean,
    ): PushPermissionStatus =
        when {
            !tokenProvider.isConfigured() -> PushPermissionStatus.UNAVAILABLE
            rawStatus == PushPermissionStatus.GRANTED -> PushPermissionStatus.GRANTED
            requestedOnce -> PushPermissionStatus.DENIED
            else -> PushPermissionStatus.NOT_DETERMINED
        }
}
