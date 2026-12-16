package app.manyak.designsystem.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ManyakColorsTest {
    @Test
    fun `글자 시머 띠는 테마마다 앱 테마 설정과 시스템 설정이 같던 때의 색을 유지한다`() {
        assertEquals(ManyakLightColors.textSubtlest.copy(alpha = 0.2f), ManyakLightColors.textSubtlestShimmer)
        assertEquals(ManyakDarkColors.text, ManyakDarkColors.textSubtlestShimmer)
    }

    @Test
    fun `떠 있는 판 위 보조 채움은 두 테마 모두 판과 구분된다`() {
        listOf(ManyakLightColors, ManyakDarkColors).forEach { colors ->
            assertNotEquals(colors.surfaceRaised, colors.backgroundNeutralRaised)
        }
    }
}
