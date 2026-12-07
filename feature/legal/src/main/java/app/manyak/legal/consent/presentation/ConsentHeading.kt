package app.manyak.legal.consent.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.legal.R as LegalR

/** 기존 회원의 재동의는 신규 가입과 다른 제목과 설명으로 다시 묻는 동의임을 알린다. */
@Composable
internal fun ConsentHeading(isNewSignup: Boolean) {
    if (isNewSignup) {
        Text(
            text = stringResource(LegalR.string.consent_title),
            style = ManyakTheme.typography.titleLarge,
            color = ManyakTheme.colors.text,
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact)) {
        Text(
            text = stringResource(LegalR.string.consent_reconsent_title),
            style = ManyakTheme.typography.titleLarge,
            color = ManyakTheme.colors.text,
        )
        Text(
            text = stringResource(LegalR.string.consent_reconsent_description),
            style = ManyakTheme.typography.bodyLarge,
            color = ManyakTheme.colors.textSubtle,
        )
    }
}
