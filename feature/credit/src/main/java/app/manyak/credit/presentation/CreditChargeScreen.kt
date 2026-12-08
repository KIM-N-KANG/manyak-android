package app.manyak.credit.presentation

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.presentation.LocalAnalytics
import app.manyak.common.entity.credit.CreditTransaction
import app.manyak.common.entity.credit.CreditTransactionReason
import app.manyak.common.entity.credit.CreditTransactionType
import app.manyak.common.presentation.credit.CreditHistoryUiState
import app.manyak.common.presentation.credit.amountText
import app.manyak.common.presentation.credit.dateLine
import app.manyak.common.presentation.credit.isEarned
import app.manyak.common.presentation.credit.reasonLabel
import app.manyak.common.presentation.credit.subtitle
import app.manyak.core.navigation.CreditChargeInitialTab
import app.manyak.credit.R
import app.manyak.designsystem.component.ManyakDetailHeader
import app.manyak.designsystem.component.ManyakPullToRefreshBox
import app.manyak.designsystem.component.ScrollEdgeFade
import app.manyak.designsystem.component.SkeletonSizedBy
import app.manyak.designsystem.component.remainingForwardScrollPx
import app.manyak.designsystem.component.rememberDelayedProgressVisibility
import app.manyak.designsystem.component.rememberSkeletonPulse
import app.manyak.designsystem.component.rememberSkeletonPulseAlpha
import app.manyak.designsystem.component.swipeBetweenTabs
import app.manyak.designsystem.credit.CreditAmountText
import app.manyak.designsystem.credit.CreditHistoryRow
import app.manyak.designsystem.credit.LoadMoreWhenListEnds
import app.manyak.designsystem.credit.creditHistoryItems
import app.manyak.designsystem.theme.ManyakTheme
import java.text.NumberFormat
import app.manyak.common.R as CommonR
import app.manyak.designsystem.R as DesignsystemR

/**
 * 이프 충전.
 *
 * 잔액 상자는 탭 내용과 함께 위로 올라가고 탭 줄은 헤더 바로 아래에 남는다. 잔액은 어느 탭에서 무엇을 하든
 * 보여야 하는 값이라, 상자의 숫자가 헤더 뒤로 들어가는 만큼 헤더 오른쪽에 같은 잔액을 띄운다.
 */
@Composable
fun CreditChargeScreen(
    initialTab: CreditChargeInitialTab,
    onBack: () -> Unit,
    inviteEntry: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CreditChargeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    // 보상 금액은 효과가 도착할 때 정해져 서식만 나중에 채운다.
    val attendanceClaimed = stringResource(R.string.credit_attendance_claimed)
    val attendanceAlready = stringResource(R.string.credit_attendance_already)
    val attendanceFailed = stringResource(R.string.credit_attendance_failed)
    val refreshFailed = stringResource(CommonR.string.story_refresh_failed)
    val purchaseCredited = stringResource(R.string.credit_purchase_credited)
    val purchaseCreditedUnknown = stringResource(R.string.credit_purchase_credited_unknown_amount)
    val purchaseConfirming = stringResource(R.string.credit_purchase_confirming)
    val purchasePending = stringResource(R.string.credit_purchase_pending)
    val purchaseRejected = stringResource(R.string.credit_purchase_rejected)
    val purchaseFailed = stringResource(R.string.credit_purchase_failed)

    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.uiEffect.collect { effect ->
                val message =
                    when (effect) {
                        CreditChargeEffect.ShowRefreshFailed -> refreshFailed
                        is CreditChargeEffect.AttendanceRewarded -> attendanceClaimed.format(effect.amount)
                        CreditChargeEffect.AttendanceAlreadyDone -> attendanceAlready
                        CreditChargeEffect.AttendanceFailed -> attendanceFailed
                        is CreditChargeEffect.PurchaseCredited ->
                            effect.totalCredits?.let { purchaseCredited.format(NumberFormat.getInstance().format(it)) }
                                ?: purchaseCreditedUnknown
                        CreditChargeEffect.PurchaseConfirming -> purchaseConfirming
                        CreditChargeEffect.PurchasePending -> purchasePending
                        CreditChargeEffect.PurchaseRejected -> purchaseRejected
                        CreditChargeEffect.PurchaseFailed -> purchaseFailed
                    }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 이프는 채팅·제작에서 줄어들고 여기서 출석으로 늘어난다. 화면이 보일 때마다 잔액을 맞춘다.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onIntent(CreditChargeIntent.ScreenShown) }
    // 결제 화면은 이 화면 위에 뜨므로 닫히면 다시 앞에 온다.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onIntent(CreditChargeIntent.ScreenResumed) }

    CreditChargeContent(
        initialTab = initialTab,
        state = state,
        onBack = onBack,
        onIntent = viewModel::onIntent,
        inviteEntry = inviteEntry,
        modifier = modifier,
    )
}

