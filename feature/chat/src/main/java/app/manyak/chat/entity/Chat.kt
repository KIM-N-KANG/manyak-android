package app.manyak.chat.entity

/**
 * 채팅 목록 카드 한 건. 카드가 그리지 않는 도달 엔딩은 담지 않는다. 참조 스토리 ID 는 카드가
 * 그리지는 않지만 카드에서 여는 신고의 대상이라 담는다.
 *
 * [updatedAtEpochMillis] 가 문자열이 아니라 시각인 이유는 카드가 상대 시간("3일 전")으로 그리기
 * 때문이다. 와이어 형식을 아는 곳은 데이터 계층이고, 형식이 예상과 다르면 `null` 로 와서 카드가
 * 시각 자리를 그리지 않는다.
 */
data class ChatSummary(
    val id: String,
    /** 참조 스토리. 신고는 스토리 단위라 카드에서 신고를 열 때 이 값을 쓴다. */
    val storyId: String,
    val storyTitle: String,
    val thumbnailUrl: String?,
    /** 마지막 AI 출력 전문. 완료 턴이 없는 채팅은 빈 문자열이며 카드가 안내 문구로 대신한다. */
    val lastStoryPreview: String,
    val turnCount: Long,
    val updatedAtEpochMillis: Long?,
) {
    val hasReferenceStory: Boolean get() = storyId.isNotBlank() && storyTitle.isNotBlank()
}

/** 채팅 상세. 렌더 순서는 프롤로그 → 각 턴(사용자 입력 → AI 출력)이다. */
data class ChatDetail(
    val id: String,
    val storyId: String,
    val storyTitle: String,
    val prologue: String,
    val turns: List<ChatTurn>,
    /** 첫 입력 후보. 턴이 0개일 때만 채워져 온다. */
    val suggestedInputs: List<String>,
    /** 서버가 아직 만들고 있는 턴. 나가 있는 동안에도 생성이 이어지므로 들어온 화면이 이어받는다. */
    val generatingTurn: GeneratingTurn? = null,
    /** 이 채팅의 모델 코드. 다음 턴부터 이 모델의 가격으로 차감된다. */
    val model: String? = null,
    /** 이 채팅의 출력 분량. true 면 긴 응답이다. */
    val longResponse: Boolean = false,
)

/**
 * 고를 수 있는 채팅 모델. 목록과 이름, 가격은 서버가 정하며 [code] 가 모델 변경 요청의 값이다.
 *
 * @property turnCost 턴 체험을 다 쓴 뒤 한 턴(재생성 포함)에 드는 정가 이프.
 * @property promotionTurnCost 진행 중인 회원 프로모션의 턴 가격. 서버가 진행 중일 때만 주며 그동안 정가 대신
 * 이 가격을 낸다. 종료 시각은 화면에 쓰지 않아 담지 않고, 끝나면 모델 목록을 다시 받을 때 사라진다.
 */
data class ChatModel(
    val code: String,
    val name: String,
    val turnCost: Long,
    val promotionTurnCost: Long? = null,
)

/** 진행 중인 생성. 이어쓰기, 재생성과 입력 수정을 합쳐 채팅마다 하나만 돈다. */
data class GeneratingTurn(
    /** 재연결 경로에 싣는 생성 ID. */
    val generationId: String,
    val userInput: String,
    /** 재생성과 입력 수정이 대신하는 턴, 이어쓰기면 `null` 이다. */
    val targetTurnId: Long?,
    /** 입력 수정이면 끝난 뒤 [targetTurnId] 부터 새 턴 하나로 바뀌어, 진행 중에는 그 뒤의 턴을 숨긴다. */
    val isEdit: Boolean = false,
)

/** 턴 하나 — 사용자 입력과 그에 대한 AI 출력의 짝. */
data class ChatTurn(
    val id: Long,
    val userInput: String,
    val aiOutput: String,
    /**
     * 다음 행동 선택지. 별도 요청으로 생성해 저장하는 값이라 생성 전에는 비어 있고, 화면은
     * 마지막 턴의 것만 그린다.
     */
    val choices: List<String> = emptyList(),
    /** 이 턴에서 도달한 엔딩의 이름. 도달하지 않았으면 `null` 이다. */
    val reachedEnding: String? = null,
)

/**
 * 전송한 문장의 출처. 서버는 문자열만으로 "추천과 같은 문장을 사용자가 직접 썼다"를 가릴 수 없어
 * 입력 방식을 아는 클라이언트가 정한다. [wireValue] 는 서버 계약의 표기다.
 */
enum class UserSource(
    val wireValue: String,
) {
    /** 직접 입력했다. */
    TYPED("typed"),

    /** 추천·선택지를 그대로 보냈다. */
    CHOICE("choice"),

    /** 추천·선택지를 채운 뒤 고쳐서 보냈다. */
    EDITED_CHOICE("edited_choice"),
}
