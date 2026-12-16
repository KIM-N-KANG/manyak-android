package app.manyak.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.manyak.analytics.domain.AnalyticsIdentity
import app.manyak.auth.data.api.AuthApi
import app.manyak.auth.data.api.dto.LogoutRequestDto
import app.manyak.auth.data.api.dto.RefreshTokenRequestDto
import app.manyak.auth.data.api.dto.SignupConsentRequestDto
import app.manyak.auth.data.api.dto.SocialLoginRequestDto
import app.manyak.auth.data.datastore.StoredSession
import app.manyak.auth.data.datastore.TerminationJournal
import app.manyak.auth.data.datastore.TerminationJournalStore
import app.manyak.auth.data.datastore.TerminationStep
import app.manyak.auth.data.provider.ProviderCleanupResult
import app.manyak.auth.data.provider.SocialIdTokenProvider
import app.manyak.auth.data.session.SessionStateHolder
import app.manyak.auth.data.session.TokenAnchors
import app.manyak.auth.data.session.TokenReadResult
import app.manyak.auth.data.session.TokenStorage
import app.manyak.auth.domain.SessionGate
import app.manyak.auth.entity.SessionState
import app.manyak.common.data.datastore.DeviceIdStore
import app.manyak.common.domain.session.UserScopedStore
import app.manyak.common.entity.auth.AuthProvider
import app.manyak.common.entity.session.SessionEndNotice
import app.manyak.notification.domain.PushTokenRegistrar
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.io.IOException

class SessionTerminationCoordinatorTest {
    @Test
    fun `사용자 로그아웃은 쓰기를 닫기 전에 푸시 토큰을 지우고 닫은 뒤에만 사용자 데이터를 지운다`() =
        runTest {
            val session = SessionFixture(this)

            session.coordinator.terminate(SessionEndNotice.USER_REQUESTED)

            assertEquals(listOf(PushDeletion(barrierUp = false, tokenReadable = true)), session.pushDeletions)
            assertEquals(listOf(REFRESH_TOKEN), session.serverLogouts)
            session.assertEverythingCleared()
            assertEquals(SessionState.SignedOut(SessionEndNotice.USER_REQUESTED), session.state)
            assertFalse(session.gate.isTerminating)
        }

    @Test
    fun `서버가 끝낸 세션은 푸시 토큰 삭제를 시도하지 않고 같은 정리를 한다`() =
        runTest {
            val session = SessionFixture(this)

            session.coordinator.terminate(SessionEndNotice.REAUTHENTICATION_REQUIRED)

            assertEquals(emptyList<PushDeletion>(), session.pushDeletions)
            assertEquals(listOf(REFRESH_TOKEN), session.serverLogouts)
            session.assertEverythingCleared()
            assertEquals(SessionState.SignedOut(SessionEndNotice.REAUTHENTICATION_REQUIRED), session.state)
        }

    /** 회전한 토큰을 저장하지 못하면 구 토큰은 이미 폐기됐으므로 새 토큰으로 서버 세션을 닫는다. */
    @Test
    fun `데이터 계층의 종료 신호는 넘겨받은 토큰으로 서버 로그아웃을 시도한다`() =
        runTest {
            val session = SessionFixture(this)

            session.coordinator.onSessionInvalidated(SessionEndNotice.TOKEN_PERSISTENCE_FAILED, "refresh-rotated")
            advanceUntilIdle()

            assertEquals(listOf("refresh-rotated"), session.serverLogouts)
            assertEquals(emptyList<PushDeletion>(), session.pushDeletions)
            session.assertEverythingCleared()
            assertEquals(SessionState.SignedOut(SessionEndNotice.TOKEN_PERSISTENCE_FAILED), session.state)
        }

    @Test
    fun `서버에 닿지 않아도 로컬 정리는 끝난다`() =
        runTest {
            val session = SessionFixture(this)
            session.serverUnreachable = true

            session.coordinator.terminate(SessionEndNotice.USER_REQUESTED)

            session.assertEverythingCleared()
            assertEquals(SessionState.SignedOut(SessionEndNotice.USER_REQUESTED), session.state)
        }

