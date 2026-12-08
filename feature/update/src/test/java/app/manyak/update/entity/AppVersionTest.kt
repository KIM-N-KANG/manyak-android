package app.manyak.update.entity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionTest {
    @Test
    fun `빠진 자리는 0이고 앞뒤 공백은 무시한다`() {
        assertEquals(AppVersion(1, 2, 0), AppVersion.parse("1.2"))
        assertEquals(AppVersion(1, 0, 0), AppVersion.parse(" 1 "))
        assertEquals(AppVersion(1, 11, 0), AppVersion.parse("1.11.0"))
    }

    @Test
    fun `접미사, 네 자리, 숫자가 아닌 문자, 열 자리 숫자는 형식이 아니다`() {
        listOf("1.2.0-debug", "1.2.3.4", "v1.2", "1..2", "", "1.2.", "1234567890", "１.２").forEach {
            assertNull(it, AppVersion.parse(it))
        }
    }

    @Test
    fun `앞자리부터 숫자로 비교한다`() {
        assertTrue(AppVersion.parse("1.11.0")!! > AppVersion.parse("1.2.0")!!)
        assertTrue(AppVersion.parse("2")!! > AppVersion.parse("1.99.99")!!)
        assertEquals(0, AppVersion.parse("1.2")!!.compareTo(AppVersion.parse("1.2.0")!!))
    }

    @Test
    fun `최소 버전보다 낮으면 필수, 권장 버전보다 낮으면 권장이다`() {
        val policy = AppVersionPolicy(AppVersion(1, 11, 0), AppVersion(1, 12, 0), STORE_URL)

        assertEquals(AppUpdateRequirement.REQUIRED, policy.requirementFor(AppVersion(1, 10, 9)))
        assertEquals(AppUpdateRequirement.RECOMMENDED, policy.requirementFor(AppVersion(1, 11, 0)))
        assertEquals(AppUpdateRequirement.NONE, policy.requirementFor(AppVersion(1, 12, 0)))
        assertEquals(
            AppUpdateRequirement.NONE,
            AppVersionPolicy(null, null, null).requirementFor(AppVersion(0, 0, 1)),
        )
    }

    @Test
    fun `링크가 없으면 권장은 띄우지 않고 필수는 띄운다`() {
        val policy = AppVersionPolicy(AppVersion(1, 11, 0), AppVersion(1, 12, 0), storeUrl = null)

        assertEquals(AppUpdateRequirement.REQUIRED, policy.requirementFor(AppVersion(1, 10, 9)))
        assertEquals(AppUpdateRequirement.NONE, policy.requirementFor(AppVersion(1, 11, 0)))
    }

    @Test
    fun `표기는 세 자리로 맞춘다`() {
        assertEquals("1.12.0", AppVersion.parse(" 1.12 ").toString())
    }

    private companion object {
        const val STORE_URL = "https://play.google.com/store/apps/details?id=app.manyak"
    }
}
