package app.manyak.designsystem.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.manyak.designsystem.theme.ManyakTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** 주 버튼이 상태마다 탭을 받는지, 진행 중에 채움 색을 유지하는지 본다. */
class ManyakPrimaryButtonTest {
    @get:Rule
    val compose = createComposeRule()

    private var clicks = 0
    private var brand = Color.Unspecified
    private var disabled = Color.Unspecified

    private fun show(
        enabled: Boolean,
        loading: Boolean,
    ) {
        compose.setContent {
            ManyakTheme(darkTheme = false) {
                brand = ManyakTheme.colors.brand
                disabled = ManyakTheme.colors.backgroundDisabled
                ManyakPrimaryButton(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = ManyakTheme.sizes.control)
                            .testTag(TAG),
                    label = LABEL,
                    onClick = { clicks++ },
                    enabled = enabled,
                    loading = loading,
                )
            }
        }
    }

    /** 가운데는 라벨이나 스피너가 덮으므로 왼쪽 여백 자리의 채움 색을 읽는다. */
    private fun fillColor(): Color {
        val pixels = compose.onNodeWithTag(TAG).captureToImage().toPixelMap()
        return pixels[pixels.width / 10, pixels.height / 2]
    }

    @Test
    fun enabledButtonReceivesClick() {
        show(enabled = true, loading = false)
        compose.onNodeWithTag(TAG).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, clicks) }
        assertEquals(brand, fillColor())
    }

    @Test
    fun disabledButtonIgnoresClickAndUsesDisabledFill() {
        show(enabled = false, loading = false)
        compose.onNodeWithTag(TAG).assertIsNotEnabled().performClick()
        compose.runOnIdle { assertEquals(0, clicks) }
        assertEquals(disabled, fillColor())
    }

    @Test
    fun loadingButtonIgnoresClickAndKeepsBrandFill() {
        show(enabled = false, loading = true)
        compose.onNodeWithTag(TAG).assertIsNotEnabled().performClick()
        compose.runOnIdle { assertEquals(0, clicks) }
        // 라벨은 보이지 않아도 자리를 지켜 보조 기술이 여전히 읽는다.
        compose.onNodeWithText(LABEL).assertExists()
        assertEquals(brand, fillColor())
    }

    @Test
    fun loadingLocksEvenWhenEnabled() {
        show(enabled = true, loading = true)
        compose.onNodeWithTag(TAG).assertIsNotEnabled().performClick()
        compose.runOnIdle { assertEquals(0, clicks) }
    }

    private companion object {
        const val TAG = "primary"
        const val LABEL = "확인"
    }
}
