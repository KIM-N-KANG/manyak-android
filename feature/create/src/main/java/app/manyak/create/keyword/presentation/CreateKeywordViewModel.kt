package app.manyak.create.keyword.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.entity.CreateStep
import app.manyak.analytics.presentation.toAnalyticsEvent
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.story.CreateTutorialProgress
import app.manyak.common.entity.story.CreateTutorialStage
import app.manyak.common.presentation.mvi.MviViewModel
import app.manyak.common.presentation.story.CreateTutorialController
import app.manyak.create.domain.StoryCreationRepository
import app.manyak.create.entity.CharacterGender
import app.manyak.create.entity.GenreCatalog
import app.manyak.create.entity.KeywordCharacterSnapshot
import app.manyak.create.entity.KeywordCustomTagSnapshot
import app.manyak.create.entity.KeywordDraftSnapshot
import app.manyak.create.entity.StoryCharacterInput
import app.manyak.create.entity.StoryTag
import app.manyak.create.entity.StoryTagCategory
import app.manyak.create.presentation.state.DraftSaveUiState
import app.manyak.create.presentation.state.FunnelEntryOutcome
import app.manyak.create.presentation.state.FunnelExitWarning
import app.manyak.create.presentation.state.StorylineGenerationInput
import app.manyak.create.presentation.state.StorylineGenerationState
import app.manyak.create.presentation.state.StorylineGenerationStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.Normalizer

/** 직접 추가한 키워드는 선택 해제해도 목록에 남는다. */
data class CustomTag(
    val name: String,
    val selected: Boolean,
)

/** [id]는 서버 ID가 아닌 화면 로컬 식별자다. */
data class KeywordCharacter(
    val id: Long,
    val name: String = "",
    val gender: CharacterGender? = null,
    val selectedTagIds: Set<Long> = emptySet(),
    val customTags: List<CustomTag> = emptyList(),
) {
    val hasInput: Boolean
        get() = name.isNotBlank() || gender != null || selectedTagIds.isNotEmpty() || customTags.isNotEmpty()

    val featureCount: Int get() = selectedTagIds.size + customTags.count { it.selected }
}

sealed interface KeywordTarget {
    data object Genre : KeywordTarget

    data object Protagonist : KeywordTarget

    data class Supporting(
        val characterId: Long,
    ) : KeywordTarget
}

val KeywordTarget.category: StoryTagCategory
    get() =
        when (this) {
            KeywordTarget.Genre -> StoryTagCategory.GENRE
            KeywordTarget.Protagonist -> StoryTagCategory.PROTAGONIST
            is KeywordTarget.Supporting -> StoryTagCategory.SUPPORTING_CHARACTER
        }

/** 제공 태그 조회 상태. */
sealed interface ProvidedTags {
    data object Loading : ProvidedTags

    data class Loaded(
        val byCategory: Map<StoryTagCategory, List<StoryTag>>,
    ) : ProvidedTags

    data object Failed : ProvidedTags
}