/** 헤더, 접히는 잔액 상자, 탭 줄과 고른 탭의 내용. */
@Composable
private fun CreditChargeContent(
    initialTab: CreditChargeInitialTab,
    state: CreditChargeUiState,
    onBack: () -> Unit,
    onIntent: (CreditChargeIntent) -> Unit,
    inviteEntry: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val collapse = rememberBalanceCollapseState()
    val amountLine = remember { AmountLine() }
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        ManyakDetailHeader(
            titleRes = R.string.credit_charge_title,
            onBack = onBack,
            trailing = {
                HeaderBalance(
                    balance = state.balance,
                    revealProgress = { amountLine.revealProgress(collapse.collapsedPx) },
                )
            },
        )
        CollapsibleBalance(collapse = collapse, amountLine = amountLine) {
            CreditBalanceBox(
                balance = state.balance,
                modifier = Modifier.padding(horizontal = ManyakTheme.spacing.gutter),
                amountModifier = Modifier.onPlaced(amountLine::onAmountPlaced),
            )
            Spacer(modifier = Modifier.height(ManyakTheme.spacing.gutter))
        }
        CreditChargeTabs(
            initialTab = initialTab,
            state = state,
            collapse = collapse,
            onIntent = onIntent,
            inviteEntry = inviteEntry,
        )
    }
}

/**
 * 헤더 오른쪽의 작은 잔액. 상자의 숫자가 헤더로 들어가는 것처럼 아래에서 살짝 올라오며 나타난다.
 * 같은 잔액을 상자가 이미 읽어 주므로 화면 낭독기에서는 뺀다.
 */
@Composable
private fun HeaderBalance(
    balance: Long?,
    revealProgress: () -> Float,
) {
    val style = ManyakTheme.typography.bodyLargeStrong.copy(fontFeatureSettings = "tnum")
    val rise = with(LocalDensity.current) { ManyakTheme.spacing.compact.toPx() }
    Box(
        modifier =
            Modifier
                .graphicsLayer {
                    val progress = revealProgress()
                    alpha = progress
                    translationY = (1f - progress) * rise
                }.clearAndSetSemantics {},
    ) {
        if (balance == null) {
            // 숨어 있는 동안에도 맥동은 돌므로 값을 그리기 단계에서만 읽어 헤더를 프레임마다 다시 구성하지 않는다.
            val pulse = rememberSkeletonPulse()
            SkeletonSizedBy(
                alpha = 1f,
                modifier = Modifier.width(HeaderSkeletonWidth).graphicsLayer { alpha = pulse.value },
            ) {
                CreditAmountText(amount = "", style = style, color = ManyakTheme.colors.text)
            }
        } else {
            CreditAmountText(
                amount = remember(balance) { NumberFormat.getInstance().format(balance) },
                style = style,
                color = ManyakTheme.colors.text,
            )
        }
    }
}

/** 탭 줄과 고른 탭의 내용. 탭을 누르거나 내용을 좌우로 밀어 바꾼다. */
@Composable
private fun ColumnScope.CreditChargeTabs(
    initialTab: CreditChargeInitialTab,
    state: CreditChargeUiState,
    collapse: BalanceCollapseState,
    onIntent: (CreditChargeIntent) -> Unit,
    inviteEntry: @Composable () -> Unit,
) {
    // 탭은 목적지가 아니라 화면 상태다. 라우트는 처음 열 탭만 정하고, 이후 선택은 구성 변경에서만 유지한다.
    var selectedTab by rememberSaveable { mutableStateOf(initialTab.toTab()) }
    val analytics = LocalAnalytics.current
    val selectTab: (CreditChargeTab) -> Unit = { tab ->
        // 같은 탭 재선택은 전환이 아니다.
        if (tab != selectedTab) {
            analytics.track(AnalyticsEvent.CreditChargeTabSelected(tab.name.lowercase()))
            // 탭 내용은 새로 그려져 맨 위에서 시작하므로 상자도 함께 편다.
            collapse.expand()
        }
        selectedTab = tab
    }
    CreditChargeTabRow(selected = selectedTab, onSelect = selectTab)
    val contentModifier =
        Modifier.weight(1f).swipeBetweenTabs(
            selectedIndex = selectedTab.ordinal,
            tabCount = CreditChargeTab.entries.size,
            onSelect = { selectTab(CreditChargeTab.entries[it]) },
        )
    when (selectedTab) {
        CreditChargeTab.PURCHASE ->
            CreditPurchaseTab(
                state = state,
                collapse = collapse,
                onIntent = onIntent,
                modifier = contentModifier,
            )

        CreditChargeTab.FREE ->
            CreditFreeChargeTab(
                state = state,
                collapse = collapse,
                onIntent = onIntent,
                inviteEntry = inviteEntry,
                modifier = contentModifier,
            )

        CreditChargeTab.HISTORY ->
            CreditHistoryTab(
                state = state,
                collapse = collapse,
                onIntent = onIntent,
                modifier = contentModifier,
            )
    }
}

