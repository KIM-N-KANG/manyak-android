package app.manyak.session

import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryingCleanupTest {
    @Test
    fun `첫 시도에 성공하면 기다리지 않는다`() =
        runTest {
            var attempts = 0

            assertTrue(retryingCleanup { ++attempts == 1 })

            assertEquals(1, attempts)
            assertEquals(0L, currentTime)
        }

    @Test
    fun `실패하면 200ms 와 400ms 를 기다려 세 번째 시도까지 한다`() =
        runTest {
            var attempts = 0

            assertTrue(retryingCleanup { ++attempts == 3 })

            assertEquals(3, attempts)
            assertEquals(600L, currentTime)
        }

    /** 무한 재시도는 정리 중 화면에 사용자를 가둔다. 소진하면 마지막 시도 뒤 기다리지 않고 실패를 넘긴다. */
    @Test
    fun `세 번 모두 실패하면 더 기다리지 않고 실패를 돌려준다`() =
        runTest {
            var attempts = 0

            assertFalse(retryingCleanup { attempts++ < 0 })

            assertEquals(3, attempts)
            assertEquals(600L, currentTime)
        }
}