data class CreateKeywordUiState(
    /**
     * 진행 레코드 복원을 기다리는 중. 저장해 둔 키워드가 있는지 아직 몰라 화면을 그리지 않는다 —
     * 빈 입력 화면이 스쳐 간 뒤 값이 채워지면 재개 진입에서 화면이 번쩍인다.
     */
    val isRestoring: Boolean = true,
    /** 서버 초안을 읽지 못해 진입 판정이 끝나지 않았다. 다시 시도를 그린다. */
    val entryFailed: Boolean = false,
    /** 이탈을 막고 띄운 경고. */
    val exitWarning: FunnelExitWarning? = null,
    val activeCategory: StoryTagCategory = StoryTagCategory.GENRE,
    /** "다음"을 눌러 검증에 실패한 카테고리. 그 카테고리가 활성일 때만 푸터에 오류를 표시한다. */
    val validationErrorCategory: StoryTagCategory? = null,
    /** "스토리라인 만들기"를 한 번이라도 눌렀는지. 이름 중복 푸터 오류는 이 뒤에만 노출한다. */
    val hasAttemptedGenerate: Boolean = false,
    /** 스토리라인 생성 요청 진행 중. CTA 를 스피너로 바꾸고 중복 요청을 막는다. */
    val isGeneratingStorylines: Boolean = false,
    /** 직전 생성이 입력 수위로 거절돼 돌아왔다. 다음 요청 전까지 푸터에 안내한다. */
    val contentRejected: Boolean = false,
    val providedTags: ProvidedTags = ProvidedTags.Loading,
    val selectedGenreTagIds: Set<Long> = emptySet(),
    val customGenreTags: List<CustomTag> = emptyList(),
    val addedGenreTagIds: List<Long> = emptyList(),
    val genrePicker: GenrePickerState = GenrePickerState(),
    val protagonist: KeywordCharacter = KeywordCharacter(id = PROTAGONIST_ID),
    /** 퍼널 진입 시 빈 주변 인물 입력 섹션 1개가 놓여 있다. 빈 섹션도 인원으로 센다. */
    val supportingCharacters: List<KeywordCharacter> = listOf(KeywordCharacter(id = FIRST_SUPPORTING_ID)),
    val nextSupportingId: Long = FIRST_SUPPORTING_ID + 1,
    val collapsedCharacterIds: Set<Long> = emptySet(),
    val pendingRemoveCharacterId: Long? = null,
) {
    val genreSelectedCount: Int get() = selectedGenreTagIds.size

    /**
     * 주인공과 주변 인물의 이름은 한 스토리 안에서 겹칠 수 없다. 판정 키는 서버와 같다 —
     * NFC 정규화 → 공백 제거 → 소문자. 먼저 쓴 이름(주인공 우선)을 남기고 뒤에 겹친 인물만 표시한다.
     * 비워 둔 이름은 AI 가 지어 주므로 판정 대상이 아니다.
     */
    val duplicateNameCharacterIds: Set<Long>
        get() {
            val seen = mutableSetOf<String>()
            val duplicates = mutableSetOf<Long>()
            for (character in listOf(protagonist) + supportingCharacters) {
                val key = normalizeName(character.name) ?: continue
                if (!seen.add(key)) duplicates += character.id
            }
            return duplicates
        }

    fun character(target: KeywordTarget): KeywordCharacter? =
        when (target) {
            KeywordTarget.Genre -> null
            KeywordTarget.Protagonist -> protagonist
            is KeywordTarget.Supporting -> supportingCharacters.firstOrNull { it.id == target.characterId }
        }

    fun isAtSelectionCap(target: KeywordTarget): Boolean =
        when (target) {
            KeywordTarget.Genre -> genreSelectedCount >= GENRE_MAX_SELECTION
            else -> (character(target)?.featureCount ?: 0) >= FEATURE_MAX_SELECTION
        }

    fun isComplete(category: StoryTagCategory): Boolean =
        when (category) {
            StoryTagCategory.GENRE -> genrePicker.catalog != null && genreSelectedCount > 0
            StoryTagCategory.PROTAGONIST -> protagonist.featureCount > 0
            StoryTagCategory.SUPPORTING_CHARACTER -> true
        }

    fun isUnlocked(category: StoryTagCategory): Boolean =
        StoryTagCategory.entries
            .take(category.ordinal)
            .all { isComplete(it) }

    val canGenerateStorylines: Boolean
        get() =
            isComplete(StoryTagCategory.GENRE) &&
                isComplete(StoryTagCategory.PROTAGONIST) &&
                duplicateNameCharacterIds.isEmpty()

    val showDuplicateNameFooterError: Boolean
        get() = hasAttemptedGenerate && duplicateNameCharacterIds.isNotEmpty()

    val isFooterEnabled: Boolean
        get() = providedTags !is ProvidedTags.Failed

    /** 진입 판정이 끝나고 안내를 가릴 다이얼로그나 생성 요청이 없을 때만 인사와 키워드 안내를 받는다. */
    val tutorialScreen: CreateTutorialStage?
        get() =
            CreateTutorialStage.KEYWORD.takeIf {
                !isRestoring &&
                    !entryFailed &&
                    !isGeneratingStorylines &&
                    exitWarning == null &&
                    pendingRemoveCharacterId == null
            }

    companion object {
        const val PROTAGONIST_ID: Long = 0
        const val FIRST_SUPPORTING_ID: Long = 1
        const val GENRE_MAX_SELECTION: Int = 3
        const val FEATURE_MAX_SELECTION: Int = 3
        const val SUPPORTING_CHARACTER_MAX: Int = 5
        const val CUSTOM_TAG_MAX_LENGTH: Int = 15
        const val CHARACTER_NAME_MAX_LENGTH: Int = 30
    }
}

private fun normalizeName(name: String): String? {
    val normalized =
        Normalizer
            .normalize(name, Normalizer.Form.NFC)
            .filterNot(Char::isWhitespace)
            .lowercase()
    return normalized.ifEmpty { null }
}

sealed interface CreateKeywordIntent {
    sealed interface GenreInput : CreateKeywordIntent

    data class SearchGenres(
        val query: String,
    ) : GenreInput

    data class ExpandGenres(
        val expanded: Boolean,
    ) : GenreInput

    data class SelectGenre(
        val id: Long,
    ) : GenreInput

    data object RetryGenres : GenreInput

    data class SelectCategory(
        val category: StoryTagCategory,
    ) : CreateKeywordIntent

    data object GoPrevious : CreateKeywordIntent

    data object GoNext : CreateKeywordIntent