    /** 로그아웃 중 401 이 겹쳐도 두 번째 정리가 첫 정리 뒤에 새 식별자를 또 만들거나 안내를 바꾸면 안 된다. */
    @Test
    fun `진행 중인 종료에 겹친 신호는 같은 정리에 합류한다`() =
        runTest {
            val session = SessionFixture(this)
            val logoutGate = CompletableDeferred<Unit>()
            session.serverLogoutGate = logoutGate

            val first = launch { session.coordinator.terminate(SessionEndNotice.USER_REQUESTED) }
            runCurrent()
            val second = launch { session.coordinator.terminate(SessionEndNotice.REAUTHENTICATION_REQUIRED) }
            runCurrent()
            logoutGate.complete(Unit)
            joinAll(first, second)

            assertEquals(listOf(REFRESH_TOKEN), session.serverLogouts)
            assertEquals(1, session.rotatedDeviceIds.size)
            assertEquals(SessionState.SignedOut(SessionEndNotice.USER_REQUESTED), session.state)
            session.assertEverythingCleared()
        }

    @Test
    fun `중간 단계가 실패하면 장벽을 유지하고 다음 실행이 남은 단계부터 잇는다`() =
        runTest {
            val session = SessionFixture(this)
            session.profileStore.failing = true

            session.coordinator.terminate(SessionEndNotice.USER_REQUESTED)

            assertEquals(SessionState.CleanupFailed(SessionEndNotice.USER_REQUESTED), session.state)
            assertTrue(session.gate.isTerminating)
            assertTrue(session.profileStore.hasData)
            // 한 저장소의 실패가 나머지 저장소의 정리를 막지 않는다.
            assertFalse(session.chatStore.hasData)
            assertEquals(DEVICE_ID_BEFORE, session.deviceId())
            val pinnedDeviceId = checkNotNull(session.journal()).newDeviceId

            session.restart()
            session.profileStore.failing = false
            assertTrue(session.coordinator.resumeIfNeeded())

            assertEquals(SessionState.SignedOut(SessionEndNotice.USER_REQUESTED), session.state)
            session.assertEverythingCleared()
            assertEquals(pinnedDeviceId, session.deviceId())
            assertEquals(listOf(pinnedDeviceId), session.rotatedDeviceIds)
            // 재개는 이미 지난 단계와 장벽 앞 단계를 반복하지 않는다.
            assertEquals(listOf(REFRESH_TOKEN), session.serverLogouts)
            assertEquals(1, session.pushDeletions.size)
            assertFalse(session.gate.isTerminating)
        }

    @Test
    fun `서버 로그아웃을 기록하기 전에 멈췄다면 재개가 남은 토큰으로 다시 시도한다`() =
        runTest {
            val session = SessionFixture(this)
            session.writeJournal(TerminationStep.STARTED, SessionEndNotice.ACCOUNT_SUSPENDED)

            assertTrue(session.coordinator.resumeIfNeeded())

            assertEquals(listOf(REFRESH_TOKEN), session.serverLogouts)
            assertEquals(emptyList<PushDeletion>(), session.pushDeletions)
            session.assertEverythingCleared()
            assertEquals(SessionState.SignedOut(SessionEndNotice.ACCOUNT_SUSPENDED), session.state)
        }

    @Test
    fun `정리하지 못한 제공자만 남겨 재개가 이미 정리한 제공자를 다시 열지 않는다`() =
        runTest {
            val session = SessionFixture(this)
            session.kakao.result = ProviderCleanupResult.RETRY_REQUIRED

            session.coordinator.terminate(SessionEndNotice.USER_REQUESTED)

            assertEquals(SessionState.CleanupFailed(SessionEndNotice.USER_REQUESTED), session.state)
            assertFalse(session.google.hasState)
            assertTrue(session.kakao.hasState)
            val googleCleanups = session.google.cleanups

            session.restart()
            session.kakao.result = ProviderCleanupResult.CLEARED
            session.coordinator.resumeIfNeeded()

            assertEquals(googleCleanups, session.google.cleanups)
            session.assertEverythingCleared()
            assertEquals(SessionState.SignedOut(SessionEndNotice.USER_REQUESTED), session.state)
        }

    @Test
    fun `저널을 남기지 못하면 아무것도 지우지 않고 쓸 수 있던 세션으로 되돌린다`() =
        runTest {
            val session = SessionFixture(this)
            session.journalData.failWhen = { true }

            session.coordinator.terminate(SessionEndNotice.USER_REQUESTED)

            assertEquals(SessionState.Member, session.state)
            assertFalse(session.gate.isTerminating)
            assertNotNull(session.storedSession)
            assertTrue(session.profileStore.hasData && session.chatStore.hasData)
            assertEquals(DEVICE_ID_BEFORE, session.deviceId())
        }

