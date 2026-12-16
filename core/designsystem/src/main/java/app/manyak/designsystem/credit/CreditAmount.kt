package app.manyak.designsystem.credit

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import app.manyak.designsystem.component.rememberSkeletonPulse

/**
 * 자리표시 숫자에 얹는 옅어짐. 골격을 깔아 두고 값을 기다리는 자리라 조회 중 목록과 같은 맥박을 쓴다.
 * 값이 도착하면 [pending] 이 false 가 되어 애니메이션이 조합에서 빠진다. 돌려준 값은 그리기 단계에서 읽어야
 * 맥동이 부른 쪽을 프레임마다 다시 구성하지 않는다.
 */
@Composable
fun creditAmountAlpha(pending: Boolean): () -> Float {
    val pulse = if (pending) rememberSkeletonPulse() else null
    return { pulse?.value ?: 1f }
}

/**
 * 이프 수치 하나가 문장 가운데 들어간 문구. 값을 아직 모르면 [amount] 자리만 맥동하고 나머지 글은 그대로 둔다.
 * 문장 전체를 옅게 하면 이미 정해진 안내까지 조회 중처럼 읽힌다.
 *
 * 수치 자리를 찾으려고 [templateRes] 의 원문을 그대로 읽으므로, 문구에는 `%1$s` 하나만 두고 다른 서식 지정자를 두지 않는다.
 * [color] 는 문구를 그리는 글자색이다. 맥동은 그 색의 투명도로 얹는다.
 */
@Composable
fun creditAmountSentence(
    @StringRes templateRes: Int,
    amount: String,
    pending: Boolean,
    color: Color,
): AnnotatedString {
    val template = stringResource(templateRes)
    // 문장 가운데 수치의 글자색에 얹는 투명도라 그리기 단계로 미룰 수 없다.
    val amountAlpha = creditAmountAlpha(pending).invoke()
    val amountStart = template.indexOf(AMOUNT_ARGUMENT)
    if (amountStart < 0) return AnnotatedString(template)
    return buildAnnotatedString {
        append(template.substring(0, amountStart))
        withStyle(SpanStyle(color = color.copy(alpha = color.alpha * amountAlpha))) { append(amount) }
        append(template.substring(amountStart + AMOUNT_ARGUMENT.length))
    }
}

private const val AMOUNT_ARGUMENT = "%1\$s"