    data object GenerateStorylines : CreateKeywordIntent

    data object RetryTags : CreateKeywordIntent

    /** 진입 판정과 임시 저장. */
    sealed interface DraftIntent : CreateKeywordIntent

    /** 헤더의 임시 저장 버튼. */
    data object SaveDraft : DraftIntent

    /** 앱 백그라운드 전환. 실패와 충돌을 알리지 않는다. */
    data object SaveDraftInBackground : DraftIntent

    /** 진입 판정 실패 화면의 다시 시도. */
    data object RetryEntry : DraftIntent

    /** 저장 충돌 확인의 응답. 저장하기는 지금 내용으로 덮어쓴다. */
    data class ResolveDraftConflict(
        val overwrite: Boolean,
    ) : DraftIntent

    sealed interface ExitNavigation : CreateKeywordIntent

    /** 시스템 뒤로가기·헤더 닫기 — 퍼널 이탈. 저장하지 않은 입력이 있으면 먼저 경고한다. */
    data object LeaveFunnel : ExitNavigation

    /** 이탈 경고의 "나가기" — 저장하지 않은 입력을 버리고 나간다. */
    data object ConfirmLeaveFunnel : ExitNavigation

    data object DismissExitWarning : ExitNavigation

    data class ToggleProvidedTag(
        val target: KeywordTarget,
        val tagId: Long,
    ) : CreateKeywordIntent

    data class ToggleCustomTag(
        val target: KeywordTarget,
        val index: Int,
    ) : CreateKeywordIntent

    data class AddCustomTag(
        val target: KeywordTarget,
        val name: String,
    ) : CreateKeywordIntent

    data class ChangeCharacterName(
        val target: KeywordTarget,
        val name: String,
    ) : CreateKeywordIntent

    data class ChangeCharacterGender(
        val target: KeywordTarget,
        val gender: CharacterGender?,
    ) : CreateKeywordIntent

    data class ToggleSupportingCharacter(
        val characterId: Long,
    ) : CreateKeywordIntent

    data object ConfirmRemoveSupportingCharacter : CreateKeywordIntent

    data object DismissRemoveSupportingCharacter : CreateKeywordIntent

    data object AddSupportingCharacter : CreateKeywordIntent

    data class RemoveSupportingCharacter(
        val characterId: Long,
    ) : CreateKeywordIntent
}

sealed interface CreateKeywordEvent {
    data class GenreCatalogLoaded(
        val catalog: GenreCatalog,
    ) : CreateKeywordEvent

    data object GenreCatalogFailed : CreateKeywordEvent

    data class GenreQueryChanged(
        val query: String,
    ) : CreateKeywordEvent

    data class GenreExpandedChanged(
        val expanded: Boolean,
    ) : CreateKeywordEvent

    data class GenreSearchFinished(
        val query: String,
        val result: DomainResult<GenreCatalog>,
    ) : CreateKeywordEvent

    data class GenreSearchLoading(
        val query: String,
    ) : CreateKeywordEvent

    data class GenreSelected(
        val id: Long,
    ) : CreateKeywordEvent

    /** 키워드 임시 저장본이 도착했다. */
    data class SnapshotRestored(
        val snapshot: KeywordDraftSnapshot,
    ) : CreateKeywordEvent

    /** 되살릴 저장본이 없었다. 복원 대기만 끝낸다. */
    data object RestoreFinished : CreateKeywordEvent

    /** 입력 수위로 거절된 생성의 입력이 돌아왔다. 저장한 입력이 아니라 고칠 입력이다. */
    data class ContentRejected(
        val snapshot: KeywordDraftSnapshot,
    ) : CreateKeywordEvent

    data class EntryFailedChanged(
        val failed: Boolean,
    ) : CreateKeywordEvent

    data class ExitWarningChanged(
        val warning: FunnelExitWarning?,
    ) : CreateKeywordEvent

    data class TagsLoaded(
        val byCategory: Map<StoryTagCategory, List<StoryTag>>,
    ) : CreateKeywordEvent

    data object TagsLoadFailed : CreateKeywordEvent

    data object TagsReloadStarted : CreateKeywordEvent

    data class CategoryChanged(
        val category: StoryTagCategory,
    ) : CreateKeywordEvent

    data class ValidationFailed(
        val category: StoryTagCategory,
    ) : CreateKeywordEvent

    data object GenerateAttempted : CreateKeywordEvent

    data object StorylineGenerationStarted : CreateKeywordEvent

    data class ProvidedTagToggled(
        val target: KeywordTarget,
        val tagId: Long,
    ) : CreateKeywordEvent

    data class CustomTagToggled(
        val target: KeywordTarget,
        val index: Int,
    ) : CreateKeywordEvent