    /** 저널도 되돌릴 세션도 없이 막힌 경우에도 다시 시도가 닿아야 재시도 화면에 갇히지 않는다. */
    @Test
    fun `저널도 세션도 없이 막히면 다시 시도가 처음부터 정리한다`() =
        runTest {
            val session = SessionFixture(this)
            session.storedSession = null
            session.journalData.failWhen = { true }

            session.coordinator.terminate(SessionEndNotice.ACCOUNT_SUSPENDED)

            assertEquals(SessionState.CleanupFailed(SessionEndNotice.ACCOUNT_SUSPENDED), session.state)
            assertTrue(session.profileStore.hasData)

            session.journalData.failWhen = { false }
            session.coordinator.retryCleanup()

            assertTrue(session.state is SessionState.SignedOut)
            session.assertEverythingCleared()
            assertFalse(session.gate.isTerminating)
        }

    /** 저널이 남은 채 로그인을 허용하면 다음 실행의 재개가 새 사용자의 데이터를 지운다. */
    @Test
    fun `저널을 지우지 못하면 정리가 끝났다고 공개하지 않는다`() =
        runTest {
            val session = SessionFixture(this)
            session.journalData.failWhen = { it.asMap().isEmpty() }

            session.coordinator.terminate(SessionEndNotice.USER_REQUESTED)

            assertEquals(SessionState.CleanupFailed(SessionEndNotice.USER_REQUESTED), session.state)
            assertTrue(session.gate.isTerminating)
            assertNotNull(session.journal())

            session.journalData.failWhen = { false }
            session.coordinator.retryCleanup()

            assertEquals(SessionState.SignedOut(SessionEndNotice.USER_REQUESTED), session.state)
            assertNull(session.journal())
            assertFalse(session.gate.isTerminating)
        }
}

internal const val REFRESH_TOKEN = "refresh-before"
internal const val DEVICE_ID_BEFORE = "device-before"

internal data class PushDeletion(
    val barrierUp: Boolean,
    val tokenReadable: Boolean,
)

/**
 * 실제 조정자, 정리 단계, 관문, 저널, 기기 ID 저장소를 조립하고 바깥 경계만 가짜로 둔다.
 *
 * [restart] 는 프로세스 재시작을 흉내 낸다. 디스크에 있는 저널, 토큰, 저장소 데이터는 남고 메모리의
 * 관문과 공개 상태는 새로 만든다.
 */
