package app.manyak.create.presentation.state

import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.error.HttpStatus
import app.manyak.common.domain.error.isContentRejected
import app.manyak.common.domain.error.serverStatus
import app.manyak.common.entity.story.StoryVisibility
import app.manyak.create.domain.PendingStoryCreationStore
import app.manyak.create.domain.SimpleDraftStore
import app.manyak.create.domain.StoryCompletionSubmitter
import app.manyak.create.domain.StoryCreationRepository
import app.manyak.create.entity.CreationProgress
import app.manyak.create.entity.CreationRequestSnapshot
import app.manyak.create.entity.KeywordCharacterSnapshot
import app.manyak.create.entity.KeywordCustomTagSnapshot
import app.manyak.create.entity.KeywordDraftSnapshot
import app.manyak.create.entity.PendingStoryCreation
import app.manyak.create.entity.StoryCharacterInput
import app.manyak.create.entity.StoryCompletionCommand
import app.manyak.create.entity.StoryCompletionRequest
import app.manyak.create.entity.StoryDraftSave
import app.manyak.create.entity.StoryTag
import app.manyak.create.entity.StorylineGeneration
import app.manyak.create.entity.StorylineGenerationCommand
import app.manyak.create.presentation.di.FunnelScope
import dagger.hilt.android.scopes.ActivityRetainedScoped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import javax.inject.Inject

/** 키워드 화면이 조립해 넘기는 생성 입력. 요청 ID·재생성 체인은 [StorylineGenerationStore] 가 관리한다. */
data class StorylineGenerationInput(
    val genreTagIds: List<Long>,
    val customGenreTags: List<String>,
    val protagonist: StoryCharacterInput,
    val supportingCharacters: List<StoryCharacterInput>,
)

sealed interface StorylineGenerationState {
    /** 아직 생성을 시작하지 않았거나 프로세스 재시작으로 결과가 사라진 상태. */
    data object Idle : StorylineGenerationState

    data object Generating : StorylineGenerationState

    data class Generated(
        val result: StorylineGeneration,
    ) : StorylineGenerationState

    /** 실패. 재생성 실패면 직전 성공 결과를 계속 보여줄 수 있게 함께 담는다. */
    data class Failed(
        val previousResult: StorylineGeneration?,
    ) : StorylineGenerationState

    /** AI 가 입력 수위를 이유로 거절했다. 키워드 단계가 거절된 입력을 [StorylineGenerationStore.takeRejectedKeyword] 로 꺼내 간다. */
    data object Rejected : StorylineGenerationState
}

/** 퍼널 진입 판정 결과. 판정이 끝나면 세션 동안 저장 위치와 기준 버전을 바꾸지 않는다. */
enum class FunnelEntryOutcome {
    READY,

    /** 제작 탭 카드로 연 초안을 찾지 못했다. 같은 ID 의 새 세션으로 시작하고 호출부가 알린다. */
    NOT_FOUND,

    /** 서버 초안을 읽지 못했다. 판정이 끝나지 않아 다시 시도할 수 있다. */
    FAILED,
}

/** 화면에 보여줄 수 있는 생성 결과. 실패 상태에서도 직전 성공 결과는 남는다. */
fun StorylineGenerationState.resultOrNull(): StorylineGeneration? =
    when (this) {
        is StorylineGenerationState.Generated -> result
        is StorylineGenerationState.Failed -> previousResult
        else -> null
    }

/**
 * 퍼널 단계 화면들이 공유하는 스토리라인 생성 상태.
 *
 * 단계마다 목적지가 나뉘어 ViewModel 이 각각 생기므로, 키워드 화면이 시작한 생성을 스토리라인
 * 화면이 관찰하고 추가 정보 화면이 결과를 읽는 자리가 필요하다. 라우트에는 식별자만 싣는 규칙에
 * 따라 결과 본문은 여기에 둔다. 생성 실행은 퍼널 수명 스코프([FunnelScope])가 담는다 —
 * 스토리라인 단계가 키워드 목적지를 대체해, 요청을 시작한 화면의 ViewModel 은 응답 전에 죽는다.
 *
 * 생성 요청은 시작 전에 진행 레코드로 영속되어, 응답을 못 받은 채 퍼널을 떠나거나 프로세스가
 * 재시작해도 복구 조회로 결과를 되찾는다. 생성 성공도 곧바로 영속한다 — AI 결과를 메모리에만
 * 두는 시간을 없앤다. 그 뒤의 편집(활성 탭·선택 스토리라인·추가 정보)은 [progress] 에 모아 두었다가
 * 사용자가 임시 저장을 누르거나 앱이 백그라운드로 갈 때 한 번에 [saveDraft] 로 내보낸다.
 * 완성은 [submitCompletion] 이 요청으로 영속해 실행자에 넘기고 이 스토어를 비운다 — 그 뒤의 결과는
 * 요청 저장소가 받고, 이 스토어는 다음 스토리 편집에 곧바로 쓰인다.
 *
 * 초안은 여러 개가 공존하므로 스토어는 한 번에 한 초안([bind] 한 draftId)만 맡는다. 퍼널 세션 하나가
 * 초안 한 행을 가지며, 키워드 초안 → 생성 요청 → 생성 결과로 단계가 바뀌어도 같은 행을 덮어쓴다.
 *
 * 세션의 저장 위치는 진입 판정([ensureRestored])에서 한 번 정한다. 서버 세션(새로 시작한 세션, 서버 초안이나 서버 초안을
 * 가리키는 기기 안 기록으로 연 세션)은 사용자 저장을 같은 ID 의 서버 초안에 쓰고, 생성 중과 생성 결과는 그때의 서버 버전을
 * 붙여 기기 안에 둔다. 생성 결과는 다음 사용자 저장 때 서버로 옮기고 기기 안 기록을 지운다. 서버 연동 전에 만든 기기 안
 * 초안으로 연 세션은 지금처럼 기기 안에 저장한다.
 *
 * 생성 실행·요청 영속·복구 폴링·진행 미러가 한 수명(퍼널)을 공유하는 조정자라 함수 수 상한을
 * 넘는다. 나누면 상태 소유가 흩어져 더 위험하므로 이 클래스만 예외로 둔다. 클래스 크기 상한도 같은 이유로 넘는다.
 */