    data class CustomTagAdded(
        val target: KeywordTarget,
        val name: String,
    ) : CreateKeywordEvent

    data class CharacterNameChanged(
        val target: KeywordTarget,
        val name: String,
    ) : CreateKeywordEvent

    data class CharacterGenderChanged(
        val target: KeywordTarget,
        val gender: CharacterGender?,
    ) : CreateKeywordEvent

    data class SupportingCharacterToggled(
        val characterId: Long,
    ) : CreateKeywordEvent

    data class RemoveCharacterRequested(
        val characterId: Long?,
    ) : CreateKeywordEvent

    data object SupportingCharacterAdded : CreateKeywordEvent

    data class SupportingCharacterRemoved(
        val characterId: Long,
    ) : CreateKeywordEvent
}

sealed interface CreateKeywordEffect {
    /** 검증을 통과한 "스토리라인 만들기" — 스토리라인 선택 단계로 넘어간다. */
    data object NavigateToStoryline : CreateKeywordEffect

    /** 퍼널 이탈 확정. */
    data object ExitFunnel : CreateKeywordEffect

    /** 제작 탭 카드로 연 초안을 찾지 못해 새로 시작한다. */
    data object ShowDraftNotFound : CreateKeywordEffect
}

@HiltViewModel(assistedFactory = CreateKeywordViewModel.Factory::class)
class CreateKeywordViewModel
    @AssistedInject
    constructor(
        @Assisted private val draftId: String,
        private val storyCreationRepository: StoryCreationRepository,
        private val storylineGenerationStore: StorylineGenerationStore,
        private val analytics: Analytics,
        tutorialProgress: CreateTutorialProgress,
        @Assisted private val resume: Boolean = false,
        @Assisted("server") private val server: Boolean = false,
    ) : MviViewModel<CreateKeywordIntent, CreateKeywordUiState, CreateKeywordEvent, CreateKeywordEffect>(
            CreateKeywordUiState(),
        ) {
        private var tagsLoadJob: Job? = null
        private val genreSearch =
            GenreSearch(
                repository = storyCreationRepository,
                scope = viewModelScope,
                state = { uiState.value },
                onEvent = { dispatchEvent(it) },
            )

        /** 이탈을 시작했으면 저장을 기다리는 동안 큐에 쌓인 뒤로가기와 확인은 버린다. */
        private var isLeaving = false

        /** 진입 판정을 마쳤는지. 상태의 entryFailed 는 이벤트를 거쳐 늦게 내려가, 연달아 누른 다시 시도가 판정을 되풀이할 수 있다. */
        private var entryResolved = false

        /** 진입을 판정하는 중인지. 판정에 실패해 다시 시도를 기다리는 화면은 판정 중이 아니다. */
        private val isJudgingEntry: Boolean get() = !entryResolved && !uiState.value.entryFailed

        /** 복원을 기다리는 저장 요청. 스토어에 넘긴 뒤의 쓰기는 퍼널 스코프가 끝까지 진행한다. */
        private var saveRequest: Job? = null

        /** 판정을 마치기 전에는 걷힌 앞 화면의 저장을 기다리는 중일 수 있어 스토어의 저장 상태를 이 화면 것으로 그리지 않는다. */
        val draftSave: StateFlow<DraftSaveUiState> =
            combine(uiState, storylineGenerationStore.draftSave) { state, save ->
                if (state.isRestoring) DraftSaveUiState() else save
            }.stateIn(viewModelScope, SharingStarted.Eagerly, DraftSaveUiState())

        /** 첫 진입 안내. 화면이 보이는 동안 몰고 버튼을 받는다. */
        val tutorial =
            CreateTutorialController(
                scope = viewModelScope,
                progress = tutorialProgress,
                screen =
                    combine(uiState, draftSave) { state, save ->
                        state.tutorialScreen.takeIf { save.conflictVersion == null }
                    },
                report = { analytics.track(it.toAnalyticsEvent()) },
            )

        /** 서버 저장의 실패와 충돌 뒤 덮어쓰기 성공 안내. 판정 전에 온 안내는 걷힌 앞 화면의 저장 결과라 버린다. */
        val draftMessages = storylineGenerationStore.draftMessages.filter { !uiState.value.isRestoring }

        /** 스토어가 실제로 쓰기에 성공했을 때만 부른다. */
        private val trackDraftSaved = { analytics.track(AnalyticsEvent.DraftSaved(CreateStep.KEYWORD)) }

        init {
            storylineGenerationStore.bind(draftId)
            analytics.track(AnalyticsEvent.StoryCreateViewed)
            analytics.track(AnalyticsEvent.StoryCreateStepViewed(CreateStep.KEYWORD))
            startTagsLoad()
            genreSearch.loadCatalog()
            viewModelScope.launch { resolveEntry() }
            viewModelScope.launch {
                // 저장 버튼과 이탈 경고가 지금 입력으로 판정하도록 스토어에 미러링한다. 진입 판정 전 입력은 스토어가 버린다.
                uiState.collect { state ->
                    if (!state.isRestoring) storylineGenerationStore.updateKeyword(state.toKeywordSnapshot())
                }
            }
        }

        /** 진입 판정이 세션의 저장 위치를 정하고 저장해 둔 키워드를 되살린다. 새 제작은 새 ID 라 읽을 것이 없다. */
        private suspend fun resolveEntry() {
            storylineGenerationStore.closeAbandonedKeywordStage()
            // 앞 화면의 저장을 기다리는 사이 닫았으면 판정을 이어 가지 않는다.
            if (isLeaving) return
            when (storylineGenerationStore.ensureRestored(resume, server)) {
                FunnelEntryOutcome.FAILED -> {
                    dispatchEvent(CreateKeywordEvent.EntryFailedChanged(true))
                    return
                }

                FunnelEntryOutcome.NOT_FOUND -> dispatchEffect(CreateKeywordEffect.ShowDraftNotFound)

                FunnelEntryOutcome.READY -> Unit
            }
            entryResolved = true
            dispatchEvent(CreateKeywordEvent.EntryFailedChanged(false))
            storylineGenerationStore.takeRejectedKeyword()?.let { rejected ->
                // 거절된 입력은 저장한 입력이 아니라 고칠 입력이라, 돌려받기 전의 빈 입력을 기준으로 둔다.
                storylineGenerationStore.startKeywordDraft(baseline = uiState.value.toKeywordSnapshot(), stored = null)
                dispatchEvent(CreateKeywordEvent.ContentRejected(rejected))
                return
            }
            // 다른 기기에서 스토리라인 단계로 넘어간 초안이면 그 단계로 간다.
            if (storylineGenerationStore.state.value !is StorylineGenerationState.Idle) {
                dispatchEffect(CreateKeywordEffect.NavigateToStoryline)
                return
            }
            val snapshot = storylineGenerationStore.takeRestoredKeyword()
            if (snapshot != null) {
                // 화면에 옮긴 모양을 기준으로 둔다. 저장본에 없던 빈 섹션이 생겨도 저장하지 않은 변경으로 세지 않는다.
                storylineGenerationStore.startKeywordDraft(
                    baseline = snapshot.toKeywordUiState(uiState.value).toKeywordSnapshot(),
                    stored = snapshot,
                )
                dispatchEvent(CreateKeywordEvent.SnapshotRestored(snapshot))
            } else {
                storylineGenerationStore.startKeywordDraft(baseline = uiState.value.toKeywordSnapshot(), stored = null)
                dispatchEvent(CreateKeywordEvent.RestoreFinished)
            }
        }

        private fun startTagsLoad(showLoading: Boolean = false) {
            if (tagsLoadJob?.isActive == true) return
            tagsLoadJob =
                viewModelScope.launch {
                    if (showLoading) dispatchEvent(CreateKeywordEvent.TagsReloadStarted)
                    when (val result = storyCreationRepository.tags()) {
                        is DomainResult.Success -> {
                            dispatchEvent(CreateKeywordEvent.TagsLoaded(result.value.groupBy(StoryTag::category)))
                        }

                        is DomainResult.Failure -> dispatchEvent(CreateKeywordEvent.TagsLoadFailed)
                    }
                }
        }

        override suspend fun handleIntent(intent: CreateKeywordIntent) {
            val state = uiState.value
            when (intent) {
                is CreateKeywordIntent.GenreInput -> genreSearch.handle(intent)
                is CreateKeywordIntent.SelectCategory ->
                    if (state.isUnlocked(intent.category)) moveToCategory(state, intent.category)

                CreateKeywordIntent.GoPrevious ->
                    state.activeCategory.previous?.let { moveToCategory(state, it) }

                CreateKeywordIntent.GoNext -> goNext(state)
                CreateKeywordIntent.GenerateStorylines -> generateStorylines(state)
                is CreateKeywordIntent.DraftIntent -> handleDraftIntent(intent, state)
                is CreateKeywordIntent.ExitNavigation -> handleExitNavigation(intent, state)

                CreateKeywordIntent.RetryTags ->
                    if (state.providedTags is ProvidedTags.Failed) {
                        startTagsLoad(showLoading = true)
                    }

                else -> handleKeywordInput(state, intent)
            }
        }

        private suspend fun handleExitNavigation(
            intent: CreateKeywordIntent.ExitNavigation,
            state: CreateKeywordUiState,
        ) {
            when (intent) {
                // 무엇을 잃는지에 따라 경고 문구가 갈린다. 입력한 것도 저장한 것도 없으면 묻지 않고 나간다.
                CreateKeywordIntent.LeaveFunnel -> {
                    if (isLeaving) return
                    // 미러링 수집이 UiState 보다 늦게 돌아도 지금 입력으로 가른다.
                    if (!state.isRestoring) storylineGenerationStore.updateKeyword(state.toKeywordSnapshot())
                    // 판정 중인 화면에는 입력이 없고, 스토어의 저장 상태는 걷힌 앞 화면의 것일 수 있다. 그 저장은 이탈이 기다린다.
                    val warning =
                        if (isJudgingEntry) {
                            null
                        } else {
                            val unsaved = storylineGenerationStore.draftSave.value.hasUnsavedChanges
                            val saved = storylineGenerationStore.hasSavedDraft()
                            when {
                                unsaved && saved -> FunnelExitWarning.UNSAVED_CHANGES
                                unsaved -> FunnelExitWarning.UNSAVED_INPUT
                                saved -> FunnelExitWarning.SAVED_DRAFT
                                else -> null
                            }
                        }
                    if (warning != null) {
                        dispatchEvent(CreateKeywordEvent.ExitWarningChanged(warning))
                    } else {
                        analytics.track(AnalyticsEvent.CreateExitButtonClicked(CreateStep.KEYWORD))
                        leaveFunnel()
                    }
                }

                CreateKeywordIntent.ConfirmLeaveFunnel -> {
                    if (isLeaving) return
                    analytics.track(AnalyticsEvent.CreateExitButtonClicked(CreateStep.KEYWORD))
                    dispatchEvent(CreateKeywordEvent.ExitWarningChanged(null))
                    leaveFunnel()
                }

                CreateKeywordIntent.DismissExitWarning ->
                    dispatchEvent(CreateKeywordEvent.ExitWarningChanged(null))
            }
        }

        private suspend fun handleKeywordInput(
            state: CreateKeywordUiState,
            intent: CreateKeywordIntent,
        ) {
            when (intent) {
                is CreateKeywordIntent.ToggleProvidedTag ->
                    state.providedTagToggleEvent(intent)?.let { dispatchEvent(it) }

                is CreateKeywordIntent.ToggleCustomTag ->
                    state.customTagToggleEvent(intent)?.let { dispatchEvent(it) }

                is CreateKeywordIntent.AddCustomTag ->
                    state.customTagAddEvent(intent)?.let {
                        analytics.track(AnalyticsEvent.AddTagSubmitted(intent.target.category.name))
                        dispatchEvent(it)
                    }

                is CreateKeywordIntent.ChangeCharacterName ->
                    dispatchEvent(
                        CreateKeywordEvent.CharacterNameChanged(
                            target = intent.target,
                            name = intent.name.take(CreateKeywordUiState.CHARACTER_NAME_MAX_LENGTH),
                        ),
                    )

                is CreateKeywordIntent.ChangeCharacterGender ->
                    dispatchEvent(CreateKeywordEvent.CharacterGenderChanged(intent.target, intent.gender))

                else -> state.supportingCharacterEvent(intent)?.let { dispatchEvent(it) }
            }
        }

        /** 같은 카테고리 재선택은 이동이 아니라 이벤트를 내지 않는다. */
        private suspend fun moveToCategory(
            state: CreateKeywordUiState,
            category: StoryTagCategory,
        ) {
            if (category != state.activeCategory) {
                analytics.track(
                    AnalyticsEvent.TagCategorySelected(
                        from = state.activeCategory.name,
                        to = category.name,
                        forward = category.ordinal > state.activeCategory.ordinal,
                    ),
                )
            }
            dispatchEvent(CreateKeywordEvent.CategoryChanged(category))
        }

        private suspend fun goNext(state: CreateKeywordUiState) {
            if (state.isComplete(state.activeCategory)) {
                state.activeCategory.next?.let { moveToCategory(state, it) }
            } else {
                dispatchEvent(CreateKeywordEvent.ValidationFailed(state.activeCategory))
            }
        }

        private suspend fun handleDraftIntent(
            intent: CreateKeywordIntent.DraftIntent,
            state: CreateKeywordUiState,
        ) {
            when (intent) {
                // 버튼은 복원 중에도 눌리므로 복원이 화면에 반영될 때까지 기다렸다가 지금 입력을 스토어 저장에 넘긴다. 기다리지
                // 않으면 아직 비어 있는 입력을 저장해 저장본을 지운다. 판정을 마치지 못했거나 생성을 시작했으면 저장하지 않는다.
                CreateKeywordIntent.SaveDraft, CreateKeywordIntent.SaveDraftInBackground -> {
                    val previous = saveRequest?.takeIf { it.isActive }
                    saveRequest =
                        viewModelScope.launch {
                            previous?.join()
                            val ready = uiState.first { !it.isRestoring || it.entryFailed }
                            if (ready.isRestoring || ready.isGeneratingStorylines) return@launch
                            storylineGenerationStore.updateKeyword(ready.toKeywordSnapshot())
                            storylineGenerationStore.saveDraft(
                                notify = intent == CreateKeywordIntent.SaveDraft,
                                onSaved = trackDraftSaved,
                            )
                        }
                }

                CreateKeywordIntent.RetryEntry -> if (state.entryFailed && !entryResolved) resolveEntry()
                is CreateKeywordIntent.ResolveDraftConflict ->
                    storylineGenerationStore.resolveConflict(intent.overwrite, onSaved = trackDraftSaved)
            }
        }

        /**
         * 키워드 단계 이탈. 저장하지 않은 입력은 사용자가 버리기로 한 것이라 여기서 저장하지 않는다.
         *
         * 뒤 단계의 진행 중 레코드가 이 초안에 있으면 건드리지 않는다 — 서버에서 실제로 돌고 있는
         * 복구 대상이 우선한다. 그 판정과 정리는 스토어가 소유하므로 여기서는 넘기기만 한다.
         */
        private suspend fun leaveFunnel() {
            isLeaving = true
            // 복원을 기다리던 저장 요청이 스토어에 넘어간 뒤 떠난다. 넘어간 저장은 스토어가 이탈 전에 기다린다.
            // 판정 중이면 요청이 넘길 입력이 없고 판정도 더 잇지 않아 요청이 풀리지 않으므로 버린다.
            if (isJudgingEntry) saveRequest?.cancel() else saveRequest?.join()
            storylineGenerationStore.leaveFunnel()
            dispatchEffect(CreateKeywordEffect.ExitFunnel)
        }

        /**
         * 요청을 시작하면서 동시에 스토리라인 단계로 전환한다 — 로딩은 다음 단계 화면이 그리고,
         * 이 화면은 스토리라인 목적지로 대체되어 사라지므로 진행 플래그는 해제하지 않는다.
         * 실행은 스토어의 퍼널 스코프가 담아 이 ViewModel 이 죽어도 계속된다.
         */
        private suspend fun generateStorylines(state: CreateKeywordUiState) {
            dispatchEvent(CreateKeywordEvent.GenerateAttempted)
            if (!state.canGenerateStorylines) return
            if (state.isGeneratingStorylines) return
            // 진행 중인 키워드 저장이 끝나 정해진 서버 버전을 생성 요청 기록에 싣는다. 앞 버전이 실리면 그 기록으로 복구한 뒤의 저장이 충돌한다.
            saveRequest?.join()
            storylineGenerationStore.awaitDraftSave()
            dispatchEvent(CreateKeywordEvent.StorylineGenerationStarted)
            analytics.track(AnalyticsEvent.StoryGenerationRequested)
            val characterTags =
                (state.providedTags as? ProvidedTags.Loaded)
                    ?.byCategory
                    ?.values
                    ?.flatten()
                    .orEmpty()
            storylineGenerationStore.cacheTags(
                (
                    characterTags +
                        state.genrePicker.catalog
                            ?.genres
                            .orEmpty()
                ).distinctBy(StoryTag::id),
            )
            storylineGenerationStore.generate(state.toGenerationInput())
            dispatchEffect(CreateKeywordEffect.NavigateToStoryline)
        }

        override fun reduce(
            state: CreateKeywordUiState,
            event: CreateKeywordEvent,
        ): CreateKeywordUiState = reduceKeywordState(state, event)

        @AssistedFactory
        interface Factory {
            fun create(
                draftId: String,
                resume: Boolean,
                @Assisted("server") server: Boolean,
            ): CreateKeywordViewModel
        }
    }

