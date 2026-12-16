package app.manyak.chat.room.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.entity.CreditShortageTrigger
import app.manyak.analytics.entity.MessageInputMode
import app.manyak.analytics.entity.ReportSource
import app.manyak.chat.domain.ChatPreferencesRepository
import app.manyak.chat.domain.ChatRepository
import app.manyak.chat.entity.ChatDetail
import app.manyak.chat.entity.ChatInputMode
import app.manyak.chat.entity.ChatStreamEvent
import app.manyak.chat.entity.GeneratingTurn
import app.manyak.chat.room.presentation.composer.ChatComposerState
import app.manyak.chat.room.presentation.composer.addBlock
import app.manyak.chat.room.presentation.composer.chatTurnCost
import app.manyak.chat.room.presentation.composer.removeBlock
import app.manyak.chat.room.presentation.composer.updateBlock
import app.manyak.chat.room.presentation.suggestion.ChatSuggestions
import app.manyak.chat.room.presentation.suggestion.FilledSuggestion
import app.manyak.chat.room.presentation.suggestion.SuggestionOrigin
import app.manyak.chat.room.presentation.suggestion.chatSuggestions
import app.manyak.chat.room.presentation.suggestion.choiceOrigin
import app.manyak.chat.room.presentation.suggestion.composerOrigin
import app.manyak.chat.room.presentation.suggestion.normalizeSuggestion
import app.manyak.chat.room.presentation.suggestion.randomSuggestionPosition
import app.manyak.chat.room.presentation.suggestion.shouldGenerateChoices
import app.manyak.common.domain.credit.AttendanceClaimer
import app.manyak.common.domain.credit.CreditPolicyRepository
import app.manyak.common.domain.credit.CreditTransactionReader
import app.manyak.common.domain.credit.TrialsRepository
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.error.HttpStatus
import app.manyak.common.domain.error.map
import app.manyak.common.domain.error.serverStatus
import app.manyak.common.domain.user.UserProfileRepository
import app.manyak.common.presentation.credit.CreditHistoryController
import app.manyak.common.presentation.credit.CreditShortageController
import app.manyak.common.presentation.mvi.MviViewModel
import app.manyak.designsystem.component.isAllowedCharacterImageUrl
import app.manyak.report.domain.ReportRepository
import app.manyak.report.presentation.StoryReportController
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * 채팅방. 상세 조회 렌더에 더해 턴 진행(SSE)과 재생성, 입력 수정, 끊긴 생성의 이어받기, 포크, 추천 입력과
 * 선택지를 맡는다.
 *
 * 턴 진행, 재생성, 입력 수정, 이어받기가 확정 목록과 전송 잠금을 함께 바꾸므로 한 클래스에 둔다. 나누면 같은 정본을
 * 여러 곳이 고치게 된다. 이 정본을 고치지 않는 투어, 모델과 긴 응답 저장, 새 채팅과 공유는 컨트롤러가 맡는다.
 */
