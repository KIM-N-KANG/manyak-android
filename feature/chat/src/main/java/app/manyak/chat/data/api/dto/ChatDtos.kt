package app.manyak.chat.data.api.dto

import app.manyak.chat.entity.ChatDetail
import app.manyak.chat.entity.ChatModel
import app.manyak.chat.entity.ChatSummary
import app.manyak.chat.entity.ChatTurn
import app.manyak.chat.entity.GeneratingTurn
import app.manyak.common.data.time.toEpochMillisOrNull
import app.manyak.common.entity.chat.CreatedChat
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * [startSettingId] 가 null 이면 직렬화에서 빠지고 서버가 첫 시작 설정으로 폴백한다. [personaId] 가 null 이면
 * 스토리의 기본 주인공으로 시작한다.
 */
@Serializable
data class ChatCreateRequestDto(
    val storyId: String,
    val startSettingId: String? = null,
    val personaId: String? = null,
)

/**
 * 턴 진행 요청. `null` 필드는 직렬화에서 빠진다(`explicitNulls = false`).
 *
 * [sourceTurnId]·[choiceOrder] 는 고른 선택지를 서버가 기록하는 데만 쓰이고, 값이 낡았거나 범위를
 * 벗어나도 서버가 거절하지 않고 기록만 생략한다.
 *
 * [realtimeImage] 는 기본값을 두지 않는다 — 서버 기본이 켬이라 빠뜨리면 끈 사용자에게도 이미지가
 * 만들어지고 이프가 빠져나간다. 항상 명시해 보낸다.
 *
 * [lastTurnId] 는 화면이 본 마지막 턴이고, 서버의 마지막 턴과 다르면 409 로 거절된다. 첫 턴은 명시적
 * `null` 이어야 하는데 빠지면 서버가 비교를 건너뛴다. 공용 직렬화가 `null` 필드를 빼므로 `JsonNull` 을
 * 값으로 싣도록 [JsonElement] 로 둔다.
 */
@Serializable
data class ChatTurnStreamRequestDto(
    val userInput: String,
    val userSource: String? = null,
    val sourceTurnId: Long? = null,
    val choiceOrder: Int? = null,
    val realtimeImage: Boolean,
    val lastTurnId: JsonElement,
)

/** 재생성 요청. 서버가 보는 마지막 턴과 다르면 409 다. [realtimeImage] 규칙은 턴 진행과 같다. */
@Serializable
data class ChatRegenerateRequestDto(
    val turnId: Long,
    val realtimeImage: Boolean,
)

/** 입력 수정 요청. [turnId] 부터 숨기고 고친 입력으로 새 턴을 만든다. [realtimeImage] 규칙은 턴 진행과 같다. */
@Serializable
data class ChatEditTurnRequestDto(
    val turnId: Long,
    val userInput: String,
    val userSource: String,
    val realtimeImage: Boolean,
)

/** 포크 요청. [turnId] 의 AI 응답까지 복사한다. 응답은 채팅 생성과 같은 구조다. */
@Serializable
data class ChatForkRequestDto(
    val turnId: Long,
)

/**
 * 선택지 생성 응답. **렌더 소스가 아니다** — 화면은 상세 재조회의 `turns[].choices` 로 그린다.
 * 본문을 무시하지 않고 받아 두는 이유는 성공 응답에 본문이 없으면 역직렬화 실패로 판정되기 때문이다.
 */
@Serializable
data class ChatChoicesResponseDto(
    val choices: List<String> = emptyList(),
)

/** 응답의 프롤로그·추천 입력은 채팅방 진입 시 상세 조회로 다시 얻으므로 식별자만 역직렬화한다. */
@Serializable
data class ChatCreateResponseDto(
    val id: String,
)

fun ChatCreateResponseDto.toDomain(): CreatedChat = CreatedChat(id = id)

/** 공유 발급 응답. 링크에 들어가는 토큰만 쓰고 커트라인 턴 수·발급 시각은 역직렬화하지 않는다. */
@Serializable
data class ChatShareResponseDto(
    val shareId: String,
)

/**
 * 채팅 목록 한 건. 카드가 쓰지 않는 참조 스토리 ID·도달 엔딩은 역직렬화하지 않는다.
 *
 * 식별자 밖의 필드에 기본값을 두는 이유는 스토리 목록과 같다 — 서버가 필드를 하나 빼도 목록 전체가
 * 실패로 떨어지지 않게 한다. **웹처럼 필드가 빠진 항목을 목록에서 걸러 내지는 않는다.** 그 필터는
 * 서버 계약이 아니라 생성기가 응답 전 필드를 옵셔널로 뽑은 데 대한 방어이고, 앱이 같은 필터를 두면
 * 계약이 깨졌을 때 그 사실이 오류가 아니라 조용히 짧아진 목록으로 나타난다.
 */
