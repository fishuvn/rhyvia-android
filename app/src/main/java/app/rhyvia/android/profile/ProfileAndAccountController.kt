package app.rhyvia.android.profile

import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.database.ForumCacheStore
import app.rhyvia.android.core.model.AccountDeletionContract
import app.rhyvia.android.core.model.AccountDeletionResult
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ProfileEditDraft
import app.rhyvia.android.core.model.UserProfile
import app.rhyvia.android.core.network.AccountLifecycleRemoteDataSource
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.ProfileRemoteDataSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

sealed interface ProfileSaveState {
    data object Idle : ProfileSaveState

    data object Saving : ProfileSaveState

    data object Saved : ProfileSaveState

    data class Failed(
        val error: AppError,
    ) : ProfileSaveState
}

sealed interface AccountActionState {
    data object Idle : AccountActionState

    data object Working : AccountActionState

    data object SignedOut : AccountActionState

    data class Deleted(
        val result: AccountDeletionResult,
    ) : AccountActionState

    data class Failed(
        val error: AppError,
    ) : AccountActionState
}

data class ProfileAndAccountUiState(
    val activeUserId: String? = null,
    val profile: UserProfile? = null,
    val draft: ProfileEditDraft? = null,
    val isLoading: Boolean = false,
    val staleBanner: String? = null,
    val loadError: AppError? = null,
    val saveState: ProfileSaveState = ProfileSaveState.Idle,
    val accountActionState: AccountActionState = AccountActionState.Idle,
)

data class ProfileAccountCallbacks(
    val onRefreshProfile: () -> Unit,
    val onUpdateDraft: ((ProfileEditDraft) -> ProfileEditDraft) -> Unit,
    val onSaveProfile: () -> Unit,
    val onSignOut: () -> Unit,
    val onDeleteAccount: (String) -> Unit,
)