@Suppress("TooManyFunctions", "LargeClass")
@HiltViewModel(assistedFactory = ChatRoomViewModel.Factory::class)
class ChatRoomViewModel
    @AssistedInject
    constructor(
        @Assisted private val chatId: String,
        private val chatRepository: ChatRepository,
        private val reportRepository: ReportRepository,
        private val preferences: ChatPreferencesRepository,
        private val trialsRepository: TrialsRepository,
        private val creditPolicyRepository: CreditPolicyRepository,
        private val profileRepository: UserProfileRepository,
        attendance: AttendanceClaimer,
        creditTransactions: CreditTransactionReader,
        private val analytics: Analytics,
    ) : MviViewModel<ChatRoomIntent, ChatRoomUiState, ChatRoomEvent, ChatRoomEffect>(ChatRoomUiState()) {
        private var preferencesJob: Job? = null
        private var loadJob: Job? = null
        private var streamJob: Job? = null

        /** 신고 절차는 스토리 상세와 같아 공유 신고 컨트롤러가 소유한다. */
        private val report =
            StoryReportController(
                scope = viewModelScope,
                repository = reportRepository,
                analytics = analytics,
                source = ReportSource.CHAT,
                emit = { change -> dispatchEvent(ChatRoomEvent.Report(change)) },
                notify = { submitted ->
                    dispatchEffect(
                        if (submitted) ChatRoomEffect.ShowReportSubmitted else ChatRoomEffect.ShowReportFailed,
                    )
                },
            )

        /** 이프 부족 시트의 출석과 충전은 간편 제작과 같아 공유 컨트롤러가 소유한다. */
        private val creditShortage =
            CreditShortageController(
                scope = viewModelScope,
                attendance = attendance,
                profiles = profileRepository,
                emit = { sheet -> dispatchEvent(ChatRoomEvent.CreditShortageChanged(sheet)) },
                notify = { outcome -> dispatchEffect(ChatRoomEffect.ShowAttendanceOutcome(outcome)) },
            )

        /** 채팅 메뉴의 이프 내역은 이프 충전의 내역 탭과 같은 목록이라 공유 컨트롤러가 조회한다. */
        private val creditHistory =
            CreditHistoryController(
                scope = viewModelScope,
                reader = creditTransactions,
                emit = { change -> dispatchEvent(ChatRoomEvent.CreditHistoryChanged(change)) },
            )

        private val tour =
            ChatTourController(
                scope = viewModelScope,
                chatId = chatId,
                preferences = preferences,
                analytics = analytics,
                emit = { event -> dispatchEvent(event) },
                isRoomEmpty = { !isGenerating && turns.isEmpty() },
            )

        private val settings =
            ChatSettingsController(
                scope = viewModelScope,
                chatId = chatId,
                repository = chatRepository,
                emit = { event -> dispatchEvent(event) },
                notify = { effect -> dispatchEffect(effect) },
            )

        private val menu =
            ChatMenuController(
                scope = viewModelScope,
                chatId = chatId,
                repository = chatRepository,
                analytics = analytics,
                emit = { event -> dispatchEvent(event) },
                notify = { effect -> dispatchEffect(effect) },
            )

        private var choicesJob: Job? = null
        private var choicesToggleJob: Job? = null
        private var regenerateCooldownJob: Job? = null
        private var deleteJob: Job? = null
        private var realtimeImageNudgeJob: Job? = null
        private var realtimeImageNudgePending = false

        /**
         * 의도 처리기가 읽는 정본.
         *
         * `uiState` 를 읽어 다음 값을 만들지 않는다 — 사건은 별도 코루틴이 reduce 하므로 앞서 보낸
         * 사건이 아직 반영되지 않았을 수 있고, 그러면 빠르게 친 입력이나 방금 받은 선택지가 조용히
         * 어긋난다. 이 값들은 단일 소비자인 [handleIntent] 와 그것이 띄운 작업 안에서만 바뀐다.
         */
        private var composer = ChatComposerState()
        private var turns: List<ChatRoomTurn> = emptyList()
        private var suggestedInputs: List<String> = emptyList()
        private var choicesEnabled = true
        private var realtimeImageEnabled = false
        private var hintUnseen = false

        /**
         * 따라가는 생성의 수명. 화면 잠금은 이 값이 열리고 끝나는 순간 같은 사건으로 바뀐다. [streamJob] 은 수신을
         * 끊어도 서버에서 생성이 이어지고 생성이 끝난 뒤에도 잠깐 살아 있어 가드로 쓰지 않는다.
         */
        private var generation: Generation = Generation.Idle

        private val isGenerating: Boolean
            get() = generation is Generation.Active

        /**
         * 앱이 보이는지. 끊는 순간에 받는 중이 아니었던 생성(삭제를 기다리거나 결과를 확정하는 중)도 나중에 이어받을 때
         * 이 값을 보고 받지 않는다. 화면이 보이기 전에 시작한 첫 진입의 수신을 멈추지 않도록 보이는 것으로 시작한다.
         */
        private var isForeground = true

        /** 채우기로 입력창에 넣어 둔 추천 원문. 전송에 성공하면 비운다. */
        private var filled: FilledSuggestion? = null

        /** 입력을 고치는 중인 턴. 수정이 완료돼야 비우고 실패와 거절에는 남겨 다시 보낼 수 있게 한다. */
        private var editing: TurnEditing? = null

        private var turnConfirm: TurnConfirm? = null

        /** 포크 요청 중인지. 성공한 뒤에는 방이 바뀔 때까지 켜 둔다. */
        private var isForking = false

        private val random = Random.Default

        private val suggestions: ChatSuggestions
            get() = chatSuggestions(turns.lastOrNull(), suggestedInputs, choicesEnabled)

        init {
            analytics.track(AnalyticsEvent.ChatViewed(chatId))
            preferencesJob =
                viewModelScope.launch {
                    composer = composer.convertTo(preferences.inputMode())
                    choicesEnabled = preferences.choicesEnabled()
                    realtimeImageEnabled = preferences.realtimeImageEnabled()
                    hintUnseen = !preferences.isChoicesHintSeen()
                    tour.restore()
                    dispatchEvent(
                        ChatRoomEvent.PreferencesLoaded(
                            composer = composer,
                            choicesEnabled = choicesEnabled,
                            realtimeImageEnabled = realtimeImageEnabled,
                            hintUnseen = hintUnseen,
                        ),
                    )
                }
            viewModelScope.launch {
                profileRepository.profile.collect { profile ->
                    dispatchEvent(ChatRoomEvent.CreditBalanceChanged(profile?.creditBalance))
                }
            }
            load()
        }

        override suspend fun handleIntent(intent: ChatRoomIntent) {
            if (isForking && intent.isLockedWhileForking) return
            intent.analyticsEvent(chatId, composer)?.let(analytics::track)
            handleComposerAction(intent)
        }

        private suspend fun handleComposerAction(intent: ChatRoomIntent) {
            when (intent) {
                ChatRoomIntent.Retry -> load()

                ChatRoomIntent.SettingsOpened -> dispatchEvent(ChatRoomEvent.SettingsChanged(true, false))

                ChatRoomIntent.SettingsClosed -> dispatchEvent(ChatRoomEvent.SettingsChanged(false, false))

                ChatRoomIntent.RealtimeImageNudgeDismissed -> dispatchEvent(ChatRoomEvent.SettingsChanged(true, false))

                is ChatRoomIntent.PlainTextChanged -> updateComposer(composer.copy(plainText = intent.text))

                is ChatRoomIntent.BlockValueChanged ->
                    updateComposer(composer.copy(blocks = composer.blocks.updateBlock(intent.id, intent.value)))

                is ChatRoomIntent.BlockAdded ->
                    updateComposer(composer.copy(blocks = composer.blocks.addBlock(intent.type)))

                is ChatRoomIntent.BlockRemoved ->
                    updateComposer(composer.copy(blocks = composer.blocks.removeBlock(intent.id)))

                is ChatRoomIntent.InputModeChanged -> {
                    updateComposer(composer.convertTo(intent.mode))
                    preferences.setInputMode(intent.mode)
                }

                is ChatRoomIntent.ChoicesEnabledChanged -> {
                    choicesEnabled = intent.enabled
                    // 끄면 그리지도 만들지도 않는다. 켜는 순간은 생성 시점 중 하나다.
                    choicesJob?.cancel()
                    dispatchEvent(ChatRoomEvent.ChoicesEnabledChanged(intent.enabled))
                    preferences.setChoicesEnabled(intent.enabled)
                    // 켜기·끄기를 연타하면 그때마다 생성 요청이 나간다. 스위치는 바로 바꾸되
                    // 생성은 손이 멈춘 뒤 마지막 값으로만 한 번 보낸다.
                    choicesToggleJob?.cancel()
                    choicesToggleJob =
                        viewModelScope.launch {
                            delay(CHOICES_TOGGLE_DEBOUNCE_MILLIS)
                            generateChoices()
                        }
                }

                is ChatRoomIntent.RealtimeImageEnabledChanged -> {
                    realtimeImageEnabled = intent.enabled
                    dispatchEvent(ChatRoomEvent.RealtimeImageEnabledChanged(intent.enabled))
                    preferences.setRealtimeImageEnabled(intent.enabled)
                }

                ChatRoomIntent.Sent -> {
                    val userInput = composer.toUserInput()
                    val origin = composerOrigin(userInput, filled)
                    startTurn(userInput, inputMode = composer.mode.messageInputMode) { realtimeImage ->
                        chatRepository.turnStream(chatId, userInput, origin, realtimeImage, turns.lastOrNull()?.id)
                    }
                }

                else -> handleRoomAction(intent)
            }
        }

        private suspend fun handleRoomAction(intent: ChatRoomIntent) {
            when (intent) {
                is ChatRoomIntent.OpenCharacterImage ->
                    if (isAllowedCharacterImageUrl(intent.imageUrl)) {
                        analytics.track(AnalyticsEvent.ChatCharacterImageClicked(chatId))
                        dispatchEvent(ChatRoomEvent.ImageViewerChanged(intent.imageUrl))
                    }

                ChatRoomIntent.CloseImageViewer -> dispatchEvent(ChatRoomEvent.ImageViewerChanged(null))

                ChatRoomIntent.DeleteConfirmed -> delete()

                ChatRoomIntent.Backgrounded, ChatRoomIntent.Foregrounded ->
                    onForegroundChanged(foreground = intent == ChatRoomIntent.Foregrounded)

                is ChatRoomIntent.LongResponseEnabledChanged -> settings.changeLongResponse(intent.enabled)

                is ChatRoomIntent.ModelSelected -> settings.changeModel(intent.model)

                // 실패는 캐시된 잔액을 그대로 두는 것으로 흡수한다.
                ChatRoomIntent.MenuOpened -> viewModelScope.launch { profileRepository.refresh() }

                ChatRoomIntent.NewChatRequested ->
                    menu.startNewChat(uiState.value.storyId.takeIf { uiState.value.hasStory })

                ChatRoomIntent.ShareRequested -> menu.share(turnCount = turns.size)

                is ChatRoomIntent.Report ->
                    report.handle(
                        intent.action,
                        uiState.value.storyId.takeIf { uiState.value.hasStory },
                        uiState.value.report,
                    )

                else -> handleTurnAction(intent)
            }
        }

        /** 확정 턴의 버튼과 그 확인 창. 다시 생성, 입력 수정과 포크다. */
        private suspend fun handleTurnAction(intent: ChatRoomIntent) {
            when (intent) {
                is ChatRoomIntent.RegenerateRequested -> requestRegenerate(intent.turnId)

                is ChatRoomIntent.EditRequested -> openEditor(intent.turnId)

                is ChatRoomIntent.EditDraftChanged ->
                    editing?.let { current -> updateEditing(current.copy(draft = intent.text)) }

                ChatRoomIntent.EditCancelled -> updateEditing(null)

                ChatRoomIntent.EditSubmitted -> submitEdit()

                is ChatRoomIntent.ForkRequested -> requestFork(intent.turnId)

                ChatRoomIntent.TurnConfirmAccepted -> acceptTurnConfirm()

                ChatRoomIntent.TurnConfirmDismissed -> showTurnConfirm(null)

                else -> handleSuggestion(intent)
            }
        }

        private suspend fun handleCreditShortage(intent: ChatRoomIntent.CreditShortage) {
            when (intent) {
                ChatRoomIntent.CreditShortageCharge -> {
                    analytics.track(AnalyticsEvent.CreditShortageChargeButtonClicked(CreditShortageTrigger.CHAT_TURN))
                    creditShortage.charge {
                        dispatchEffect(ChatRoomEffect.OpenCreditCharge)
                        true
                    }
                }

                ChatRoomIntent.CreditShortageAttendance -> {
                    analytics.track(
                        AnalyticsEvent.CreditShortageAttendanceButtonClicked(CreditShortageTrigger.CHAT_TURN),
                    )
                    creditShortage.claimAttendance()
                }

                ChatRoomIntent.CreditShortageDismissed -> creditShortage.dismiss()
            }
        }

        private suspend fun handleCreditHistory(intent: ChatRoomIntent.CreditHistory) {
            when (intent) {
                ChatRoomIntent.CreditHistoryOpened, ChatRoomIntent.CreditHistoryRetried -> creditHistory.load()

                ChatRoomIntent.CreditHistoryLoadMore ->
                    uiState.value.creditHistory?.let { history -> creditHistory.loadMore(history) }

                ChatRoomIntent.CreditHistoryRefresh ->
                    uiState.value.creditHistory?.let { history -> creditHistory.refresh(history) }

                // 읽던 페이지를 먼저 버린다. 닫은 뒤 늦게 온 응답이 내역 화면을 되살리지 않는다.
                ChatRoomIntent.CreditHistoryClosed -> {
                    creditHistory.cancel()
                    dispatchEvent(ChatRoomEvent.CreditHistoryClosed)
                }
            }
        }

        /** 시트를 연다. 보낸 입력은 이미 컴포저에 그대로 있거나 되돌아가 있다. */
        private suspend fun showCreditShortage() {
            analytics.track(AnalyticsEvent.CreditShortageShown(CreditShortageTrigger.CHAT_TURN))
            creditShortage.open()
        }

        /** 클릭은 확인 전에 센다. 확인 창을 닫아도 버튼을 누른 것이다. */
        private suspend fun requestRegenerate(turnId: Long) {
            // 화면이 본 마지막 턴과 지금 마지막 턴이 다르면 낡은 클릭이다.
            val turn = turns.lastOrNull()?.takeIf { last -> last.id == turnId } ?: return
            analytics.track(AnalyticsEvent.RegenerateTurnButtonClicked(chatId, turnNumber = turns.size))
            if (canConfirmGeneration()) showTurnConfirm(TurnConfirm.Regenerate(turn.id))
        }

        private suspend fun regenerate(turnId: Long) {
            val turn = turns.lastOrNull()?.takeIf { last -> last.id == turnId } ?: return
            startTurn(userInput = turn.userInput, kind = GenerationKind.Regenerate(turn.id)) { realtimeImage ->
                chatRepository.regenerateTurn(chatId, turn.id, realtimeImage)
            }
        }

        private suspend fun openEditor(turnId: Long) {
            // 생성 중에는 버튼이 잠겨 있다. 접근성 서비스의 반복 클릭도 같이 버린다.
            if (isGenerating) return
            val index = turns.indexOfFirst { turn -> turn.id == turnId }
            if (index == -1) return
            analytics.track(AnalyticsEvent.ChatEditButtonClicked(chatId, turnNumber = index + 1))
            updateEditing(TurnEditing(turnId = turnId, draft = turns[index].userInput))
        }

        /** 앞뒤 공백을 뺀 입력을 보낸다. 확인 창은 뒤 턴이 사라지는지에 따라 문구와 색이 다르다. */
        private suspend fun submitEdit() {
            val current = editing ?: return
            val index = turns.indexOfFirst { turn -> turn.id == current.turnId }
            if (index == -1 || !canSubmitEdit(turns[index].userInput, current.draft)) return
            if (!canConfirmGeneration()) return
            showTurnConfirm(
                TurnConfirm.Edit(
                    turnId = current.turnId,
                    userInput = current.draft.trim(),
                    laterTurnCount = turns.lastIndex - index,
                ),
            )
        }

        private suspend fun edit(confirm: TurnConfirm.Edit) {
            startTurn(userInput = confirm.userInput, kind = GenerationKind.Edit(confirm.turnId)) { realtimeImage ->
                chatRepository.editTurn(chatId, confirm.turnId, confirm.userInput, realtimeImage)
            }
        }

        private suspend fun requestFork(turnId: Long) {
            if (isGenerating) return
            val index = turns.indexOfFirst { turn -> turn.id == turnId }
            if (index == -1) return
            analytics.track(AnalyticsEvent.ChatForkButtonClicked(chatId, turnNumber = index + 1))
            showTurnConfirm(TurnConfirm.Fork(turnId))
        }

        /** 성공하면 화면이 지금 방을 새 방으로 바꿔 열므로 새 채팅처럼 잠금을 풀지 않는다. */
        private suspend fun fork(turnId: Long) {
            // 확인 창이 그려지기 전에 전송이 끼어들 수 있다. 그 응답은 방이 바뀌며 사라진다.
            if (isGenerating) return
            isForking = true
            dispatchEvent(ChatRoomEvent.ForkChanged(inProgress = true))
            viewModelScope.launch {
                when (val result = chatRepository.forkChat(chatId, turnId)) {
                    is DomainResult.Success -> dispatchEffect(ChatRoomEffect.NavigateToChat(result.value.id))

                    is DomainResult.Failure -> {
                        isForking = false
                        dispatchEvent(ChatRoomEvent.ForkChanged(inProgress = false))
                        dispatchEffect(ChatRoomEffect.ShowForkFailed)
                    }
                }
            }
        }

        /**
         * 이프를 쓰는 생성의 확인 창을 열어도 되는지. 생성 중이면 버리고, 이프가 확실히 모자라면 확인 없이
         * 시트를 연다. 확인한 뒤에 모자란다고 알리면 조작 하나를 헛되이 시킨다.
         */
        private suspend fun canConfirmGeneration(): Boolean {
            if (isGenerating) return false
            if (isCreditShort()) {
                showCreditShortage()
                return false
            }
            return true
        }

        private suspend fun acceptTurnConfirm() {
            // 연타로 두 번 들어온 확정은 이미 닫힌 창의 것이다.
            val confirm = turnConfirm ?: return
            showTurnConfirm(null)
            when (confirm) {
                is TurnConfirm.Regenerate -> regenerate(confirm.turnId)
                is TurnConfirm.Edit -> edit(confirm)
                is TurnConfirm.Fork -> fork(confirm.turnId)
            }
        }

        private suspend fun showTurnConfirm(confirm: TurnConfirm?) {
            turnConfirm = confirm
            dispatchEvent(ChatRoomEvent.TurnConfirmChanged(confirm))
        }

        private suspend fun updateEditing(next: TurnEditing?) {
            editing = next
            dispatchEvent(ChatRoomEvent.EditingChanged(next))
        }

        private suspend fun updateComposer(next: ChatComposerState) {
            composer = next
            dispatchEvent(ChatRoomEvent.ComposerChanged(next))
        }

        private fun load() {
            if (loadJob?.isActive == true) return
            loadJob =
                viewModelScope.launch {
                    dispatchEvent(ChatRoomEvent.LoadStarted)
                    settings.loadModels()
                    // 힌트 노출 판정이 기기 설정에 기대므로 설정을 먼저 읽는다.
                    preferencesJob?.join()
                    // 화면에 들어올 때마다 새로 읽는다. 나가 있는 동안 서버가 생성을 이어 가므로 이전에 받은 상세로는
                    // 생성 중인 턴과 새로 저장된 턴을 알 수 없다.
                    when (val result = chatRepository.chatDetail(chatId)) {
                        is DomainResult.Success -> {
                            turns = result.value.turns.map { turn -> turn.toUi() }
                            suggestedInputs = result.value.suggestedInputs
                            settings.restore(result.value.model, result.value.longResponse)
                            dispatchEvent(
                                ChatRoomEvent.Loaded(
                                    storyId = result.value.storyId,
                                    storyTitle = result.value.storyTitle,
                                    prologue = result.value.prologue,
                                    turns = turns,
                                    suggestedInputs = suggestedInputs,
                                    model = result.value.model,
                                    longResponse = result.value.longResponse,
                                ),
                            )
                            // 화면을 떠나도 서버는 생성을 마치고 체험을 쓰는데, 떠난 화면은 그 완료를 보지 못한다.
                            // 비용 배지와 잔액 선검사가 낡은 체험 잔여를 보지 않게 들어올 때 다시 읽는다.
                            viewModelScope.launch { trialsRepository.refresh() }
                            // 보이는 순간 열람으로 기록한다. 상태는 그대로 둬 이 방에서는 계속 보인다.
                            if (hintUnseen && turns.isEmpty()) preferences.markChoicesHintSeen()
                            val generating = result.value.generatingTurn
                            if (generating != null) {
                                // 들어오자마자 생성 중 화면을 보이고 이어받는다. 입력은 받는 동안과 같이 잠긴다.
                                streamJob = viewModelScope.launch { follow(first = null, generating = generating) }
                            } else {
                                // 나가 있는 동안 저장된 턴은 선택지 없이 남아 있을 수 있다.
                                generateChoices()
                            }
                            if (turns.isEmpty()) tour.schedule()
                        }

                        is DomainResult.Failure -> {
                            analytics.track(AnalyticsEvent.ChatLoadErrorShown(chatId))
                            dispatchEvent(ChatRoomEvent.LoadFailed)
                        }
                    }
                }
        }

        /**
         * 채팅을 지운다.
         *
         * **확정하기 전에 진행 중인 생성과 선택지 생성을 끊는다.** 결과를 확정하는 중이어도 끊는다. 지운 채팅에
         * 턴을 계속 붙이면 서버가 거절하고, 그 실패 안내가 삭제 안내와 겹쳐 뜬다. 삭제에 실패하면 끊은 작업을 서버
         * 상태에 다시 맞춘다.
         *
         * 없는 채팅(404)은 데이터 계층이 이미 성공으로 접어 준다.
         */
        private fun delete() {
            if (deleteJob?.isActive == true) return
            val interrupted = generation as? Generation.Active
            // 끊긴 생성은 잠근 채 확정 단계로 둔다. 백그라운드 복귀가 되살리지 않고 삭제 결과가 다음을 정한다.
            interrupted?.let { active -> generation = active.copy(phase = Generation.Phase.SETTLING) }
            val choicesInterrupted = choicesJob?.isActive == true
            streamJob?.cancel()
            choicesJob?.cancel()
            realtimeImageNudgeJob?.cancel()
            realtimeImageNudgePending = false
            deleteJob =
                viewModelScope.launch {
                    dispatchEvent(ChatRoomEvent.DeleteStarted)
                    when (chatRepository.deleteChat(chatId)) {
                        is DomainResult.Success -> dispatchEffect(ChatRoomEffect.ChatDeleted)

                        is DomainResult.Failure -> {
                            dispatchEvent(ChatRoomEvent.DeleteFailed)
                            dispatchEffect(ChatRoomEffect.ShowDeleteFailed)
                            if (interrupted != null) {
                                streamJob = viewModelScope.launch { resyncGeneration(interrupted.kind) }
                            } else if (choicesInterrupted) {
                                generateChoices()
                            }
                        }
                    }
                }
        }

        /**
         * 삭제가 끊은 생성을 상세로 다시 맞춘다. 생성 중이면 이어받고, 끝났으면 진행 블록을 걷고 확정 목록을 보인다.
         * 상세를 읽지 못해도 잠금은 푼다. 결과를 모르는 채 끊겼고 삭제 실패를 이미 알렸으므로 실패 안내는 띄우지 않는다.
         */
        private suspend fun resyncGeneration(kind: GenerationKind) {
            val detail = reloadTurns()
            val generating = detail?.generatingTurn
            if (generating != null) {
                follow(first = null, generating = generating)
                return
            }
            // 끊긴 동안 끝난 생성이 체험과 이프를 썼을 수 있다.
            refreshCredits()
            endWithTurns(detail)
            // 고친 턴이 새 턴으로 바뀌었으면 편집기가 붙을 자리가 없다.
            val replaced = turns.none { turn -> turn.id == kind.replacingTurnId }
            if (kind is GenerationKind.Edit && editing?.turnId == kind.turnId && replaced) updateEditing(null)
        }

        private suspend fun handleSuggestion(intent: ChatRoomIntent) {
            when (intent) {
                // 추천 문장은 입력창을 거치지 않고 바로 보낸다.
                is ChatRoomIntent.SuggestionSent -> {
                    val current = suggestions
                    val text =
                        current.items
                            .getOrNull(intent.position)
                            ?.trim()
                            .orEmpty()
                    if (text.isEmpty()) return
                    val userInput = normalizeSuggestion(text)
                    val origin = choiceOrigin(intent.position, current.sourceTurnId)
                    analytics.track(
                        AnalyticsEvent.ChoiceOptionSelected(chatId, turns.nextTurnNumber(), intent.position),
                    )
                    startTurn(userInput, inputMode = MessageInputMode.CHOICE) { realtimeImage ->
                        chatRepository.turnStream(chatId, userInput, origin, realtimeImage, turns.lastOrNull()?.id)
                    }
                }

                is ChatRoomIntent.SuggestionFilled -> {
                    val current = suggestions
                    val text = current.items.getOrNull(intent.position) ?: return
                    analytics.track(
                        AnalyticsEvent.ChoiceFillButtonClicked(chatId, turns.nextTurnNumber(), intent.position),
                    )
                    filled =
                        FilledSuggestion(
                            text = text,
                            position = intent.position,
                            sourceTurnId = current.sourceTurnId,
                        )
                    updateComposer(composer.filledWith(text))
                }

                ChatRoomIntent.LockedComposerTapped ->
                    if (isGenerating) dispatchEffect(ChatRoomEffect.ShowComposerLocked)

                ChatRoomIntent.RandomSuggestionSent ->
                    randomSuggestionPosition(suggestions.items, random)?.let { position ->
                        handleSuggestion(ChatRoomIntent.SuggestionSent(position))
                    }

                ChatRoomIntent.ChoicesRetried -> generateChoices()

                is ChatRoomIntent.CreditShortage -> handleCreditShortage(intent)

                is ChatRoomIntent.CreditHistory -> handleCreditHistory(intent)

                else -> tour.handle(intent)
            }
        }

        /**
         * 턴 하나를 연다.
         *
         * **진행 중인 생성을 직접 확인해 두 번째 요청을 버린다.** 버튼을 잠그는 것만으로는 연타와
         * 접근성 서비스의 반복 클릭을 막지 못하고, 턴은 되돌릴 수 없는 쓰기다.
         *
         * [stream] 은 지금 설정의 실시간 이미지 값을 받는다. 요청과 진행 블록이 같은 스냅샷을 쓰게 하려고
         * 여기서 한 번만 읽는다.
         */
        private suspend fun startTurn(
            userInput: String,
            kind: GenerationKind = GenerationKind.Continue,
            inputMode: MessageInputMode? = null,
            stream: (realtimeImage: Boolean) -> Flow<ChatStreamEvent>,
        ) {
            // 스트림을 만들기 전에 막는다. 진행 중에 또 만들면 버린 요청이 서버 기록에 남는다.
            if (isGenerating) return
            // 스트림이 끝난 직후의 재생성 연타는 곧바로 또 보낸다. 이어쓰기는 새 입력이라 막지 않는다.
            if (kind != GenerationKind.Continue && regenerateCooldownJob?.isActive == true) return
            if (userInput.isBlank()) return
            if (isCreditShort()) {
                // 서버도 402 로 막지만, 그 뒤에 되돌리면 보낸 모습이 잠깐 보였다 사라진다. 아는 잔액으로
                // 먼저 걸러 컴포저를 건드리지 않는다.
                showCreditShortage()
                return
            }
            // 실제로 열리는 턴만 센다 — 잠금·빈 입력으로 걸러진 탭은 전송이 아니다.
            if (inputMode != null) {
                analytics.track(AnalyticsEvent.MessageInputSubmitted(chatId, turns.nextTurnNumber(), inputMode))
            }

            // 상태를 바꾸기 전에 만든다 — 출처 판정이 아직 비우지 않은 채우기 기억을 봐야 한다.
            val realtimeImage = realtimeImageEnabled
            val events = stream(realtimeImage)
            // 이어쓰기만 컴포저를 비운다. 재생성과 입력 수정은 쓰던 초안을 건드리지 않는다.
            // 다음 턴의 입력이 앞 턴에서 채운 문장과 대조되면 안 된다.
            val sent = if (kind == GenerationKind.Continue) SentInput(composer = composer, filled = filled) else null
            if (sent != null) {
                filled = null
                composer = composer.cleared()
            }
            generation = Generation.Active(kind, Generation.Phase.RECEIVING, sent)
            choicesJob?.cancel()
            realtimeImageNudgeJob?.cancel()
            streamJob =
                viewModelScope.launch {
                    dispatchEvent(
                        if (kind == GenerationKind.Continue) {
                            ChatRoomEvent.SendStarted(
                                userInput = userInput,
                                composer = composer,
                                realtimeImage = realtimeImage,
                            )
                        } else {
                            ChatRoomEvent.GenerationStarted(
                                turns = turns,
                                userInput = userInput,
                                realtimeImage = realtimeImage,
                                kind = kind,
                            )
                        },
                    )
                    follow(first = events, generating = null)
                    regenerateCooldownJob = viewModelScope.launch { delay(REGENERATE_COOLDOWN_MILLIS) }
                }
        }

        /**
         * 백그라운드에서는 기기가 프로세스를 얼리거나 연결을 끊어 재연결이 헛돌고, 그 실패 안내가 돌아온 화면에
         * 뜬다. 방을 나갈 때처럼 수신만 멈추고(서버는 생성을 계속한다) 돌아오면 상세로 다시 맞춘다. 결과를 확정하는
         * 중에는 끊지 않고, 확정이 다른 생성으로 이어지면 그 생성을 받지 않고 멈춘다.
         */
        private fun onForegroundChanged(foreground: Boolean) {
            isForeground = foreground
            val active = generation as? Generation.Active ?: return
            if (!foreground && active.phase == Generation.Phase.RECEIVING) {
                streamJob?.cancel()
                generation = active.copy(phase = Generation.Phase.PAUSED)
            } else if (foreground && active.phase == Generation.Phase.PAUSED) {
                generation = active.copy(phase = Generation.Phase.SETTLING)
                streamJob =
                    viewModelScope.launch {
                        // 나가 있는 동안의 결과를 모르니 끝내 받지 못한 것과 같이 상세로 판단하되, 같은 생성도 다시
                        // 따라간다. 받는 동안 확정 목록은 바뀌지 않아 지금 목록이 기준이다.
                        settleLost(active.kind, lostGenerationId = null, baseTurnCount = turns.size)
                            ?.let { generating -> follow(first = null, generating = generating) }
                    }
            }
        }

        /**
         * 생성을 끝까지 따라가 결과로 화면을 확정한다. 끝난 자리에서 다른 생성이 진행 중이면 그 생성을
         * 이어받는다.
         *
         * 방을 나가면 수신만 멈춘다. 이 작업이 취소될 뿐 서버는 생성을 계속하고, 다시 들어오면 상세의
         * 생성 중인 턴으로 이어받는다.
         *
         * @param first 처음 연결. `null` 이면 [generating] 에 재연결부터 붙는다
         */
        private suspend fun follow(
            first: Flow<ChatStreamEvent>?,
            generating: GeneratingTurn?,
        ) {
            var connection = first
            var next = generating
            while (true) {
                if (next != null) {
                    beginResume(next)
                    // 백그라운드라 멈춰 둔 생성은 돌아올 때 상세로 다시 맞춘다. 그 사이 돌아왔으면 복귀가 이미 맡았다.
                    if ((generation as? Generation.Active)?.phase != Generation.Phase.RECEIVING) return
                }
                // 끊긴 뒤 새 턴이 저장됐는지 가리는 기준이다. 받는 동안 확정 목록은 바뀌지 않는다.
                val baseTurnCount = turns.size
                val end =
                    followGeneration(
                        first = connection,
                        generationId = next?.generationId,
                        resume = { generationId -> chatRepository.resumeGeneration(chatId, generationId) },
                        findGenerationId = {
                            chatRepository.chatDetail(chatId).map { detail -> detail.generatingTurn?.generationId }
                        },
                        onEvent = { event -> event.progressEvent()?.let { progress -> dispatchEvent(progress) } },
                    )
                // 취소되면 여기 오지 않아 끊은 쪽이 정한 단계가 남는다.
                val active = (generation as Generation.Active).copy(phase = Generation.Phase.SETTLING)
                generation = active
                next = settle(end, active, baseTurnCount) ?: return
                connection = null
            }
        }

        private suspend fun beginResume(target: GeneratingTurn) {
            val kind = target.kind
            val phase = if (isForeground) Generation.Phase.RECEIVING else Generation.Phase.PAUSED
            generation = Generation.Active(kind, phase)
            choicesJob?.cancel()
            realtimeImageNudgeJob?.cancel()
            dispatchEvent(
                ChatRoomEvent.GenerationStarted(
                    turns = turns,
                    userInput = target.userInput,
                    // 서버가 알려 주지 않아 지금 설정을 따른다. 진행 블록의 로딩 모양에만 쓰인다.
                    realtimeImage = realtimeImageEnabled,
                    kind = kind,
                ),
            )
        }

        /**
         * 아는 잔액이 이번 턴 비용에 못 미치는지. 잔액이나 정책을 모르면 막지 않는다. 체험만 모르면 체험을
         * 빼고 적용가로 판단한다. 판단은 서버 몫이고, 여기서 막는 것은 모자랄 때 왕복을 줄이는 것뿐이다.
         */
        private fun isCreditShort(): Boolean {
            val balance = profileRepository.profile.value?.creditBalance ?: return false
            val selected = settings.selected
            val cost =
                chatTurnCost(
                    selected?.turnCost,
                    settings.model,
                    creditPolicyRepository.policy.value,
                    trialsRepository.trials.value,
                    realtimeImageEnabled,
                    promotionTurnCost = selected?.promotionTurnCost,
                )
            val required = cost.discounted ?: cost.withoutTrials ?: return false
            return balance < required
        }

        /**
         * 끝난 결과로 화면을 확정한다. 이어받을 다른 생성이 있으면 돌려준다.
         *
         * 잠금은 확정에 필요한 조회가 모두 끝난 뒤 [endGeneration] 으로 푼다. 먼저 풀면 그 사이 누른 전송이
         * 가드에 막혀 조용히 사라지고, 다른 생성을 이어받는 경우 화면이 풀렸다 다시 잠긴다.
         */
        private suspend fun settle(
            end: GenerationEnd,
            active: Generation.Active,
            baseTurnCount: Int,
        ): GeneratingTurn? =
            when (end) {
                GenerationEnd.Completed -> {
                    completeTurn(active.kind, reloadTurns())
                    null
                }

                is GenerationEnd.Failed -> {
                    failTurn(active, end.message)
                    null
                }

                is GenerationEnd.Rejected -> settleRejected(active, end.error)

                is GenerationEnd.Lost -> settleLost(active.kind, end.generationId, baseTurnCount)
            }

        /**
         * 턴이 저장됐다. [detail] 을 읽지 못했으면 이어쓰기는 **진행 블록을 걷지 않고 잠금만 푼다.** 턴은 이미
         * 저장됐으므로 블록을 지우면 방금 받은 이야기가 화면에서 사라진다.
         */
        private suspend fun completeTurn(
            kind: GenerationKind,
            detail: ChatDetail?,
        ) {
            // 완료 순간의 설정으로 판단한다. 저장을 기다리는 중 토글이 바뀌어도 다시 판단하지 않는다.
            val imageWasEnabled = realtimeImageEnabled
            if (kind == GenerationKind.Continue && preferences.recordCompletedTurn() == NUDGE_TURN_COUNT) {
                realtimeImageNudgePending = !imageWasEnabled
            }
            refreshCredits()
            if (detail != null) {
                endGeneration(ChatRoomEvent.TurnConfirmed(turns))
                // 고친 턴은 새 턴으로 바뀌어 편집기가 붙을 자리가 없다.
                if (kind is GenerationKind.Edit && editing?.turnId == kind.turnId) updateEditing(null)
                generateChoices()
            } else {
                // 재생성과 입력 수정은 대상 턴이 목록에 그대로 있어 블록만 걷으면 기존 본문이 돌아온다.
                endGeneration(
                    if (kind == GenerationKind.Continue) ChatRoomEvent.StreamSettled else ChatRoomEvent.StreamCleared,
                )
                dispatchEffect(ChatRoomEffect.ShowStreamFailure(null))
            }
        }

        /**
         * 서버가 생성을 실패로 끝냈다(`error` 사건).
         *
         * **블록을 걷는 것이 곧 복원이다.** 이어쓰기면 낙관적으로 붙였던 밴드가 사라지고, 재생성이면 자리를 지키고
         * 있던 대상 턴이, 입력 수정이면 숨겼던 뒤의 턴과 고치던 입력이 그대로 다시 보인다. 실패로 끝나도 저장된 턴이
         * 있을 수 있어 확정 상태를 다시 읽은 뒤 알린다.
         */
        private suspend fun failTurn(
            active: Generation.Active,
            message: String?,
        ) {
            val detail = reloadTurns()
            restoreSent(active.sent)
            endWithTurns(detail)
            showStreamFailure(active.kind, message)
        }

        /**
         * 처음 연결이 열리지 못했다. 402 는 이프 안내로 끝난다.
         *
         * 그 밖에는 요청이 서버에 닿았거나 다른 곳의 생성과 부딪혔을 수 있어 상세를 다시 읽고, 생성이
         * 진행 중이면 잠금을 풀지 않고 그 생성을 이어받는다. 409 는 서버가 받지 않은 요청이라 안내 없이 최신 상태만
         * 보인다. 생성 중(`CHAT_TURN_IN_PROGRESS`)이면 상세에 생성 중인 턴이 있어 이어받고, 낡은 화면
         * (`CHAT_TURN_STALE`)이나 엔딩 도달(`CHAT_ENDED`)이면 최신 턴이 보인다.
         */
        private suspend fun settleRejected(
            active: Generation.Active,
            error: DomainError,
        ): GeneratingTurn? {
            val status = error.serverStatus()
            if (status == HttpStatus.PAYMENT_REQUIRED) {
                restoreSent(active.sent)
                endGeneration(ChatRoomEvent.StreamCleared)
                showCreditShortage()
                return null
            }
            val detail = reloadTurns()
            restoreSent(active.sent)
            detail?.generatingTurn?.let { generating -> return generating }
            endWithTurns(detail)
            if (status != HttpStatus.CONFLICT) showStreamFailure(active.kind, null)
            return null
        }

        /**
         * 다시 붙어도 끝내 받지 못했다. 상세로 판단한다.
         *
         * 다른 생성이 진행 중이면 그 생성을 이어받는다. 따라가던 생성이 아직 진행 중이어도 곧바로 다시
         * 따라가지 않는다. 시도를 다 쓴 생성을 또 따라가면 끝없이 반복하고, 재진입이나 다시 보내기(409)로
         * 이어받을 수 있다. 이어쓰기는 새 턴이 저장됐으면, 입력 수정은 대상 턴이 숨겨졌으면 실패 안내 없이
         * 완료로 보인다. 재생성은 상세만으로 성공과 실패를 가리지 못해 확정 본문만 보인다.
         *
         * 서버에 닿은 입력이라 컴포저로 되돌리지 않는다.
         */
        private suspend fun settleLost(
            kind: GenerationKind,
            lostGenerationId: String?,
            baseTurnCount: Int,
        ): GeneratingTurn? {
            val detail = reloadTurns()
            val generating = detail?.generatingTurn
            if (generating != null && generating.generationId != lostGenerationId) return generating
            if (kind is GenerationKind.Regenerate) {
                // 결과를 모른 채 끝났어도 서버는 생성과 과금을 마쳤을 수 있다.
                refreshCredits()
                endWithTurns(detail)
                return null
            }
            val saved =
                if (kind is GenerationKind.Edit) {
                    turns.none { turn -> turn.id == kind.turnId }
                } else {
                    turns.size > baseTurnCount
                }
            if (detail != null && saved) {
                completeTurn(kind, detail)
            } else {
                endWithTurns(detail)
                showStreamFailure(kind, null)
            }
            return null
        }

        /**
         * 끝난 생성이 체험 한 회와 이프를 썼을 수 있다. 다음 턴의 비용 배지와 잔액 선검사가 낡은 값을 보지 않게
         * 둘 다 다시 읽는다.
         */
        private fun refreshCredits() {
            viewModelScope.launch { trialsRepository.refresh() }
            viewModelScope.launch { profileRepository.refresh() }
        }

        /** 생성을 끝내며 같은 사건으로 화면 잠금을 푼다. 가드와 화면 잠금이 어긋나는 틈을 두지 않는다. */
        private suspend fun endGeneration(event: ChatRoomEvent) {
            generation = Generation.Idle
            dispatchEvent(event)
            scheduleRealtimeImageNudge()
        }

        /**
         * 진행 블록을 걷고 잠금을 푼다. 다시 읽은 확정 목록이 있으면 같은 사건으로 바꾸고 마지막 턴의 선택지를
         * 만든다. 두 사건으로 나누면 한 프레임 동안 화면이 수축한다.
         */
        private suspend fun endWithTurns(detail: ChatDetail?) {
            if (detail == null) {
                endGeneration(ChatRoomEvent.StreamCleared)
                return
            }
            endGeneration(ChatRoomEvent.TurnConfirmed(turns))
            generateChoices()
        }

        /**
         * 서버가 받지 않은 입력을 컴포저로 되돌린다. 이프가 모자라거나 요청이 닿지 못한 실패에 사용자가 쓴 문장을
         * 없앨 이유가 없다. 받는 동안 컴포저는 잠겨 있어 새 초안을 덮지 않는다.
         */
        private suspend fun restoreSent(sent: SentInput?) {
            sent ?: return
            filled = sent.filled
            updateComposer(sent.composer)
        }

        private suspend fun showStreamFailure(
            kind: GenerationKind,
            message: String?,
        ) {
            analytics.track(AnalyticsEvent.StreamErrorShown(chatId, turns.activeTurnNumber(kind.replacingTurnId)))
            dispatchEffect(ChatRoomEffect.ShowStreamFailure(message))
        }

        /**
         * 상세를 다시 읽어 확정 목록을 맞춘다. 읽지 못하면 목록을 그대로 두고 `null` 이다. 이전 값을 새
         * 응답처럼 쓰면 끝난 생성을 진행 중으로 보고 다시 붙는다.
         */
        private suspend fun reloadTurns(): ChatDetail? {
            val detail = (chatRepository.chatDetail(chatId) as? DomainResult.Success)?.value ?: return null
            turns = detail.turns.map { turn -> turn.toUi() }
            suggestedInputs = detail.suggestedInputs
            return detail
        }

        /**
         * 마지막 턴의 선택지를 만든다. 조건을 만족하지 않으면 아무것도 하지 않는다.
         *
         * **응답 본문으로 그리지 않는다** — 200 은 저장이 끝났다는 신호일 뿐이고 화면은 상세를 다시
         * 읽어 `turns[].choices` 로 그린다. 그래서 생성이 끝나도 조회에 실패하면 실패로 남긴다.
         *
         * 진행 상태를 **대상 턴에 묶어** 늦게 끝난 요청이 최신 상태를 덮지 않게 한다.
         */
        private fun generateChoices() {
            val lastTurn = turns.lastOrNull() ?: return
            if (!shouldGenerateChoices(lastTurn, choicesEnabled, isGenerating)) return

            val turnId = lastTurn.id
            choicesJob?.cancel()
            choicesJob =
                viewModelScope.launch {
                    dispatchEvent(ChatRoomEvent.ChoicesRequested(turnId))
                    val generated = chatRepository.generateChoices(chatId, turnId)
                    val detail = if (generated is DomainResult.Success) chatRepository.chatDetail(chatId) else null
                    if (detail is DomainResult.Success) {
                        turns = detail.value.turns.map { turn -> turn.toUi() }
                        dispatchEvent(ChatRoomEvent.TurnsRefreshed(turns))
                    } else {
                        dispatchEvent(ChatRoomEvent.ChoicesFailed(turnId))
                    }
                }
        }

        private fun scheduleRealtimeImageNudge() {
            if (!realtimeImageNudgePending || isGenerating) return
            realtimeImageNudgeJob?.cancel()
            realtimeImageNudgeJob =
                viewModelScope.launch {
                    delay(NUDGE_DELAY_MILLIS)
                    if (!isGenerating && realtimeImageNudgePending) {
                        realtimeImageNudgePending = false
                        dispatchEvent(ChatRoomEvent.SettingsChanged(open = true, nudgeOpen = true))
                    }
                }
        }

        override fun reduce(
            state: ChatRoomUiState,
            event: ChatRoomEvent,
        ): ChatRoomUiState = reduceChatRoom(state, event)

        @AssistedFactory
        interface Factory {
            fun create(chatId: String): ChatRoomViewModel
        }

        private companion object {
            const val CHOICES_TOGGLE_DEBOUNCE_MILLIS = 500L
            const val REGENERATE_COOLDOWN_MILLIS = 500L
            const val NUDGE_DELAY_MILLIS = 500L
            const val NUDGE_TURN_COUNT = 2
        }
    }