@Serializable
data class ChatSummaryDto(
    val id: String,
    val storyId: String = "",
    val storyTitle: String = "",
    val thumbnailUrlSm: String? = null,
    val lastStoryPreview: String = "",
    val turnCount: Long = 0,
    val updatedAt: String? = null,
)

fun ChatSummaryDto.toDomain(): ChatSummary =
    ChatSummary(
        id = id,
        storyId = storyId,
        storyTitle = storyTitle,
        thumbnailUrl = thumbnailUrlSm?.takeIf { url -> url.isNotBlank() },
        // 빈 미리보기는 완료 턴이 없는 채팅의 정상 값이라 걸러 내지 않는다 — 카드가 안내 문구로 대신한다.
        lastStoryPreview = lastStoryPreview,
        turnCount = turnCount,
        updatedAtEpochMillis = updatedAt?.toEpochMillisOrNull(),
    )

@Serializable
data class ChatDetailResponseDto(
    val id: String,
    val storyId: String,
    val storyTitle: String = "",
    val prologue: String = "",
    val turns: List<ChatTurnDto> = emptyList(),
    val suggestedInputs: List<String> = emptyList(),
    val generatingTurn: GeneratingTurnDto? = null,
    /** 유효 모델 코드. 보관한 모델이 내려갔으면 서버가 기본 모델로 바꿔 준다. */
    val model: String? = null,
    /** 출력 분량. true 면 긴 응답이다. */
    val longResponse: Boolean = false,
)

@Serializable
data class ChatModelDto(
    val code: String,
    val name: String,
    val turnCost: Long,
    /** 로그인 회원에게 프로모션이 진행 중일 때만 온다. */
    val promotion: ChatModelPromotionDto? = null,
)

/** 종료 시각도 오지만 화면에 쓰지 않아 역직렬화하지 않는다. */
@Serializable
data class ChatModelPromotionDto(
    val turnCost: Long,
)

/** 채팅 설정 변경. 서버가 null 을 거절하므로 바꾸지 않을 필드는 null 로 둬 직렬화에서 빠지게 한다. */
@Serializable
data class ChangeChatSettingsRequestDto(
    val model: String? = null,
    val longResponse: Boolean? = null,
)

/** 진행 중인 생성. [type] 은 `CONTINUE`(이어쓰기), `REGENERATE`(재생성) 또는 `EDIT`(입력 수정)다. */
@Serializable
data class GeneratingTurnDto(
    val generationId: String,
    val type: String = "",
    val userInput: String = "",
    val targetTurnId: Long? = null,
)

@Serializable
data class ChatTurnDto(
    val id: Long,
    val userInput: String = "",
    val aiOutput: String = "",
    val choices: List<String> = emptyList(),
    val reachedEnding: String? = null,
)

fun ChatDetailResponseDto.toDomain(): ChatDetail =
    ChatDetail(
        id = id,
        storyId = storyId,
        storyTitle = storyTitle,
        prologue = prologue,
        turns =
            turns.map { turn ->
                ChatTurn(
                    id = turn.id,
                    userInput = turn.userInput,
                    aiOutput = turn.aiOutput,
                    choices = turn.choices,
                    reachedEnding = turn.reachedEnding?.takeIf { name -> name.isNotBlank() },
                )
            },
        suggestedInputs = suggestedInputs,
        model = model,
        longResponse = longResponse,
        generatingTurn =
            generatingTurn?.let { generating ->
                // 대상 턴이 없으면 자리를 잡을 수 없어 이어쓰기처럼 목록 끝에 그린다.
                val targetTurnId = generating.targetTurnId.takeIf { generating.type in TargetedTypes }
                GeneratingTurn(
                    generationId = generating.generationId,
                    userInput = generating.userInput,
                    targetTurnId = targetTurnId,
                    isEdit = targetTurnId != null && generating.type == TYPE_EDIT,
                )
            },
    )

private const val TYPE_EDIT = "EDIT"
private val TargetedTypes = setOf("REGENERATE", TYPE_EDIT)

fun ChatModelDto.toDomain(): ChatModel =
    ChatModel(code = code, name = name, turnCost = turnCost, promotionTurnCost = promotion?.turnCost)