/** 선택 상한에 걸리면 이벤트를 내지 않는다. 판정 재료가 모두 상태라 상태 옆에 둔다. */
private fun CreateKeywordUiState.providedTagToggleEvent(
    intent: CreateKeywordIntent.ToggleProvidedTag,
): CreateKeywordEvent? {
    if (intent.target == KeywordTarget.Genre &&
        (isRestoring || genrePicker.catalog?.genres?.none { it.id == intent.tagId } != false)
    ) {
        return null
    }
    val selecting =
        when (intent.target) {
            KeywordTarget.Genre -> intent.tagId !in selectedGenreTagIds
            else -> character(intent.target)?.let { intent.tagId !in it.selectedTagIds } ?: return null
        }
    if (selecting && isAtSelectionCap(intent.target)) return null
    return CreateKeywordEvent.ProvidedTagToggled(intent.target, intent.tagId)
}

private fun CreateKeywordUiState.customTagToggleEvent(
    intent: CreateKeywordIntent.ToggleCustomTag,
): CreateKeywordEvent? {
    val customTags = character(intent.target)?.customTags ?: return null
    val tag = customTags.getOrNull(intent.index) ?: return null
    if (!tag.selected && isAtSelectionCap(intent.target)) return null
    return CreateKeywordEvent.CustomTagToggled(intent.target, intent.index)
}