internal class SessionFixture(
    private val scope: TestScope,
) {
    private val dispatcher = StandardTestDispatcher(scope.testScheduler)
    val journalData = MemoryDataStore()
    private val journalStore = TerminationJournalStore(journalData, dispatcher)
    private val deviceIdStore = DeviceIdStore(MemoryDataStore(), dispatcher)

    var storedSession: StoredSession? = StoredSession("access", REFRESH_TOKEN, TokenAnchors(3_600, 0, 0, null))
    var serverLogoutGate: CompletableDeferred<Unit>? = null
    var serverUnreachable = false
    val serverLogouts = mutableListOf<String>()
    val pushDeletions = mutableListOf<PushDeletion>()
    val rotatedDeviceIds = mutableListOf<String>()

    /** 쓰기가 닫히지 않은 상태에서 일어난 삭제. 비어 있어야 한다. */
    val deletionsWithWritesOpen = mutableListOf<String>()

    val profileStore = FakeUserScopedStore("profile")
    val chatStore = FakeUserScopedStore("chat")
    val google = FakeProvider(AuthProvider.GOOGLE)
    val kakao = FakeProvider(AuthProvider.KAKAO)

    var gate = SessionGate()
        private set
    var stateHolder = SessionStateHolder()
        private set
    var coordinator = newCoordinator()
        private set

    val state: SessionState get() = stateHolder.sessionState.value

    init {
        scope.launch { deviceIdStore.replaceWith(DEVICE_ID_BEFORE) }
        scope.runCurrent()
        stateHolder.publishMember()
    }

    fun restart() {
        gate = SessionGate()
        stateHolder = SessionStateHolder()
        coordinator = newCoordinator()
    }

    fun newCoordinator() =
        SessionTerminationCoordinator(
            SessionCleanupSteps(
                FakeAuthApi(),
                FakeTokenStorage(),
                setOf(profileStore, chatStore),
                mapOf(AuthProvider.GOOGLE to google, AuthProvider.KAKAO to kakao),
                deviceIdStore,
                RecordingIdentity(),
            ),
            journalStore,
            stateHolder,
            gate,
            FakePushTokenRegistrar(),
            scope,
        )

    suspend fun journal(): TerminationJournal? = journalStore.read()

    suspend fun deviceId(): String? = deviceIdStore.requireDeviceId()

    suspend fun writeJournal(
        step: TerminationStep,
        notice: SessionEndNotice,
    ) {
        journalStore.write(TerminationJournal(step, "device-pinned", listOf("google", "kakao"), notice.name))
    }

    suspend fun assertEverythingCleared() {
        assertEquals(emptyList<String>(), deletionsWithWritesOpen)
        assertNull(storedSession)
        assertFalse(profileStore.hasData)
        assertFalse(chatStore.hasData)
        assertFalse(google.hasState)
        assertFalse(kakao.hasState)
        assertNotEquals(DEVICE_ID_BEFORE, deviceId())
        assertEquals(rotatedDeviceIds.lastOrNull(), deviceId())
        assertNull(journal())
    }

    private fun recordDeletion(name: String) {
        if (!gate.isTerminating || state != SessionState.Undetermined) deletionsWithWritesOpen += name
    }

    inner class FakeUserScopedStore(
        override val storeName: String,
    ) : UserScopedStore {
        var hasData = true
        var failing = false

        override suspend fun clearUserData(): Boolean {
            recordDeletion(storeName)
            if (failing) return false
            hasData = false
            return true
        }
    }

    inner class FakeProvider(
        override val provider: AuthProvider,
    ) : SocialIdTokenProvider {
        var hasState = true
        var result = ProviderCleanupResult.CLEARED
        var cleanups = 0
            private set

        override suspend fun requestIdToken() = error("정리 테스트는 로그인을 열지 않는다")

        override suspend fun requestFreshIdToken() = error("정리 테스트는 로그인을 열지 않는다")

        override suspend fun clearLocalState(): ProviderCleanupResult {
            cleanups++
            recordDeletion(provider.wireName)
            if (result == ProviderCleanupResult.CLEARED) hasState = false
            return result
        }
    }

    private inner class FakeTokenStorage : TokenStorage {
        override suspend fun read(): TokenReadResult =
            storedSession?.let(TokenReadResult::Available) ?: TokenReadResult.Absent

        override suspend fun write(session: StoredSession): Boolean {
            storedSession = session
            return true
        }

        override suspend fun clear(): Boolean {
            recordDeletion("tokens")
            storedSession = null
            return true
        }
    }

    private inner class FakeAuthApi : AuthApi {
        override suspend fun startSocial(
            provider: String,
            request: SocialLoginRequestDto,
        ) = error("정리 테스트는 로그인을 열지 않는다")

        override suspend fun completeSocial(
            consentToken: String,
            request: SignupConsentRequestDto,
        ) = error("정리 테스트는 가입을 열지 않는다")

        override suspend fun refresh(request: RefreshTokenRequestDto) = error("장벽 뒤에는 재발급하지 않는다")

        override suspend fun logout(request: LogoutRequestDto): Response<Unit> {
            serverLogouts += request.refreshToken
            serverLogoutGate?.await()
            if (serverUnreachable) throw IOException("연결 실패")
            return Response.success(Unit)
        }
    }

    private inner class FakePushTokenRegistrar : PushTokenRegistrar {
        override fun start() = Unit

        override fun onTokenRefreshed() = Unit

        override suspend fun closeAndDeleteToken() {
            pushDeletions += PushDeletion(barrierUp = gate.isTerminating, tokenReadable = storedSession != null)
        }
    }

    private inner class RecordingIdentity : AnalyticsIdentity {
        override fun setDeviceId(deviceId: String) {
            rotatedDeviceIds += deviceId
        }

        override fun setUser(userId: String) = Unit

        override fun clearUser() = Unit

        override fun setUserPropertiesOnce(properties: Map<String, String>) = Unit

        override fun currentSessionId(): Long? = null
    }
}

/** 디스크 대신 메모리에 둔다. [failWhen] 이 참이면 그 쓰기를 디스크 오류처럼 거절한다. */
internal class MemoryDataStore : DataStore<Preferences> {
    var failWhen: (Preferences) -> Boolean = { false }
    override val data = MutableStateFlow(emptyPreferences())

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        val next = transform(data.value)
        if (failWhen(next)) throw IOException("쓰기 실패")
        data.value = next
        return next
    }
}