/** 진행 블록에 쌓을 사건. 다시 붙은 연결은 `started` 부터 처음부터 다시 보내므로 쌓아 둔 본문을 비운다. */
private fun ChatStreamEvent.progressEvent(): ChatRoomEvent? =
    when (this) {
        is ChatStreamEvent.Started -> ChatRoomEvent.StreamRestarted
        is ChatStreamEvent.Token -> ChatRoomEvent.TokensAppended(text)
        is ChatStreamEvent.CharacterImage -> ChatRoomEvent.CharacterImageAppended(name, imageUrl)
        else -> null
    }

/** 이어쓰기 스트림. 출처는 서버가 선택 결과를 기록하는 데만 쓰인다. */
private fun ChatRepository.turnStream(
    chatId: String,
    userInput: String,
    origin: SuggestionOrigin,
    realtimeImage: Boolean,
    lastTurnId: Long?,
): Flow<ChatStreamEvent> =
    streamTurn(
        chatId = chatId,
        userInput = userInput,
        userSource = origin.userSource,
        sourceTurnId = origin.sourceTurnId,
        choiceOrder = origin.choiceOrder,
        realtimeImage = realtimeImage,
        lastTurnId = lastTurnId,
    )

private fun app.manyak.chat.entity.ChatTurn.toUi(): ChatRoomTurn =
    ChatRoomTurn(
        id = id,
        userInput = userInput,
        aiOutput = aiOutput,
        choices = choices,
        reachedEnding = reachedEnding,
    )

