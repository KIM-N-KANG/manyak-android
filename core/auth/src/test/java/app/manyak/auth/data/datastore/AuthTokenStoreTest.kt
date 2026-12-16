package app.manyak.auth.data.datastore

import app.manyak.auth.data.crypto.OpenResult
import app.manyak.auth.data.crypto.TokenCipher
import app.manyak.auth.data.session.TokenAnchors
import app.manyak.auth.data.session.TokenReadResult
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AuthTokenStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `Keystore 가 잠시 응답하지 못하면 손상이 아닌 일시 실패로 알리고 다시 열리면 그대로 쓴다`() =
        runTest {
            val cipher = FakeCipher()
            val store = store(temporaryFolder.newFile("auth_tokens.preferences_pb"), cipher)
            assertTrue(store.write(session("access-1")))

            cipher.next = OpenResult.Unavailable
            assertEquals(TokenReadResult.Unavailable, store.read())

            assertEquals(TokenReadResult.Available(session("access-1")), store.read())
        }

    @Test
    fun `열 수 없는 암호문은 손상으로 알린다`() =
        runTest {
            val cipher = FakeCipher()
            val store = store(temporaryFolder.newFile("auth_tokens.preferences_pb"), cipher)
            assertTrue(store.write(session("access-1")))

            cipher.next = OpenResult.Corrupt
            assertEquals(TokenReadResult.Corrupt, store.read())
        }

    @Test
    fun `손상된 토큰 파일은 저장된 세션 없음이 아닌 손상으로 읽히고 정리하면 비워진다`() =
        runTest {
            val file = temporaryFolder.newFile("auth_tokens.preferences_pb")
            file.writeBytes(CORRUPT_BYTES)
            val cipher = FakeCipher()
            val store = store(file, cipher)

            assertEquals(TokenReadResult.Corrupt, store.read())
            assertTrue(store.clear())
            assertEquals(TokenReadResult.Absent, store.read())
            assertEquals(1, cipher.destroyCount)

            assertTrue(store.write(session("access-2")))
            assertEquals(TokenReadResult.Available(session("access-2")), store.read())
        }

    @Test
    fun `같은 암호문은 한 번만 열고 회전과 로그아웃 뒤에는 옛 세션을 돌려주지 않는다`() =
        runTest {
            val cipher = FakeCipher()
            val store = store(temporaryFolder.newFile("auth_tokens.preferences_pb"), cipher)
            assertTrue(store.write(session("access-1")))

            repeat(3) { assertEquals(TokenReadResult.Available(session("access-1")), store.read()) }
            assertEquals(1, cipher.openCount)

            assertTrue(store.write(session("access-2")))
            assertEquals(TokenReadResult.Available(session("access-2")), store.read())

            assertTrue(store.clear())
            assertEquals(TokenReadResult.Absent, store.read())

            // 다른 계정이 로그인해 새 세션을 썼다.
            assertTrue(store.write(session("access-3")))
            assertEquals(TokenReadResult.Available(session("access-3")), store.read())
        }

    private fun TestScope.store(
        file: File,
        cipher: TokenCipher,
    ) = AuthTokenStore(
        createSessionDataStore(backgroundScope) { file },
        cipher,
        StandardTestDispatcher(testScheduler),
    )

    private fun session(access: String) =
        StoredSession(
            accessToken = access,
            refreshToken = "refresh-$access",
            anchors =
                TokenAnchors(
                    expiresInSeconds = 1_800,
                    elapsedRealtimeAnchorMillis = 100,
                    wallClockAnchorMillis = 1_000,
                    bootGeneration = null,
                ),
        )
}

/** 실제 암호화 대신 봉인마다 다른 문자열을 만든다. 실제 IV 처럼 같은 평문도 매번 다른 암호문이 된다. */
private class FakeCipher : TokenCipher {
    /** 다음 한 번의 열기 결과를 강제한다. */
    var next: OpenResult? = null
    var openCount = 0
        private set
    var destroyCount = 0
        private set
    private var sealCount = 0

    override fun seal(plain: ByteArray): String = "${sealCount++}:${plain.decodeToString()}"

    override fun open(sealed: String): OpenResult {
        openCount++
        next?.let {
            next = null
            return it
        }
        return OpenResult.Opened(sealed.substringAfter(':').encodeToByteArray())
    }

    override fun destroyKey() {
        destroyCount++
    }
}