/** 내역 탭. 원장 목록만 담고 잔액은 화면 위 상자가 이미 말한다. */
@Composable
private fun CreditHistoryTab(
    state: CreditChargeUiState,
    collapse: BalanceCollapseState,
    onIntent: (CreditChargeIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val history = state.history
    val listState = rememberLazyListState()
    val collapseConnection =
        remember(collapse, listState) { collapse.connection { listState.layoutInfo.remainingForwardScrollPx() } }
    LoadMoreWhenListEnds(
        listState = listState,
        enabled = history.canLoadMore,
        onLoadMore = { onIntent(CreditChargeIntent.LoadMore) },
    )

    ManyakPullToRefreshBox(
        modifier = modifier,
        isRefreshing = history.isRefreshing,
        onRefresh = { onIntent(CreditChargeIntent.Refresh) },
        // 헤더가 목록 위에 따로 있어 표시자를 내려 둘 chrome 이 없다.
        contentPadding = PaddingValues(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().nestedScroll(collapseConnection),
            state = listState,
            contentPadding =
                PaddingValues(
                    start = ManyakTheme.spacing.gutter,
                    end = ManyakTheme.spacing.gutter,
                    top = ManyakTheme.spacing.compact,
                    bottom = ManyakTheme.spacing.screenBottom,
                ),
        ) {
            creditHistoryItems(
                items = history.items,
                isLoading = history.isLoading,
                loadFailed = history.loadFailed,
                isLoadingMore = history.isLoadingMore,
                loadMoreFailed = history.loadMoreFailed,
                onRetry = { onIntent(CreditChargeIntent.Retry) },
                onLoadMore = { onIntent(CreditChargeIntent.LoadMore) },
            ) { transaction ->
                CreditHistoryRow(
                    label = transaction.reasonLabel(),
                    subtitle = transaction.subtitle(),
                    dateLine = transaction.dateLine(),
                    amount = transaction.amountText(),
                    isEarned = transaction.isEarned,
                )
            }
        }
        ScrollEdgeFade(state = listState, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

/** 내 이프 잔액. 라벨이 위, 값이 아래 오른쪽에 온다. */
@Composable
private fun CreditBalanceBox(
    balance: Long?,
    modifier: Modifier = Modifier,
    amountModifier: Modifier = Modifier,
) {
    val amountStyle = ManyakTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum")
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(ManyakTheme.colors.backgroundNeutral, ManyakTheme.shapes.card)
                .padding(ManyakTheme.spacing.gutter),
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.inline),
    ) {
        Text(
            text = stringResource(DesignsystemR.string.credit_balance_label),
            style = ManyakTheme.typography.bodyMediumStrong,
            color = ManyakTheme.colors.textSubtle,
        )
        if (balance == null) {
            // 마크와 수치 줄을 빈 값으로 그려 높이를 재야 잔액이 와도 아래 탭이 밀리지 않는다.
            // 상자가 늘 자리를 차지하므로 지연 구간에는 같은 크기의 빈 자리로 둔다.
            val showSkeleton = rememberDelayedProgressVisibility(inProgress = true)
            SkeletonSizedBy(
                alpha = if (showSkeleton) rememberSkeletonPulseAlpha() else 0f,
                modifier = amountModifier.align(Alignment.End).width(BalanceSkeletonWidth),
            ) {
                CreditAmountText(amount = "", style = amountStyle, color = ManyakTheme.colors.text)
            }
        } else {
            CreditAmountText(
                modifier = amountModifier.align(Alignment.End),
                amount = remember(balance) { NumberFormat.getInstance().format(balance) },
                style = amountStyle,
                color = ManyakTheme.colors.text,
            )
        }
    }
}

private val BalanceSkeletonWidth = 96.dp
private val HeaderSkeletonWidth = 64.dp

@Preview(showBackground = true, name = "이프 충전 · 내역")
@Composable
private fun CreditHistoryTabPreview() {
    ManyakTheme(darkTheme = false) {
        CreditHistoryTab(
            state =
                CreditChargeUiState(
                    balance = 3230,
                    history =
                        CreditHistoryUiState(
                            isLoading = false,
                            items =
                                listOf(
                                    CreditTransaction(
                                        type = CreditTransactionType.SPEND,
                                        reason = CreditTransactionReason.CHAT_TURN,
                                        amount = 20,
                                        title = "유운잔검기",
                                        expiresDate = null,
                                        createdDate = "2026-08-31",
                                    ),
                                    CreditTransaction(
                                        type = CreditTransactionType.EARN,
                                        reason = CreditTransactionReason.ATTENDANCE_REWARD,
                                        amount = 700,
                                        title = null,
                                        expiresDate = "2026-09-30",
                                        createdDate = "2026-08-31",
                                    ),
                                ),
                        ),
                ),
            collapse = rememberBalanceCollapseState(),
            onIntent = {},
        )
    }
}
