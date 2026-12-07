package app.manyak.chat.room.presentation.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.manyak.chat.entity.ChatInputMode
import app.manyak.chat.room.presentation.tour.ChatTourTarget
import app.manyak.chat.room.presentation.tour.ChatTourTargets
import app.manyak.chat.room.presentation.tour.chatTourTarget
import app.manyak.designsystem.component.ManyakDestructiveDialog
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.chat.R as ChatR
import app.manyak.designsystem.R as DesignsystemR

/** 컴포저 아래 줄. 왼쪽부터 추가 버튼·설정 버튼이고 턴 비용과 전송만 오른쪽 끝이다. */
@Composable
internal fun ComposerToolbar(
    mode: ChatInputMode,
    canAddBlock: Boolean,
    enabled: Boolean,
    realtimeImageEnabled: Boolean,
    turnCost: Long?,
    promotionTurnCost: Long?,
    modelName: String?,
    longResponseEnabled: Boolean,
    modelCode: String?,
    sendState: SendButtonState,
    actions: ChatComposerActions,
    onInsertEmphasis: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    tourTargets: ChatTourTargets? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.inline),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 왼쪽 묶음은 오른쪽을 재고 남은 폭만 받는다. 큰 글자에서 폭이 모자라도 전송 버튼이 밀려나지 않는다.
        ComposerToolbarLeading(
            mode = mode,
            canAddBlock = canAddBlock,
            enabled = enabled,
            actions = actions,
            onInsertEmphasis = onInsertEmphasis,
            tourTargets = tourTargets,
            modifier = Modifier.weight(1f),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.inline),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 전송 버튼 상태(전송, 랜덤, 대기)가 바뀌어도 자리가 그대로다. 비용은 전송 버튼을 잰 뒤 남은 폭을 받는다.
            ChatTurnCostButton(
                modifier = Modifier.weight(1f, fill = false),
                turnCost = turnCost,
                promotionTurnCost = promotionTurnCost,
                realtimeImageEnabled = realtimeImageEnabled,
                modelName = modelName,
                longResponseEnabled = longResponseEnabled,
                modelCode = modelCode,
            )
            ComposerSendButton(
                modifier = Modifier.chatTourTarget(tourTargets, ChatTourTarget.SEND),
                state = sendState,
                onClick = onSend,
            )
        }
    }
}

/** 툴바 왼쪽의 추가 버튼과 설정 버튼. */
@Composable
private fun ComposerToolbarLeading(
    mode: ChatInputMode,
    canAddBlock: Boolean,
    enabled: Boolean,
    actions: ChatComposerActions,
    onInsertEmphasis: () -> Unit,
    tourTargets: ChatTourTargets?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.inline),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val blockMode = mode == ChatInputMode.BLOCK
        // 설정 버튼을 먼저 재고 추가 버튼이 남은 폭을 나눠 받는다.
        ComposerChipButton(
            modifier = Modifier.weight(1f, fill = false).chatTourTarget(tourTargets, ChatTourTarget.ADD_SITUATION),
            text = stringResource(ChatR.string.chat_composer_add_situation),
            // 일반 모드에서는 칸이 늘지 않으므로 개수 상한과 무관하다.
            enabled = enabled && (!blockMode || canAddBlock),
            // 블럭 모드는 칸을 하나 늘리고, 일반 모드는 고른 구간을 강조 마커로 감싼다.
            onClick = {
                if (blockMode) {
                    actions.onAddBlock(InputBlockType.SITUATION)
                } else {
                    onInsertEmphasis()
                }
            },
        )
        if (blockMode) {
            ComposerChipButton(
                modifier = Modifier.weight(1f, fill = false).chatTourTarget(tourTargets, ChatTourTarget.ADD_DIALOGUE),
                text = stringResource(ChatR.string.chat_composer_add_dialogue),
                enabled = enabled && canAddBlock,
                onClick = { actions.onAddBlock(InputBlockType.DIALOGUE) },
            )
        }
        ComposerIconButton(
            modifier = Modifier.chatTourTarget(tourTargets, ChatTourTarget.SETTINGS),
            iconRes = DesignsystemR.drawable.ic_gear,
            contentDescription = stringResource(ChatR.string.chat_settings_open),
            onClick = actions.onOpenSettings,
            enabled = true,
        )
    }
}

/** 내용이 있는 블럭을 지울 때만 뜬다. 빈 블럭은 묻지 않고 바로 지운다. */
@Composable
internal fun RemoveBlockDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ManyakDestructiveDialog(
        title = stringResource(ChatR.string.chat_composer_remove_block_title),
        description = stringResource(ChatR.string.chat_composer_remove_block_description),
        confirmLabel = stringResource(ChatR.string.chat_composer_remove_block_confirm),
        cancelLabel = stringResource(ChatR.string.chat_composer_remove_block_cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