class ProfileAndAccountController(
    private val profileRemote: ProfileRemoteDataSource,
    private val accountRemote: AccountLifecycleRemoteDataSource,
    private val cache: ForumCacheStore?,
    private val onPerformLocalSignOut: suspend (StoredAuthSession?) -> Unit,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val onClearMediaCaches: () -> Unit = {},
) {
    private val _state = MutableStateFlow(ProfileAndAccountUiState())
    val state: StateFlow<ProfileAndAccountUiState> = _state.asStateFlow()
    private var sessionGeneration: Long = 0L

    suspend fun syncSession(session: StoredAuthSession?) {
        val nextUid = validSession(session)?.userId
        val prevUid = _state.value.activeUserId
        when {
            prevUid != null && nextUid != prevUid -> {
                sessionGeneration += 1L
                cache?.clearAccountScopedProfile()
                onClearMediaCaches()
                _state.value = ProfileAndAccountUiState(activeUserId = nextUid)
            }
            prevUid == null && nextUid != null -> {
                sessionGeneration += 1L
                _state.update { it.copy(activeUserId = nextUid) }
            }
        }
    }

    suspend fun loadProfile(session: StoredAuthSession?) {
        syncSession(session)
        val valid = validSession(session)
        if (valid == null) {
            _state.update {
                it.copy(
                    isLoading = false,
                    loadError = AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to view your profile.", false),
                )
            }
            return
        }
        val generation = sessionGeneration
        _state.update { it.copy(isLoading = true, loadError = null) }
        val res = profileRemote.fetchMyProfile(valid.accessToken, valid.userId)
        if (sessionGeneration != generation) return
        when (res) {
            is ApiOutcome.Success -> {
                cache?.saveAccountProfile(res.data, cachedAtEpochMs = clockEpochSec() * 1000L)
                _state.update { state ->
                    val nextDraft = state.draft ?: ProfileEditDraft.fromProfile(res.data)
                    state.copy(
                        profile = res.data,
                        draft = nextDraft,
                        isLoading = false,
                        staleBanner = null,
                        loadError = null,
                    )
                }
            }
            is ApiOutcome.Failure -> {
                val cached = cache?.readAccountProfile(valid.userId) ?: _state.value.profile
                _state.update { state ->
                    state.copy(
                        profile = cached,
                        draft = state.draft ?: cached?.let(ProfileEditDraft::fromProfile),
                        isLoading = false,
                        staleBanner = if (cached != null) "Offline · showing cached profile" else null,
                        loadError = if (cached == null) res.error else null,
                    )
                }
            }
        }
    }

    fun updateDraft(transform: (ProfileEditDraft) -> ProfileEditDraft) {
        _state.update { state ->
            val current =
                state.draft ?: state.profile?.let(ProfileEditDraft::fromProfile)
                    ?: return@update state
            state.copy(draft = transform(current), saveState = ProfileSaveState.Idle)
        }
    }

    suspend fun saveProfile(session: StoredAuthSession?): ApiOutcome<UserProfile> {
        syncSession(session)
        val draft = _state.value.draft
        val valid = validSession(session)
        val preflight =
            when {
                draft == null -> AppError(CanonicalErrorCode.VALIDATION_ERROR, "No profile edits to save.", false)
                valid == null -> AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to save profile changes.", false)
                draft.validate() != null ->
                    AppError(CanonicalErrorCode.VALIDATION_ERROR, draft.validate().orEmpty(), false)
                else -> null
            }
        if (preflight != null) {
            _state.update { it.copy(saveState = ProfileSaveState.Failed(preflight)) }
            return ApiOutcome.Failure(preflight)
        }
        val activeDraft = requireNotNull(draft)
        val activeSession = requireNotNull(valid)
        _state.update { it.copy(saveState = ProfileSaveState.Saving) }
        val result = profileRemote.updateMyProfile(activeSession.accessToken, activeSession.userId, activeDraft)
        return when (result) {
            is ApiOutcome.Success -> {
                cache?.saveAccountProfile(result.data, cachedAtEpochMs = clockEpochSec() * 1000L)
                _state.update {
                    it.copy(
                        profile = result.data,
                        draft = ProfileEditDraft.fromProfile(result.data),
                        saveState = ProfileSaveState.Saved,
                        staleBanner = null,
                    )
                }
                result
            }
            is ApiOutcome.Failure -> {
                _state.update { it.copy(saveState = ProfileSaveState.Failed(result.error)) }
                result
            }
        }
    }

    /**
     * Signs out locally (revoking push token and wiping tokens/cached profile/drafts)
     * without deleting the user's server account.
     */
    suspend fun signOut(session: StoredAuthSession?) {
        sessionGeneration += 1L
        _state.update { it.copy(accountActionState = AccountActionState.Working) }
        onPerformLocalSignOut(session)
        cache?.clearAccountScopedProfile()
        onClearMediaCaches()
        _state.value = ProfileAndAccountUiState(accountActionState = AccountActionState.SignedOut)
    }

    /**
     * Executes permanent account deletion via `POST /functions/v1/account-delete`.
     * Requires exact "DELETE" confirmation and valid session. Only clears local state AFTER server confirms deletion.
     */
    suspend fun deleteAccount(
        session: StoredAuthSession?,
        confirmationText: String,
    ): ApiOutcome<AccountDeletionResult> {
        val valid = validSession(session)
        val preflight =
            when {
                valid == null ->
                    AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in again to delete your account.", false)
                !AccountDeletionContract.isConfirmationValid(confirmationText) ->
                    AppError(CanonicalErrorCode.VALIDATION_ERROR, "Type DELETE to confirm account deletion.", false)
                else -> null
            }
        if (preflight != null) {
            _state.update { it.copy(accountActionState = AccountActionState.Failed(preflight)) }
            return ApiOutcome.Failure(preflight)
        }
        val activeSession = requireNotNull(valid)
        _state.update { it.copy(accountActionState = AccountActionState.Working) }
        return when (val res = accountRemote.deleteAccount(activeSession.accessToken, confirmationText)) {
            is ApiOutcome.Success -> {
                onPerformLocalSignOut(activeSession)
                cache?.clearAccountScopedProfile()
                onClearMediaCaches()
                _state.value = ProfileAndAccountUiState(accountActionState = AccountActionState.Deleted(res.data))
                res
            }
            is ApiOutcome.Failure -> {
                _state.update { it.copy(accountActionState = AccountActionState.Failed(res.error)) }
                res
            }
        }
    }

    private fun validSession(session: StoredAuthSession?): StoredAuthSession? =
        session?.takeIf { !it.isExpired(clockEpochSec()) }
}