@Suppress("TooManyFunctions", "LargeClass")
@ActivityRetainedScoped
class StorylineGenerationStore
    @Inject
    constructor(
        private val storyCreationRepository: StoryCreationRepository,
        private val pendingCreationStore: PendingStoryCreationStore,
        private val completionSubmitter: StoryCompletionSubmitter,
        @param:FunnelScope private val funnelScope: CoroutineScope,
        private val serverDrafts: SimpleDraftStore,
    ) {
        private val mutableState = MutableStateFlow<StorylineGenerationState>(StorylineGenerationState.Idle)
        val state: StateFlow<StorylineGenerationState> = mutableState.asStateFlow()

        private val mutableDraftSave = MutableStateFlow(DraftSaveUiState())

        /** 퍼널 헤더의 임시 저장 버튼이 그리는 상태. */
        val draftSave: StateFlow<DraftSaveUiState> = mutableDraftSave.asStateFlow()

        private var lastCommand: StorylineGenerationCommand? = null

        /** [lastCommand] 생성을 시작하거나 복원한 회원. 이탈 시 그 회원의 기록으로만 남긴다. */
        private var lastCommandMember: String? = null
        private var lastResult: StorylineGeneration? = null

        /**
         * 지금 보이는 결과를 만든 생성 요청. 다시 만들기가 실패하면 [lastCommand]만 실패한 요청으로 바뀌고 결과는 이전 것이
         * 남으므로, 저장하는 초안은 이 요청을 가리켜야 다른 기기에서 결과를 되찾는다.
         */
        private var lastResultCommand: StorylineGenerationCommand? = null

        private val messages = Channel<DraftSaveMessage>(Channel.BUFFERED)

        /** 서버 저장의 실패와 충돌 뒤 덮어쓰기 성공 안내. 버튼으로 시작한 저장만 알린다. */
        val draftMessages: Flow<DraftSaveMessage> = messages.receiveAsFlow()

        /** 세션의 저장 위치와 서버 초안 기준 버전. 진입 판정에서 정한다. */
        private val session = SimpleDraftSession(pendingCreationStore, serverDrafts)

        /** 서버 저장이 충돌한 서버의 현재 버전. 화면이 덮어쓸지 묻는 동안만 있다. */
        private var conflictVersion: Int? = null

        /** 마지막 생성에 실린 키워드. 스토리라인 단계의 "선택한 키워드 보기"가 읽는다. */
        val generationCommand: StorylineGenerationCommand? get() = lastCommand

        private var cachedTags: List<StoryTag>? = null
        private val tagsMutex = Mutex()

        /** 마지막 완성 명령. 영속 실패 뒤 같은 페이로드 재시도가 requestId 를 재사용하도록 남긴다. */
        var lastCompletionCommand: StoryCompletionCommand? = null
            private set

        /** 임시 저장·복원 재료. 단계 ViewModel 이 입력 변화를 미러링하고 저장 시점에 통째로 나간다. */
        var progress: CreationProgress = CreationProgress()
            private set

        /** 키워드 단계의 입력 미러. 키워드 화면이 진입 판정을 마친 뒤부터 생성을 시작할 때까지만 있다. */
        private var keyword: KeywordDraftSnapshot? = null

        /** 저장 버튼과 이탈 경고가 비교하는 키워드 기준선. 복원한 입력을 화면에 옮긴 모양이다. */
        private var keywordBaseline: KeywordDraftSnapshot? = null

        /** 저장소에 있다고 아는 키워드 입력. 지금 입력이 이것과 다를 때만 쓴다. 복원한 것이 없으면 null 이다. */
        private var storedKeyword: KeywordDraftSnapshot? = null

        /** 디스크에 마지막으로 반영된 진행. [progress] 와 갈리면 저장하지 않은 변경이 있다는 뜻이다. */
        private var savedProgress: CreationProgress = CreationProgress()

        /**
         * 지금 초안이 그대로 디스크에 있는지. [savedProgress] 비교와 달리 활성 탭까지 따지고
         * 쓰기 실패도 반영해, 다시 쓸 필요가 정말 없을 때만 true 다.
         */
        private var draftPersisted = false

        /**
         * 퍼널을 떠난 뒤 도착한 원 응답이 상태·레코드를 건드리지 않게 하는 플래그.
         * 화면에 반영할 곳이 없는데 레코드만 지우면 재진입 복구 경로를 잃는다(3-1 정리 규칙).
         */
        private var leftFunnel = false

        private val restoreMutex = Mutex()

        /** 임시 저장과 요청 단계 저장이 같은 초안을 덮는 순서를 직렬화한다. */
        private val persistenceMutex = Mutex()
        private var draftSaveJob: Job? = null
        private var saveLockJob: Job? = null

        /** 초안을 저장해도 되는 구간인지. 진행 중 생성 레코드가 초안을 쥐고 있으면 false 다. */
        private var draftSaveEnabled = false

        private var runJob: Job? = null

        /** 지금 퍼널 세션이 쓰는 초안. 모든 영속은 이 행에만 한다. */
        private var draftId: String? = null

        /** 거절된 생성의 입력. 키워드 단계가 한 번 꺼내 간다. */
        private var rejectedKeyword: KeywordDraftSnapshot? = null

        /** 스토리라인 단계 복구 폴링 대상. 스토리라인 화면이 STARTED 동안 [runStorylineRecovery] 로 소비한다. */
        private val storylineRecoveryTarget = MutableStateFlow<StorylineGenerationCommand?>(null)

        /**
         * 퍼널 단계 ViewModel 이 생성될 때 자기 라우트의 초안을 맡긴다. 다른 초안을 맡고 있었으면 그 세션을
         * 이탈처럼 정리한다 — 이탈 처리 없이 퍼널이 걷힌 뒤 다른 초안 카드로 들어오면 앞 초안의 상태가
         * 남아 있다. 서버에서 도는 생성은 그 초안의 레코드가 복구 대상으로 들고 있다. 생성자 인자에서
         * 초기 상태를 읽기 전에 부를 수 있게 자신을 돌려준다.
         */
        fun bind(draftId: String): StorylineGenerationStore {
            if (this.draftId != draftId) {
                runJob?.cancel()
                resetInMemory()
                leftFunnel = false
                this.draftId = draftId
            }
            return this
        }

        /** 키워드 입력으로 새 생성을 시작한다. 이 초안의 이전 결과·진행 레코드는 덮인다. */
        fun generate(input: StorylineGenerationInput) {
            if (mutableState.value is StorylineGenerationState.Generating) return
            leftFunnel = false
            lastResult = null
            lastCompletionCommand = null
            progress = CreationProgress()
            // 키워드 단계가 끝난다. 그 단계의 충돌 확인이 다음 화면에 남지 않게 함께 거둔다.
            keyword = null
            conflictVersion = null
            startRun(
                StorylineGenerationCommand(
                    requestId = newRequestId(),
                    genreTagIds = input.genreTagIds,
                    customGenreTags = input.customGenreTags,
                    protagonist = input.protagonist,
                    supportingCharacters = input.supportingCharacters,
                    // 최초 생성도 null 을 명시한다 — 재생성이 직전 명령을 복사하는 구조라 비워 두면
                    // 이전 값이 딸려와 체인이 부모가 아닌 조부모를 가리킨다.
                    parentCreationId = null,
                    isRegenerated = false,
                ),
            )
        }

        /**
         * 직전 입력 그대로 다시 생성한다. 성공 결과의 재생성은 새 요청 ID 에 직전 요청 ID 를
         * 부모 체인으로 싣고, 실패 재시도는 같은 요청 ID 를 재사용한다 — 서버가 실패한 요청은
         * 재실행하고 완료된 요청은 저장된 결과를 돌려주는 멱등 계약이 있다.
         */
        fun regenerate() {
            if (mutableState.value is StorylineGenerationState.Generating) return
            // 결과가 온 직후의 연타는 생성을 곧바로 또 보낸다. 실행 Job 이 잠깐 더 살아 있는 동안 버린다.
            if (runJob?.isActive == true) return
            val previous = lastCommand ?: return
            val command =
                when (mutableState.value) {
                    is StorylineGenerationState.Generated ->
                        previous.copy(
                            requestId = newRequestId(),
                            parentCreationId = previous.requestId,
                            isRegenerated = true,
                        )

                    else -> previous
                }
            startRun(command)
        }

        /** 상태 전이는 호출 지점에서 동기로 일어나 중복 시작을 막고, 실행은 퍼널 스코프로 넘긴다. */
        private fun startRun(command: StorylineGenerationCommand) {
            disableDraftSave()
            lastCommand = command
            mutableState.value = StorylineGenerationState.Generating
            val owner = draftId
            // 응답은 길게는 수 분 뒤에 온다. 그사이 회원이 바뀌어도 요청을 시작한 회원의 기록에만 쓴다.
            val member = pendingCreationStore.currentOwnerId()
            lastCommandMember = member
            runJob =
                funnelScope.launch {
                    run(command, owner, member)
                    delay(REGENERATE_COOLDOWN_MILLIS)
                }
        }

        private suspend fun run(
            command: StorylineGenerationCommand,
            owner: String?,
            member: String?,
        ) {
            // 요청 전에 영속한다 — 응답을 못 받아도 재진입 복구 조회가 이 requestId 를 쓴다.
            persistStage(owner, member, PendingStoryCreation.GeneratingStorylines(command, session.link))
            val result =
                try {
                    storyCreationRepository.generateStorylines(command)
                } catch (cancellation: CancellationException) {
                    // 퍼널 이탈로 취소된 요청이 Generating 을 남기면 다음 생성 시작이 잠긴다.
                    // 이탈 처리로 이미 Idle 이 된 스토어는 건드리지 않는다. 레코드는 복구 대상으로 남는다.
                    if (mutableState.value is StorylineGenerationState.Generating && !leftFunnel) {
                        mutableState.value = StorylineGenerationState.Failed(lastResult)
                    }
                    throw cancellation
                }
            if (leftFunnel) return
            when (result) {
                is DomainResult.Success -> {
                    lastResult = result.value
                    lastResultCommand = command
                    progress = progress.forNewStorylines()
                    mutableState.value = StorylineGenerationState.Generated(result.value)
                    // 생성 결과는 사용자가 만든 편집이 아니라 다시 얻기 비싼 재료다. 임시 저장을
                    // 기다리지 않고 바로 기기 안 초안에 넣는다. 서버 세션도 다음 사용자 저장까지는 기기 안에 둔다.
                    enableDraftSave()
                    persistLocal(owner, member)
                }

                is DomainResult.Failure ->
                    when {
                        // 같은 requestId 의 재시도가 서버 PENDING 과 겹쳤다(409). 실패가 아니라
                        // 진행 중이라는 뜻이므로 복구 폴링으로 결과를 되찾는다.
                        result.error.serverStatus() == HttpStatus.CONFLICT -> storylineRecoveryTarget.value = command

                        // 상태 코드로 응답한 실패는 복구 대상이 아니다. 응답을 못 받은 네트워크
                        // 오류만 레코드를 보존한다(3-1 정리 규칙).
                        result.error is DomainError.Network ->
                            mutableState.value = StorylineGenerationState.Failed(lastResult)

                        else -> {
                            val rejected = result.error.isContentRejected()
                            if (!rejected) mutableState.value = StorylineGenerationState.Failed(lastResult)
                            if (lastResult == null) {
                                clearPendingRecord(owner)
                            } else {
                                enableDraftSave()
                                persistLocal(owner, member)
                            }
                            if (rejected) returnToKeyword(command)
                        }
                    }
            }
        }

        /**
         * 진입 판정. 세션의 저장 위치를 정하고 비어 있는 스토어를 기기 안 기록이나 서버 초안에서 복원한다. 단계 ViewModel
         * 초기화가 호출하며, 판정이 이미 끝났거나 스토어에 상태가 살아 있으면 다시 정하지 않는다.
         *
         * 기기 안 기록이 있으면 그 기록이 정본이다(서버 초안을 가리키면 서버 세션). 없으면 같은 ID 의 서버 초안을 읽는다.
         * [resume]은 제작 탭 카드로 연 경우라, 초안을 찾지 못했을 때만 알리게 한다. [server]는 같은 ID 의 기기 안 카드와
         * 따로 보이던 서버 초안 카드로 연 경우다.
         */
        suspend fun ensureRestored(
            resume: Boolean = false,
            server: Boolean = false,
        ): FunnelEntryOutcome {
            restoreMutex.withLock {
                if (session.resolved ||
                    mutableState.value !is StorylineGenerationState.Idle
                ) {
                    return FunnelEntryOutcome.READY
                }
                val owner = draftId ?: return FunnelEntryOutcome.READY
                leftFunnel = false
                val opened = session.open(owner, resume, server) ?: return FunnelEntryOutcome.FAILED
                opened.record?.let(::restore)
                refreshDraftSave()
                return opened.outcome
            }
        }

        private fun restore(record: PendingStoryCreation) {
            when (record) {
                // 키워드 입력은 키워드 화면이 세션에서 꺼내 복원한다.
                is PendingStoryCreation.KeywordDraft -> Unit

                is PendingStoryCreation.GeneratingStorylines -> {
                    lastCommand = record.command
                    lastCommandMember = pendingCreationStore.currentOwnerId()
                    mutableState.value = StorylineGenerationState.Generating
                    storylineRecoveryTarget.value = record.command
                }

                is PendingStoryCreation.Draft -> {
                    lastCommand = record.generationCommand
                    lastResultCommand = record.generationCommand
                    lastResult = record.generation
                    lastCompletionCommand = record.lastCompletionCommand
                    restoreProgress(record.progress)
                    mutableState.value = StorylineGenerationState.Generated(record.generation)
                    enableDraftSave()
                }
            }
        }

        /**
         * 같은 입력은 다시 거절되므로 재시도로 두지 않고 입력을 키워드 단계로 돌려보낸다. 다시 만들기가 거절됐으면 직전 결과는
         * 바로 앞에서 기기 안에 되돌려 두었다 — 키워드 단계에서 그냥 떠나도 그 결과로 이어서 만들 수 있다. 세션의 저장 위치는
         * 그대로라 키워드 단계가 진입 판정을 다시 하지 않는다.
         */
        private fun returnToKeyword(command: StorylineGenerationCommand) {
            clearGeneration()
            rejectedKeyword = command.toKeywordSnapshot()
            mutableState.value = StorylineGenerationState.Rejected
        }

        /** 거절된 생성의 입력을 한 번 꺼낸다. 꺼내면 새 생성을 기다리는 상태가 된다. */
        fun takeRejectedKeyword(): KeywordDraftSnapshot? {
            if (mutableState.value !is StorylineGenerationState.Rejected) return null
            mutableState.value = StorylineGenerationState.Idle
            return rejectedKeyword.also { rejectedKeyword = null }
        }

        /** 진입 판정이 복원한 키워드 입력을 한 번 꺼낸다. */
        fun takeRestoredKeyword(): KeywordDraftSnapshot? = session.takeRestoredKeyword()

        /** 카드로 연 서버 초안이 추가 정보 단계였으면 넘길 스토리라인 순번을 한 번 꺼낸다. */
        fun takeResumeStorylineIndex(): Int? = session.takeResumeStorylineIndex()

        suspend fun hasSavedDraft(): Boolean = draftId?.let { session.hasSavedDraft(it) } == true

        /**
         * 키워드 화면이 진입 판정을 마치고 키워드 단계의 저장을 연다. [baseline]은 저장하지 않은 변경을 가르는 기준이고,
         * [stored]는 저장소에 있는 입력이다. 복원한 것이 없으면 null 이라 처음 저장은 늘 쓴다.
         */
        fun startKeywordDraft(
            baseline: KeywordDraftSnapshot,
            stored: KeywordDraftSnapshot?,
        ) {
            keyword = baseline
            keywordBaseline = baseline
            storedKeyword = stored
            enableDraftSave()
        }

        /**
         * 키워드 화면이 진입 판정 전에 부른다. 키워드 단계가 열린 채 남아 있으면 앞선 키워드 화면이 이탈 처리 없이 걷힌 것이다
         * (외부 목적지로 이동, 로그아웃). 그 세션은 복원한 입력을 이미 꺼내 가 다시 들어온 화면이 빈 입력으로 열리고, 그 빈 입력의
         * 저장이 저장본을 지운다. 떠난 것과 같이 남은 저장을 기다려 정리하고 진입 판정이 저장소에서 다시 읽게 한다.
         */
        suspend fun closeAbandonedKeywordStage() {
            if (keyword != null) leaveFunnel()
        }

        /** 키워드 화면의 입력 미러. 키워드 단계가 아니면 버린다. */
        fun updateKeyword(snapshot: KeywordDraftSnapshot) {
            if (keyword == null || keyword == snapshot) return
            keyword = snapshot
            refreshDraftSave()
        }

        /** 진행 중인 임시 저장이 끝날 때까지 기다린다. 생성 요청 기록보다 키워드 저장이 늦게 끝나지 않게 생성 전에 합류한다. */
        suspend fun awaitDraftSave() {
            draftSaveJob?.join()
        }

        /**
         * 스토리라인 단계 복구 폴링. 화면이 STARTED 동안만 수집해 백그라운드에서 멈추고 복귀 시
         * 재개된다. 완료·실패를 상태에 반영한 뒤 레코드를 정리한다.
         */
        suspend fun runStorylineRecovery() {
            // collectLatest 를 쓰면 블록 안에서 target 을 비우는 순간 진행 중 정리가 취소된다.
            storylineRecoveryTarget.collect { command ->
                if (command != null) pollStoryline(command)
            }
        }

        private suspend fun pollStoryline(command: StorylineGenerationCommand) {
            val owner = draftId
            val member = lastCommandMember
            while (true) {
                when (val result = storyCreationRepository.creationRequest(command.requestId)) {
                    is DomainResult.Success ->
                        when (val snapshot = result.value) {
                            CreationRequestSnapshot.Pending -> Unit

                            is CreationRequestSnapshot.StorylinesReady -> {
                                lastResult = snapshot.generation
                                lastResultCommand = command
                                progress = progress.forNewStorylines()
                                mutableState.value = StorylineGenerationState.Generated(snapshot.generation)
                                enableDraftSave()
                                persistLocal(owner, member)
                                storylineRecoveryTarget.value = null
                                return
                            }

                            // 단계가 어긋난 결과는 계약 위반이다. 실패 화면으로 합류한다.
                            is CreationRequestSnapshot.StoryReady -> {
                                finishStorylineRecoveryAsFailure(owner, member)
                                return
                            }

                            CreationRequestSnapshot.Failed -> {
                                finishStorylineRecoveryAsFailure(owner, member)
                                return
                            }
                        }

                    is DomainResult.Failure ->
                        // 폴링은 읽기라 네트워크 단절은 다음 주기로 넘기고, 404 를 포함한
                        // 서버 응답 실패는 기존 실패 처리로 합류한다.
                        if (result.error !is DomainError.Network) {
                            finishStorylineRecoveryAsFailure(owner, member)
                            return
                        }
                }
                delay(RECOVERY_POLL_INTERVAL_MS)
            }
        }

        private suspend fun finishStorylineRecoveryAsFailure(
            owner: String?,
            member: String?,
        ) {
            mutableState.value = StorylineGenerationState.Failed(lastResult)
            if (lastResult == null) {
                clearPendingRecord(owner)
            } else {
                enableDraftSave()
                persistLocal(owner, member)
            }
            storylineRecoveryTarget.value = null
        }

        /**
         * 완성 제출. 생성 결과·입력을 요청으로 영속해 실행자에 넘기고 이 초안을 내린다. 성공하면 이
         * 스토어를 비워 다음 편집에 쓰이게 한다. 영속에 실패하면 아무것도 보내지 않고 편집 상태를 그대로 둔다.
         *
         * 임시 저장과 같은 잠금 안에서 제출한다 — 도는 중이던 초안 쓰기가 제출 뒤에 도착해 방금
         * 내린 초안을 되살리면 안 된다.
         */
        suspend fun submitCompletion(command: StoryCompletionCommand): Boolean {
            val owner = draftId ?: return false
            // 서버가 완성 요청을 기록하며 이 초안을 지운다. 서버에 없는 ID(기기 안 세션)는 조용히 넘어간다.
            val sent = command.copy(draftId = owner)
            lastCompletionCommand = sent
            val generation = lastResult ?: return false
            disableDraftSave()
            val request =
                StoryCompletionRequest(
                    command = sent,
                    generationCommand = lastResultCommand,
                    generation = generation,
                    progress = progress,
                    submittedAt = System.currentTimeMillis(),
                    serverDraft = session.link,
                    createdAt = session.createdAt,
                )
            val submitted = persistenceMutex.withLock { completionSubmitter.submit(request, owner) }
            if (submitted) {
                leftFunnel = true
                resetInMemory()
            } else {
                draftPersisted = false
                enableDraftSave()
            }
            return submitted
        }

        /** 스토리라인 선택 화면의 활성 탭 미러. */
        fun updateActiveStoryline(index: Int) {
            updateProgress(progress.copy(activeStorylineIndex = index))
        }

        /** "선택하기"로 추가 정보 단계에 넘긴 스토리라인 순번 미러. */
        fun markStorylineSelected(index: Int) {
            updateProgress(progress.copy(selectedStorylineIndex = index))
        }

        /** 추가 정보 화면의 입력, 추천 선택, 화풍, 공개 범위 미러. */
        fun updateAdditionalInfoProgress(
            inputs: List<String>,
            recommendations: List<String>,
            artStyle: String?,
            visibility: StoryVisibility,
        ) {
            updateProgress(
                progress.copy(
                    additionalInfoInputs = inputs,
                    selectedRecommendations = recommendations,
                    artStyle = artStyle,
                    visibility = visibility,
                ),
            )
        }

        /**
         * "다시 선택하기"로 스토리라인 단계에 되돌아간다. 입력·추천 선택과 함께 선택 순번도
         * 지운다 — 순번이 남으면 이후 이탈이 추가 정보 단계로 재개되어 이미 버린 입력 화면으로 돌아간다.
         * 화풍과 공개 범위는 스토리라인과 무관한 선택이라 남긴다.
         */
        fun clearAdditionalInfoProgress() {
            updateProgress(
                progress.copy(
                    selectedStorylineIndex = null,
                    additionalInfoInputs = emptyList(),
                    selectedRecommendations = emptyList(),
                ),
            )
        }

        private fun updateProgress(updated: CreationProgress) {
            if (updated == progress) return
            progress = updated
            draftPersisted = false
            refreshDraftSave()
        }

        /**
         * 지금 상태를 임시 저장한다. 모든 단계의 임시 저장 버튼과 백그라운드 전환이 부르는 유일한 저장 경로다. 키워드 입력은
         * 세션의 저장 위치에, 생성 결과는 서버 세션이면 서버 초안에, 기기 안 세션이면 진행 레코드에 쓴다. 실행은 퍼널 스코프가
         * 담아 화면이 사라져도 쓰기가 끝난다.
         *
         * 쓰는 중에 다시 부르면 건너뛰지 않고 앞 저장이 끝난 뒤 이어 보낸다. 서버 저장은 앞 응답의 버전을 다음 기준으로 써야
         * 해서 겹쳐 보내지 않는다. [notify]가 거짓인 백그라운드 저장은 실패와 충돌을 알리지 않는다.
         * [onSaved]는 실제로 쓰기에 성공했을 때만 부른다. 바뀐 것이 없어 쓰지 않았거나 실패하면 부르지 않는다.
         */
        fun saveDraft(
            notify: Boolean = true,
            announceSaved: Boolean = false,
            onSaved: () -> Unit = {},
        ) {
            if (!draftSaveEnabled) return
            val previous = draftSaveJob?.takeIf { it.isActive }
            // 이미 같은 내용이 저장돼 있으면 쓰지 않고 성공으로 끝낸다. 누른 사람에게는 저장 토스트가 뜬다.
            if (previous == null && isDraftPersisted()) {
                finishWithoutWrite()
                return
            }
            val owner = draftId
            // 응답을 기다리는 사이 회원이 바뀌어도 저장을 요청한 회원의 초안에만 쓴다.
            val member = pendingCreationStore.currentOwnerId()
            draftSaveJob =
                funnelScope.launch {
                    previous?.join()
                    if (isDraftPersisted()) {
                        if (keyword != null) finishWithoutWrite()
                        return@launch
                    }
                    val saved =
                        if (keyword != null || session.onServer) {
                            persistAndReport(owner, member, notify, announceSaved)
                        } else {
                            persistLocal(owner, member)
                        }
                    if (saved) onSaved()
                }
        }

        /** 바뀐 것이 없어 쓰지 않고 저장으로 마친다. 키워드 단계는 지금 입력을 새 기준선으로 삼는다. */
        private fun finishWithoutWrite() {
            keyword?.let { keywordBaseline = it }
            refreshDraftSave(DraftSaveStatus.SAVED)
            scheduleSaveLockRelease()
        }

        /** 지금 내용이 그대로 저장돼 있는지. 키워드 단계는 저장소에 있는 입력과, 그 뒤 단계는 [draftPersisted]로 가른다. */
        private fun isDraftPersisted(): Boolean = keyword?.let { it == storedKeyword } ?: draftPersisted

        /** 지금 상태를 저장하고 끝날 때까지 기다린다. 저장돼 있으면 참이다. 저장해야만 떠나는 이프 충전이 쓴다. */
        suspend fun saveDraftAndAwait(): Boolean {
            saveDraft(notify = true)
            draftSaveJob?.join()
            return draftPersisted
        }

        /** 충돌 확인의 응답. 저장하기는 서버의 현재 버전을 기준으로 지금 내용을 덮어쓰고, 닫기는 서버 내용을 그대로 둔다. */
        fun resolveConflict(
            overwrite: Boolean,
            onSaved: () -> Unit = {},
        ) {
            val version = conflictVersion ?: return
            conflictVersion = null
            refreshDraftSave()
            if (!overwrite) return
            session.overwrite(version)
            saveDraft(notify = true, announceSaved = true, onSaved = onSaved)
        }

        /**
         * 이탈 시 보존할 내용이 있는지 — 진행 중 레코드 또는 생성 결과. 없으면 호출부가
         * 소실 경고 다이얼로그(3-1)를 띄운 뒤에야 [leaveFunnel] 을 부른다.
         */
        suspend fun hasContentToPreserve(): Boolean =
            lastResult != null || draftId?.let { pendingCreationStore.read(it) }.isInFlight()

        /** 키워드 화면이 이미 받아 둔 목록. 스토리라인 단계가 같은 조회를 반복하지 않게 넘겨 둔다. */
        fun cacheTags(tags: List<StoryTag>) {
            cachedTags = tags
        }

        /**
         * 태그 ID 를 이름으로 바꾸는 데 쓰는 제공 태그 목록. 퍼널 수명 동안 한 번만 받아 온다 —
         * 재개 진입은 키워드 화면을 거치지 않아 넘겨받은 목록이 없다.
         */
        suspend fun tagCatalog(): DomainResult<List<StoryTag>> =
            tagsMutex.withLock {
                val cached = cachedTags
                if (cached != null) {
                    DomainResult.Success(cached)
                } else {
                    when (val tags = storyCreationRepository.tags()) {
                        is DomainResult.Failure -> tags
                        is DomainResult.Success ->
                            when (val genres = storyCreationRepository.genres()) {
                                is DomainResult.Failure -> genres
                                is DomainResult.Success -> {
                                    val catalog = (tags.value + genres.value.genres).distinctBy(StoryTag::id)
                                    cachedTags = catalog
                                    DomainResult.Success(catalog)
                                }
                            }
                    }
                }
            }

        /**
         * 퍼널 이탈 처리. 저장하지 않은 편집은 사용자가 버리기로 한 것이므로 여기서 저장하지
         * 않는다 — 마지막으로 저장된 스냅숏이 그대로 재개 지점이 된다. 진행 중 레코드는
         * 서버에서 계속 돌고 있는 복구 대상이라 유지한다. 스토어는 초기화된다.
         */
        suspend fun leaveFunnel() {
            // 진행 중인 임시 저장은 끝날 때까지 기다린다. 쓰기를 끊으면 무엇이 남았는지 알 수 없다. 응답이 멈춘 네트워크에서
            // 화면이 굳지 않도록 기다림에는 상한을 둔다.
            withTimeoutOrNull(LEAVE_DRAFT_SAVE_WAIT_MILLIS) { draftSaveJob?.join() }
            leftFunnel = true
            // 생성 직후 곧바로 닫아도 복구 requestId 가 디스크에 남도록 요청 단계를 한 번 더 확정한다.
            val generatingCommand =
                lastCommand.takeIf { mutableState.value is StorylineGenerationState.Generating }
            if (generatingCommand != null) {
                persistStage(
                    draftId,
                    lastCommandMember,
                    PendingStoryCreation.GeneratingStorylines(generatingCommand, session.link),
                )
            }
            // 서버는 끝까지 진행하므로 클라이언트 대기만 끊는다. 레코드가 복구 대상으로 남는다.
            runJob?.cancel()
            resetInMemory()
        }

        private fun enableDraftSave() {
            draftSaveEnabled = true
            refreshDraftSave()
        }

        private fun disableDraftSave() {
            draftSaveEnabled = false
            saveLockJob?.cancel()
            saveLockJob = null
            refreshDraftSave(DraftSaveStatus.IDLE)
        }

        /** 복원한 진행은 이미 디스크에 있는 값이므로 저장하지 않은 변경으로 세지 않는다. */
        private fun restoreProgress(restored: CreationProgress) {
            progress = restored
            savedProgress = restored
            draftPersisted = true
        }

        private fun refreshDraftSave(status: DraftSaveStatus = mutableDraftSave.value.status) {
            val keywordEdited = keyword?.let { it != keywordBaseline }
            mutableDraftSave.value =
                DraftSaveUiState(
                    status = status,
                    // 진행 중 요청이 초안을 쥐고 있거나 이미 같은 내용이 디스크에 있으면 잠근다.
                    // 활성 탭까지 따지는 [draftPersisted] 를 쓴다 — 탭을 옮겼으면 저장할 것이 있다.
                    // 키워드 입력은 모두 지운 변경도 저장 대상이다. 그래야 남아 있는 저장본이 함께 사라진다.
                    canSave = draftSaveEnabled && (keywordEdited ?: (lastResult != null && !draftPersisted)),
                    hasUnsavedChanges =
                        draftSaveEnabled && (keywordEdited ?: !progress.hasSameContentAs(savedProgress)),
                    conflictVersion = conflictVersion,
                )
        }

        /** 사용자 저장을 쓰고 결과를 버튼 상태와 안내로 알린다. 키워드 입력은 세션의 저장 위치에, 생성 결과는 서버 초안에 쓴다. */
        private suspend fun persistAndReport(
            owner: String?,
            member: String?,
            notify: Boolean,
            announceSaved: Boolean,
        ): Boolean {
            val keywordSnapshot = keyword
            val story = if (keywordSnapshot == null) currentRecord() ?: return false else null
            val recordProgress = progress
            saveLockJob?.cancel()
            refreshDraftSave(DraftSaveStatus.SAVING)
            val result = persistenceMutex.withLock { writeDraft(owner, member, keywordSnapshot, story) }
            if (result is StoryDraftSave.Saved) {
                if (keywordSnapshot != null) {
                    storedKeyword = keywordSnapshot
                    keywordBaseline = keywordSnapshot
                } else {
                    savedProgress = recordProgress
                    draftPersisted = recordProgress == progress
                }
                refreshDraftSave(DraftSaveStatus.SAVED)
                scheduleSaveLockRelease()
                if (announceSaved) messages.trySend(DraftSaveMessage.SAVED)
                return true
            }
            draftPersisted = false
            if (notify && result is StoryDraftSave.Conflict) conflictVersion = result.version
            refreshDraftSave(DraftSaveStatus.IDLE)
            if (notify) result?.failureMessage()?.let(messages::trySend)
            return false
        }

        /** 쓰지 않았으면 null 이다. */
        private suspend fun writeDraft(
            owner: String?,
            member: String?,
            keywordSnapshot: KeywordDraftSnapshot?,
            story: PendingStoryCreation.Draft?,
        ): StoryDraftSave? =
            when {
                // 대기하는 사이 요청 단계가 초안을 가져갔으면 저장하지 않는다.
                !draftSaveEnabled || owner == null -> null
                // 기다리는 사이 로그인한 회원이 바뀌었으면 다른 회원의 초안이 되지 않게 쓰지 않는다.
                member != pendingCreationStore.currentOwnerId() -> null
                keywordSnapshot != null -> session.saveKeyword(owner, keywordSnapshot, member)
                story != null -> session.saveStory(owner, story)
                else -> null
            }

        /** 진행 레코드에 [member]의 초안으로 쓴다. 기기 안 세션의 저장과 두 세션의 생성 결과 보관이 쓴다. */
        private suspend fun persistLocal(
            owner: String?,
            member: String?,
        ): Boolean {
            val record = currentRecord() ?: return false
            val recordProgress = progress
            saveLockJob?.cancel()
            refreshDraftSave(DraftSaveStatus.SAVING)
            val saved =
                persistenceMutex.withLock {
                    // 대기하는 사이 요청 단계가 초안을 가져갔으면 오래된 초안으로 덮지 않는다.
                    if (draftSaveEnabled &&
                        owner != null
                    ) {
                        pendingCreationStore.write(owner, record, member, session.createdAt)
                    } else {
                        false
                    }
                }
            if (saved) {
                session.localRecordChanged(present = true)
                savedProgress = recordProgress
                // 쓰는 사이에 진행이 바뀌었으면 디스크는 이미 한 박자 뒤처져 있다.
                draftPersisted = recordProgress == progress
                refreshDraftSave(DraftSaveStatus.SAVED)
                scheduleSaveLockRelease()
            } else {
                draftPersisted = false
                refreshDraftSave(DraftSaveStatus.IDLE)
            }
            return saved
        }

        private fun scheduleSaveLockRelease() {
            saveLockJob?.cancel()
            saveLockJob =
                funnelScope.launch {
                    delay(DRAFT_SAVE_LOCK_MS)
                    refreshDraftSave(DraftSaveStatus.IDLE)
                }
        }

        private suspend fun persistStage(
            owner: String?,
            member: String?,
            record: PendingStoryCreation,
        ): Boolean {
            val saved =
                owner != null &&
                    persistenceMutex.withLock { pendingCreationStore.write(owner, record, member, session.createdAt) }
            if (saved) session.localRecordChanged(present = true)
            draftPersisted = false
            refreshDraftSave()
            return saved
        }

        private suspend fun clearPendingRecord(owner: String?): Boolean {
            disableDraftSave()
            draftPersisted = false
            return owner != null &&
                persistenceMutex.withLock {
                    pendingCreationStore
                        .clear(
                            owner,
                        ).also { if (it) session.localRecordChanged(present = false) }
                }
        }

        /** 지금 저장하면 초안에 들어갈 레코드. */
        private fun currentRecord(): PendingStoryCreation.Draft? {
            val result = lastResult ?: return null
            return PendingStoryCreation.Draft(
                generationCommand = lastResultCommand,
                generation = result,
                progress = progress,
                lastCompletionCommand = lastCompletionCommand,
                serverDraft = session.link,
            )
        }

        private fun resetInMemory() {
            clearGeneration()
            mutableState.value = StorylineGenerationState.Idle
            session.reset()
            // 떠난 세션의 저장 안내가 다음 퍼널 화면에 뜨지 않게 아직 받지 않은 안내를 버린다.
            while (messages.tryReceive().isSuccess) Unit
        }

        /** 생성과 그 뒤의 편집을 메모리에서 비운다. 세션의 저장 위치는 건드리지 않는다. */
        private fun clearGeneration() {
            draftSaveJob?.cancel()
            draftSaveJob = null
            lastCommand = null
            lastCommandMember = null
            lastResult = null
            lastResultCommand = null
            lastCompletionCommand = null
            rejectedKeyword = null
            keyword = null
            keywordBaseline = null
            storedKeyword = null
            progress = CreationProgress()
            savedProgress = CreationProgress()
            draftPersisted = false
            storylineRecoveryTarget.value = null
            conflictVersion = null
            disableDraftSave()
        }

        private fun newRequestId(): String = UUID.randomUUID().toString()

        companion object {
            const val RECOVERY_POLL_INTERVAL_MS: Long = 3_000
        }
    }

