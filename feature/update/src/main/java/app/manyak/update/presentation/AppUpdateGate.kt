package app.manyak.update.presentation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.manyak.designsystem.component.ManyakConfirmDialog
import app.manyak.designsystem.component.ManyakProgressIndicator
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.update.R
import app.manyak.update.entity.AppUpdateRequirement

/**
 * 앱 전체를 감싼다. 필수 업데이트면 [content] 대신 닫을 수 없는 화면을 그리고, 권장 업데이트면 [content] 위에
 * 닫을 수 있는 안내를 띄운다.
 *
 * 필수 화면은 아래 그래프를 구성에서 빼므로 뒤로 돌아갈 화면이 없다. 뒤로가기는 앱을 나갈 뿐이고 다시 열면 같은
 * 화면이다.
 */
@Composable
fun AppUpdateGate(
    viewModel: AppUpdateViewModel = hiltViewModel(),
    content: @Composable () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.uiEffect.collect { effect ->
                when (effect) {
                    is AppUpdateEffect.OpenStore -> openStore(context, effect.storeUrl)
                    AppUpdateEffect.StoreLinkUnavailable -> showStoreUnavailable(context)
                }
            }
        }
    }
    if (state.requirement == AppUpdateRequirement.REQUIRED) {
        AppUpdateRequiredScreen(
            findingStoreLink = state.findingStoreLink,
            onUpdate = { viewModel.onIntent(AppUpdateIntent.Update) },
        )
    } else {
        content()
        if (state.requirement == AppUpdateRequirement.RECOMMENDED) {
            ManyakConfirmDialog(
                title = stringResource(R.string.update_recommended_title),
                description = stringResource(R.string.update_recommended_body),
                confirmLabel = stringResource(R.string.update_action),
                cancelLabel = stringResource(R.string.update_later),
                onConfirm = { viewModel.onIntent(AppUpdateIntent.Update) },
                onDismiss = { viewModel.onIntent(AppUpdateIntent.Dismiss) },
            )
        }
    }
}

@Composable
internal fun AppUpdateRequiredScreen(
    findingStoreLink: Boolean,
    onUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = ManyakTheme.spacing.gutter)
                .padding(bottom = ManyakTheme.spacing.screenBottom),
    ) {
        // 큰 글자에서 문구가 넘치면 버튼을 밀어내지 않고 문구만 스크롤한다.
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.component),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = stringResource(R.string.update_required_title),
                    style = ManyakTheme.typography.titleLarge,
                    color = ManyakTheme.colors.text,
                    textAlign = TextAlign.Center,
                )
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = stringResource(R.string.update_required_body),
                    style = ManyakTheme.typography.bodyMedium,
                    color = ManyakTheme.colors.textSubtle,
                    textAlign = TextAlign.Center,
                )
            }
        }
        UpdateButton(findingStoreLink = findingStoreLink, onClick = onUpdate)
    }
}

@Composable
private fun UpdateButton(
    findingStoreLink: Boolean,
    onClick: () -> Unit,
) {
    val findingLabel = stringResource(R.string.update_finding_store_link)
    Button(
        modifier = Modifier.fillMaxWidth().heightIn(min = ManyakTheme.sizes.control),
        onClick = onClick,
        enabled = !findingStoreLink,
        shape = ManyakTheme.shapes.control,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = ManyakTheme.colors.brand,
                contentColor = ManyakTheme.colors.textInverse,
                disabledContainerColor = ManyakTheme.colors.backgroundDisabled,
                disabledContentColor = ManyakTheme.colors.textDisabled,
            ),
    ) {
        // 진행 표시로 바꿔도 버튼 높이가 그대로이게 문구는 자리만 남긴다.
        Box(contentAlignment = Alignment.Center) {
            Text(
                modifier = Modifier.alpha(if (findingStoreLink) 0f else 1f),
                text = stringResource(R.string.update_action),
                style = ManyakTheme.typography.labelLarge,
            )
            if (findingStoreLink) {
                ManyakProgressIndicator(
                    modifier =
                        Modifier
                            .size(ManyakTheme.sizes.iconSmall)
                            .semantics { contentDescription = findingLabel },
                    color = ManyakTheme.colors.textDisabled,
                )
            }
        }
    }
}

private fun openStore(
    context: Context,
    storeUrl: String,
) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, storeUrl.toUri()))
    } catch (_: ActivityNotFoundException) {
        showStoreUnavailable(context)
    }
}

private fun showStoreUnavailable(context: Context) {
    Toast.makeText(context, R.string.update_store_unavailable, Toast.LENGTH_SHORT).show()
}

@Preview(showBackground = true)
@Composable
private fun AppUpdateRequiredScreenPreview() {
    ManyakTheme {
        AppUpdateRequiredScreen(findingStoreLink = false, onUpdate = {})
    }
}