private fun CreateKeywordUiState.customTagAddEvent(intent: CreateKeywordIntent.AddCustomTag): CreateKeywordEvent? {
    if (intent.target == KeywordTarget.Genre) return null
    val name = intent.name.trim().take(CreateKeywordUiState.CUSTOM_TAG_MAX_LENGTH)
    if (name.isEmpty()) return null
    if (isAtSelectionCap(intent.target)) return null
    return CreateKeywordEvent.CustomTagAdded(intent.target, name)
}

/** 자동 저장할 편집 상태. 선택 해제된 커스텀 키워드도 그대로 담는다. */
internal fun CreateKeywordUiState.toKeywordSnapshot(): KeywordDraftSnapshot =
    KeywordDraftSnapshot(
        selectedGenreTagIds = selectedGenreTagIds.toList(),
        addedGenreTagIds = addedGenreTagIds,
        customGenreTags = customGenreTags.map { KeywordCustomTagSnapshot(it.name, it.selected) },
        protagonist = protagonist.toSnapshot(),
        supportingCharacters = supportingCharacters.map { it.toSnapshot() },
    )

private fun KeywordCharacter.toSnapshot(): KeywordCharacterSnapshot =
    KeywordCharacterSnapshot(
        name = name,
        gender = gender,
        selectedTagIds = selectedTagIds.toList(),
        customTags = customTags.map { KeywordCustomTagSnapshot(it.name, it.selected) },
    )

