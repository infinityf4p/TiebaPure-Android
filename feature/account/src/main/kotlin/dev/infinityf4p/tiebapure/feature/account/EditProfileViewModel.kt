package dev.infinityf4p.tiebapure.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.infinityf4p.tiebapure.core.model.UserProfile
import dev.infinityf4p.tiebapure.core.model.UserProfileEditRequest
import dev.infinityf4p.tiebapure.core.model.UserProfileSex
import dev.infinityf4p.tiebapure.core.model.mutationOutcomeUnknownMessageOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditProfileUiState(
    val nickname: String,
    val introduction: String,
    val sex: UserProfileSex,
    val initialNickname: String,
    val initialIntroduction: String,
    val initialSex: UserProfileSex,
    val isSaving: Boolean = false,
    val saved: Boolean = false,
    val errorMessage: String? = null,
    val isOutcomeUnknown: Boolean = false,
) {
    val nicknameError: String?
        get() = validateNickname(nickname)
    val canSave: Boolean
        get() = !isSaving && !isOutcomeUnknown && nicknameError == null && (
            nickname.trim() != initialNickname.trim() ||
                introduction.trim() != initialIntroduction.trim() || sex != initialSex
        )
}

class EditProfileViewModel internal constructor(
    profile: UserProfile,
    private val repository: ProfileEditRepository,
    coroutineScope: CoroutineScope?,
) : ViewModel() {
    constructor(profile: UserProfile, repository: ProfileEditRepository) : this(profile, repository, null)

    private val modelScope = coroutineScope ?: viewModelScope
    private val _uiState = MutableStateFlow(
        EditProfileUiState(
            nickname = profile.user.resolvedDisplayName,
            introduction = profile.intro,
            sex = profile.sex,
            initialNickname = profile.user.resolvedDisplayName,
            initialIntroduction = profile.intro,
            initialSex = profile.sex,
        ),
    )
    val uiState: StateFlow<EditProfileUiState> = _uiState.asStateFlow()

    fun setNickname(value: String) {
        edit { it.copy(nickname = value) }
    }

    fun setIntroduction(value: String) {
        edit { it.copy(introduction = value) }
    }

    fun setSex(value: UserProfileSex) {
        // The wire format omits an unspecified sex: it cannot clear a previously set value.
        if (value == UserProfileSex.Unspecified && _uiState.value.initialSex != value) return
        edit { it.copy(sex = value) }
    }

    private fun edit(change: (EditProfileUiState) -> EditProfileUiState) {
        _uiState.update { current ->
            change(current).copy(
                errorMessage = if (current.isOutcomeUnknown) current.errorMessage else null,
                saved = false,
            )
        }
    }

    fun save() {
        val snapshot = _uiState.value
        if (!snapshot.canSave) return
        val request = UserProfileEditRequest(
            nickname = snapshot.nickname.trim(),
            introduction = snapshot.introduction.trim(),
            sex = snapshot.sex,
        )
        _uiState.update { it.copy(isSaving = true, errorMessage = null) }
        modelScope.launch {
            runCatching { repository.updateProfile(request) }
                .onSuccess {
                    _uiState.update { current ->
                        // Retain edits made while the submitted revision was in flight.
                        val changed = current.nickname.trim() != request.nickname ||
                            current.introduction.trim() != request.introduction || current.sex != request.sex
                        current.copy(
                            initialNickname = request.nickname,
                            initialIntroduction = request.introduction,
                            initialSex = request.sex,
                            isSaving = false,
                            saved = !changed,
                        )
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    val unknown = error.mutationOutcomeUnknownMessageOrNull()
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            isOutcomeUnknown = unknown != null,
                            errorMessage = unknown ?: error.accountReadableMessage(),
                        )
                    }
                }
        }
    }
}

internal fun validateNickname(value: String): String? {
    val nickname = value.trim()
    return when {
        nickname.isEmpty() -> "昵称不能为空"
        nickname.any { it == '\r' || it == '\n' } -> "昵称不能包含换行"
        else -> null
    }
}
