package app.manyak.credit.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.manyak.credit.R
import app.manyak.credit.entity.CreditProduct
import app.manyak.credit.entity.PurchasableProduct
import app.manyak.designsystem.component.LoadFailedContent
import app.manyak.designsystem.component.ManyakProgressIndicator
import app.manyak.designsystem.component.ScrollEdgeFade
import app.manyak.designsystem.component.SkeletonSizedBy
import app.manyak.designsystem.component.SkeletonTextLine
import app.manyak.designsystem.component.rememberDelayedProgressVisibility
import app.manyak.designsystem.component.rememberSkeletonPulse
import app.manyak.designsystem.credit.CreditAmountText
import app.manyak.designsystem.theme.ManyakTheme
import java.text.NumberFormat
import app.manyak.designsystem.R as DesignsystemR

/**
 * 구매 탭. 서버가 정한 수량과 Google Play의 표시 가격으로 상품을 그리고, 상품 아래에 환불과 이용 안내를
 * 접지 않고 둔다. 결제 전에 읽어야 하는 안내라 상품을 받지 못했을 때는 그리지 않는다.
 */
@Composable
internal fun CreditPurchaseTab(
    state: CreditChargeUiState,
    collapse: BalanceCollapseState,
    onIntent: (CreditChargeIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (val products = state.products) {
        CreditProductsUiState.Failed ->
            LoadFailedContent(
                message = stringResource(R.string.credit_products_load_failed),
                onRetry = { onIntent(CreditChargeIntent.RetryProducts) },
                modifier = modifier.fillMaxSize().padding(horizontal = ManyakTheme.spacing.gutter),
            )

        CreditProductsUiState.Loading -> ProductSkeleton(modifier = modifier)

        is CreditProductsUiState.Loaded ->
            Box(modifier = modifier.fillMaxSize()) {
                val scrollState = rememberScrollState()
                val collapseConnection =
                    remember(collapse, scrollState) { collapse.connection { scrollState.maxValue - scrollState.value } }
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .nestedScroll(collapseConnection)
                            .verticalScroll(scrollState)
                            .padding(top = ManyakTheme.spacing.compact, bottom = ManyakTheme.spacing.screenBottom),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.gutter)) {
                        products.items.forEach { item ->
                            ProductRow(
                                item = item,
                                purchasingProductId = state.purchasingProductId,
                                onPurchase = { onIntent(CreditChargeIntent.Purchase(item.product.productId)) },
                            )
                        }
                    }
                    PurchaseNotice(modifier = Modifier.padding(top = ManyakTheme.spacing.block))
                }
                ScrollEdgeFade(state = scrollState, modifier = Modifier.align(Alignment.BottomCenter))
            }
    }
}

/** 상품 한 줄. 왼쪽에 기본 수량과 보너스, 오른쪽에 가격 버튼. 결제 중에는 모든 버튼을 잠근다. */
@Composable
private fun ProductRow(
    item: PurchasableProduct,
    purchasingProductId: String?,
    onPurchase: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val numberFormat = remember { NumberFormat.getInstance() }
    val amountStyle = ManyakTheme.typography.bodyLarge
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ManyakTheme.sizes.control)
                .padding(horizontal = ManyakTheme.spacing.gutter),
        horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            CreditAmountText(
                amount = stringResource(R.string.credit_product_amount, numberFormat.format(item.product.baseCredits)),
                style = amountStyle,
                color = ManyakTheme.colors.text,
            )
            if (item.product.bonusCredits > 0) {
                // 마크와 간격만큼 들여 기본 수량의 글자 시작선에 맞춘다.
                val markWidth = with(LocalDensity.current) { amountStyle.fontSize.toDp() }
                Text(
                    modifier = Modifier.padding(start = markWidth + ManyakTheme.spacing.inline),
                    text =
                        stringResource(
                            R.string.credit_product_bonus,
                            numberFormat.format(item.product.bonusCredits),
                        ),
                    style = ManyakTheme.typography.bodyMediumStrong,
                    color = ManyakTheme.colors.textBrand,
                )
            }
        }
        PriceButton(
            price = item.formattedPrice,
            isPurchasing = purchasingProductId == item.product.productId,
            enabled = purchasingProductId == null,
            onClick = onPurchase,
        )
    }
}

@Composable
private fun PriceButton(
    price: String,
    isPurchasing: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val purchasingLabel = stringResource(R.string.credit_purchase_in_progress)
    Button(
        modifier = Modifier.heightIn(min = ManyakTheme.sizes.controlCompact),
        onClick = onClick,
        enabled = enabled,
        shape = ManyakTheme.shapes.control,
        contentPadding =
            PaddingValues(
                horizontal = ManyakTheme.spacing.controlHorizontal,
                vertical = ManyakTheme.spacing.compact,
            ),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = ManyakTheme.colors.brand,
                contentColor = ManyakTheme.colors.textInverse,
                disabledContainerColor = ManyakTheme.colors.backgroundDisabled,
                disabledContentColor = ManyakTheme.colors.textDisabled,
            ),
    ) {
        // 진행 표시로 바꿔도 버튼 폭이 줄지 않게 가격 글자는 자리만 남긴다.
        Box(contentAlignment = Alignment.Center) {
            Text(
                modifier = Modifier.alpha(if (isPurchasing) 0f else 1f),
                text = price,
                style = ManyakTheme.typography.bodyMediumStrong.copy(fontFeatureSettings = "tnum"),
            )
            if (isPurchasing) {
                ManyakProgressIndicator(
                    modifier =
                        Modifier
                            .size(ManyakTheme.sizes.iconSmall)
                            .semantics { contentDescription = purchasingLabel },
                    color = ManyakTheme.colors.textDisabled,
                )
            }
        }
    }
}