/**
 * 저장본으로 화면 상태를 되살린다. 인물 식별자는 화면 로컬 값이라 저장하지 않고 다시 매긴다.
 * 활성 카테고리는 담지 않아 항상 첫 탭에서 시작한다 — 완료된 카테고리는 잠금이 풀려 있어
 * 사용자가 바로 이동할 수 있다.
 */
internal fun KeywordDraftSnapshot.toKeywordUiState(base: CreateKeywordUiState): CreateKeywordUiState {
    val supporting =
        supportingCharacters.mapIndexed { index, character ->
            KeywordCharacter(
                id = CreateKeywordUiState.FIRST_SUPPORTING_ID + index,
                name = character.name,
                gender = character.gender,
                selectedTagIds = character.selectedTagIds.toSet(),
                customTags = character.customTags.map { CustomTag(it.name, it.selected) },
            )
        }
    return base.copy(
        isRestoring = false,
        selectedGenreTagIds = selectedGenreTagIds.toSet(),
        addedGenreTagIds = addedGenreTagIds,
        customGenreTags = customGenreTags.map { CustomTag(it.name, it.selected) },
        protagonist =
            KeywordCharacter(
                id = CreateKeywordUiState.PROTAGONIST_ID,
                name = protagonist.name,
                gender = protagonist.gender,
                selectedTagIds = protagonist.selectedTagIds.toSet(),
                customTags = protagonist.customTags.map { CustomTag(it.name, it.selected) },
            ),
        // 저장본에 인물이 없으면 진입 때와 같이 빈 섹션 하나를 놓는다.
        supportingCharacters =
            supporting.ifEmpty {
                listOf(KeywordCharacter(id = CreateKeywordUiState.FIRST_SUPPORTING_ID))
            },
        nextSupportingId = CreateKeywordUiState.FIRST_SUPPORTING_ID + supporting.size.coerceAtLeast(1),
    )
}

internal fun CreateKeywordUiState.toGenerationInput(): StorylineGenerationInput =
    StorylineGenerationInput(
        genreTagIds = selectedGenreTagIds.toList(),
        customGenreTags = emptyList(),
        protagonist = protagonist.toCharacterInput(),
        // 비워 둔 인물도 한 명으로 세어 AI 가 그 자리를 채우므로 걸러내지 않는다.
        supportingCharacters = supportingCharacters.map(KeywordCharacter::toCharacterInput),
    )

private fun KeywordCharacter.toCharacterInput(): StoryCharacterInput =
    StoryCharacterInput(
        name = name.trim().ifEmpty { null },
        gender = gender,
        featureTagIds = selectedTagIds.toList(),
        customTags = customTags.filter(CustomTag::selected).map(CustomTag::name),
    )

val StoryTagCategory.previous: StoryTagCategory? get() = StoryTagCategory.entries.getOrNull(ordinal - 1)
val StoryTagCategory.next: StoryTagCategory? get() = StoryTagCategory.entries.getOrNull(ordinal + 1)

val StoryTagCategory.required: Boolean get() = this != StoryTagCategory.SUPPORTING_CHARACTER