/** 다음에 열릴 턴의 번호. 웹과 같이 1부터 센다. */
private fun List<ChatRoomTurn>.nextTurnNumber(): Int = size + 1

/** 진행 중인 턴의 번호. 재생성과 입력 수정이면 대상 턴의 자리, 이어쓰기면 새 자리다. */
private fun List<ChatRoomTurn>.activeTurnNumber(replacingTurnId: Long?): Int {
    val index = indexOfFirst { turn -> turn.id == replacingTurnId }
    return if (index == -1) size + 1 else index + 1
}

/** 포크 중에 버리는 조작. 새 턴을 시작하거나 추천을 입력칸에 채우는 것과 두 번째 포크다. */
private val ChatRoomIntent.isLockedWhileForking: Boolean
    get() =
        when (this) {
            ChatRoomIntent.Sent,
            is ChatRoomIntent.SuggestionSent,
            is ChatRoomIntent.SuggestionFilled,
            ChatRoomIntent.RandomSuggestionSent,
            is ChatRoomIntent.RegenerateRequested,
            is ChatRoomIntent.EditRequested,
            ChatRoomIntent.EditSubmitted,
            is ChatRoomIntent.ForkRequested,
            -> true

            else -> false
        }

private val ChatInputMode.messageInputMode: MessageInputMode
    get() = if (this == ChatInputMode.BLOCK) MessageInputMode.BLOCK else MessageInputMode.PLAIN

