package app.manyak.chat.room.presentation

import app.manyak.chat.entity.GeneratingTurn
import app.manyak.chat.room.presentation.composer.ChatComposerState
import app.manyak.chat.room.presentation.suggestion.FilledSuggestion

/** 진행 중인 생성이 확정 목록의 어느 자리를 바꾸는지. */
sealed interface GenerationKind {
    /** 이어쓰기. 새 턴이 목록 끝에 붙는다. */
    data object Continue : GenerationKind

    /** 재생성. [turnId] 가 목록에서 자리를 지킨 채 진행 블록으로 바뀐다. */
    data class Regenerate(
        val turnId: Long,
    ) : GenerationKind

    /** 입력 수정. 끝나면 [turnId] 부터 새 턴 하나로 바뀌므로 진행 중에는 그 뒤의 턴을 숨긴다. */
    data class Edit(
        val turnId: Long,
    ) : GenerationKind
}

/** 진행 블록이 대신하는 턴. 이어쓰기면 `null` 이다. */
val GenerationKind.replacingTurnId: Long?
    get() =
        when (this) {
            GenerationKind.Continue -> null
            is GenerationKind.Regenerate -> turnId
            is GenerationKind.Edit -> turnId
        }

/** 서버가 알려 준 생성 중인 턴의 종류. 대상 턴이 없으면 입력 수정이어도 목록 끝에 붙는다. */
internal val GeneratingTurn.kind: GenerationKind
    get() =
        when {
            targetTurnId == null -> GenerationKind.Continue
            isEdit -> GenerationKind.Edit(targetTurnId)
            else -> GenerationKind.Regenerate(targetTurnId)
        }

/**
 * 채팅방이 따라가는 생성 하나의 수명. 전송, 재생성, 입력 수정의 가드와 화면 잠금이 이 값 하나를 본다.
 *
 * [Idle] 에서 [Phase.RECEIVING] 으로 열리고, 받는 중에서 [Phase.PAUSED] 나 [Phase.SETTLING] 으로, 멈춘 수신에서
 * [Phase.SETTLING] 으로 간다. 확정 중에서는 [Idle] 로 끝나거나 다른 생성으로 이어지는데, 앱이 보이면
 * [Phase.RECEIVING] 이고 백그라운드면 [Phase.PAUSED] 다.
 */
internal sealed interface Generation {
    data object Idle : Generation

    /** [sent] 는 컴포저에서 보낸 이어쓰기가 비운 입력이다. 서버가 받지 않은 것이 확실할 때만 되돌린다. */
    data class Active(
        val kind: GenerationKind,
        val phase: Phase,
        val sent: SentInput? = null,
    ) : Generation

    enum class Phase {
        /** 사건을 받는 중. 백그라운드로 가면 끊는다. */
        RECEIVING,

        /** 백그라운드라 수신을 끊었거나 이어받은 생성을 받지 않았다. 돌아오면 상세로 다시 맞춘다. */
        PAUSED,

        /** 결과를 상세로 확정하는 중. 백그라운드로 가도 끊지 않는다. 삭제가 끊었으면 삭제 결과가 다음을 정한다. */
        SETTLING,
    }
}

/** 전송하며 비운 컴포저와 채우기 기억. 되돌릴 때 둘이 함께 돌아가야 출처 판정이 어긋나지 않는다. */
internal data class SentInput(
    val composer: ChatComposerState,
    val filled: FilledSuggestion?,
)