/**
 * 저장하지 않은 "내용"이 같은지. 활성 스토리라인 탭은 읽던 자리일 뿐이라 세지 않는다 —
 * 탭을 훑어보기만 해도 이탈 경고가 뜨면 경고가 신호를 잃는다. 저장할 때는 함께 나간다.
 */
private fun CreationProgress.hasSameContentAs(other: CreationProgress): Boolean =
    copy(activeStorylineIndex = other.activeStorylineIndex) == other

/** 새 스토리라인에는 이전 스토리라인에 딸린 편집이 맞지 않아 비우되, 스토리라인과 무관한 화풍과 공개 범위는 남긴다. */
private fun CreationProgress.forNewStorylines(): CreationProgress =
    CreationProgress(artStyle = artStyle, visibility = visibility)

/** 생성 요청을 키워드 입력으로 되돌린다. 요청에는 고른 직접 입력 태그만 실려 선택을 풀어 둔 태그는 돌아오지 않는다. */
private fun StorylineGenerationCommand.toKeywordSnapshot(): KeywordDraftSnapshot =
    KeywordDraftSnapshot(
        selectedGenreTagIds = genreTagIds,
        customGenreTags = customGenreTags.map { KeywordCustomTagSnapshot(it, selected = true) },
        protagonist = protagonist.toKeywordSnapshot(),
        supportingCharacters = supportingCharacters.map { it.toKeywordSnapshot() },
    )

private fun StoryCharacterInput.toKeywordSnapshot(): KeywordCharacterSnapshot =
    KeywordCharacterSnapshot(
        name = name.orEmpty(),
        gender = gender,
        selectedTagIds = featureTagIds,
        customTags = customTags.map { KeywordCustomTagSnapshot(it, selected = true) },
    )

/** 서버에서 실제로 생성이 돌고 있(었)을 수 있는 복구 대상 레코드인지. 임시 저장본은 아니다. */
private fun PendingStoryCreation?.isInFlight(): Boolean = this is PendingStoryCreation.GeneratingStorylines

private const val REGENERATE_COOLDOWN_MILLIS = 500L

private const val LEAVE_DRAFT_SAVE_WAIT_MILLIS = 5_000L