/**
 * 컴포저 조작 의도가 만드는 분석 이벤트. 상태를 바꾸기 전의 [composer] 를 봐야 하므로 처리기 첫 줄에서 부른다 —
 * 같은 모드 재선택은 이동이 아니고, 지우는 블럭의 종류는 지우기 전에만 알 수 있다.
 */
private fun ChatRoomIntent.analyticsEvent(
    chatId: String,
    composer: ChatComposerState,
): AnalyticsEvent? =
    when (this) {
        ChatRoomIntent.Retry -> AnalyticsEvent.ChatRetryButtonClicked(chatId)
        ChatRoomIntent.SituationInserted -> AnalyticsEvent.SituationInsertButtonClicked(chatId)
        is ChatRoomIntent.BlockAdded -> AnalyticsEvent.AddBlockButtonClicked(chatId, type.name.lowercase())
        is ChatRoomIntent.BlockRemoved ->
            composer.blocks
                .firstOrNull { block -> block.id == id }
                ?.let { block -> AnalyticsEvent.RemoveBlockButtonClicked(chatId, block.type.name.lowercase()) }
        is ChatRoomIntent.InputModeChanged ->
            AnalyticsEvent.ChatInputModeSelected(chatId, mode.name.lowercase()).takeIf { mode != composer.mode }
        is ChatRoomIntent.ChoicesEnabledChanged -> AnalyticsEvent.ChoicesToggleClicked(chatId, enabled)
        else -> null
    }