/** 결제 전에 알려야 하는 청약철회 제한, 미성년자 취소, 사용 기간과 환불 절차. */
@Composable
private fun PurchaseNotice(modifier: Modifier = Modifier) {
    val items =
        stringArrayResource(R.array.credit_purchase_notice_items).toList() +
            stringResource(
                R.string.credit_purchase_notice_refund,
                stringResource(DesignsystemR.string.business_email),
            )
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = ManyakTheme.spacing.gutter),
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
    ) {
        Text(
            text = stringResource(R.string.credit_purchase_notice_title),
            style = ManyakTheme.typography.bodyMediumStrong,
            color = ManyakTheme.colors.text,
        )
        Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.inline)) {
            items.forEach { item ->
                Row(horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.inline)) {
                    Text(text = "•", style = ManyakTheme.typography.bodySmall, color = ManyakTheme.colors.textSubtle)
                    Text(text = item, style = ManyakTheme.typography.bodySmall, color = ManyakTheme.colors.textSubtle)
                }
            }
        }
    }
}

/**
 * 상품을 받는 동안의 골격. 실제 줄과 같은 높이와 여백을 쓴다. 서버 상품은 대부분 보너스가 있어 수량을 두 줄로 둔다.
 * 금방 끝나는 조회에서 골격이 스쳐 지나가지 않게 잠시 뒤에 그린다. 안내는 상품이 온 뒤에야 그려서 비워 둬도 밀릴 것이 없다.
 */
@Composable
private fun ProductSkeleton(modifier: Modifier = Modifier) {
    val showSkeleton = rememberDelayedProgressVisibility(inProgress = true)
    val label = stringResource(R.string.credit_products_loading)
    // 지연 구간에도 탭 내용 자리는 남겨 좌우로 밀어 탭을 바꾸는 영역이 비지 않게 한다.
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .padding(top = ManyakTheme.spacing.compact)
                .semantics { contentDescription = label },
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.gutter),
    ) {
        if (showSkeleton) {
            val pulse = rememberSkeletonPulse()
            val alpha = { pulse.value }
            repeat(SKELETON_ROW_COUNT) { ProductRowSkeleton(alpha = alpha) }
        }
    }
}

@Composable
private fun ProductRowSkeleton(alpha: () -> Float) {
    val amountStyle = ManyakTheme.typography.bodyLarge
    val markWidth = with(LocalDensity.current) { amountStyle.fontSize.toDp() }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = ManyakTheme.sizes.control)
                .padding(horizontal = ManyakTheme.spacing.gutter),
        horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            SkeletonTextLine(alpha = alpha, style = amountStyle, modifier = Modifier.width(SkeletonAmountWidth))
            SkeletonTextLine(
                alpha = alpha,
                style = ManyakTheme.typography.bodyMediumStrong,
                modifier =
                    Modifier
                        .padding(start = markWidth + ManyakTheme.spacing.inline)
                        .width(SkeletonBonusWidth),
            )
        }
        SkeletonSizedBy(
            alpha = alpha,
            modifier = Modifier.width(SkeletonButtonWidth),
            shape = ManyakTheme.shapes.control,
        ) {
            // 버튼은 최소 터치 영역만큼 위아래 여백을 두고 배치되므로, 그 여백을 빼야 눈에 보이는 버튼 면 크기가 잡힌다.
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                PriceButton(price = "", isPurchasing = false, enabled = false, onClick = {})
            }
        }
    }
}

private const val SKELETON_ROW_COUNT = 6
private val SkeletonAmountWidth = 88.dp
private val SkeletonBonusWidth = 64.dp
private val SkeletonButtonWidth = 96.dp

@Preview(showBackground = true, name = "이프 충전 구매 탭")
@Composable
private fun CreditPurchaseTabPreview() {
    ManyakTheme(darkTheme = false) {
        CreditPurchaseTab(
            collapse = rememberBalanceCollapseState(),
            state =
                CreditChargeUiState(
                    balance = 3230,
                    products =
                        CreditProductsUiState.Loaded(
                            listOf(
                                PurchasableProduct(CreditProduct("credit_1000", 1000, 0, 1000), "₩1,100"),
                                PurchasableProduct(CreditProduct("credit_5000", 5000, 250, 5250), "₩5,500"),
                                PurchasableProduct(CreditProduct("credit_10000", 10000, 1000, 11000), "₩11,000"),
                            ),
                        ),
                    purchasingProductId = "credit_5000",
                ),
            onIntent = {},
        )
    }
}
