package app.manyak.auth.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.manyak.auth.data.api.AccountApi
import app.manyak.auth.data.api.AuthApi
import app.manyak.auth.data.api.dto.LogoutRequestDto
import app.manyak.auth.data.api.dto.RefreshTokenRequestDto
import app.manyak.auth.data.api.dto.SignupConsentRequestDto
import app.manyak.auth.data.api.dto.SocialAuthResponseDto
import app.manyak.auth.data.api.dto.SocialLoginRequestDto
import app.manyak.auth.data.api.dto.TokenResponseDto
import app.manyak.auth.data.datastore.CORRUPT_BYTES
import app.manyak.auth.data.datastore.StoredSession
import app.manyak.auth.data.datastore.TerminationJournalStore
import app.manyak.auth.data.datastore.createSessionDataStore
import app.manyak.auth.data.session.ClockSnapshot
import app.manyak.auth.data.session.ProcessAnchorState
import app.manyak.auth.data.session.SessionClock
import app.manyak.auth.data.session.SessionStateHolder
import app.manyak.auth.data.session.SessionTokenManager
import app.manyak.auth.data.session.TokenAnchors
import app.manyak.auth.data.session.TokenReadResult
import app.manyak.auth.data.session.TokenStorage
import app.manyak.auth.domain.SessionEndSignal
import app.manyak.auth.domain.SessionGate
import app.manyak.auth.entity.SessionRestoreResult
import app.manyak.auth.entity.SessionState
import app.manyak.common.entity.session.SessionEndNotice
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response
import java.io.IOException

class SessionRestoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `정리 저널이 손상됐으면 토큰이 없어도 비회원으로 시작하지 않고 정리로 넘긴다`() =
        runTest {
            val file = temporaryFolder.newFile("session_journal.preferences_pb")
            file.writeBytes(CORRUPT_BYTES)
            val fixture = RestoreFixture(this, createSessionDataStore(backgroundScope) { file }, stored = null)

            assertEquals(SessionRestoreResult.CLEANUP_REQUIRED, fixture.repository.restore())
            assertEquals(SessionState.Undetermined, fixture.state.sessionState.value)
        }

    @Test
    fun `정리 저널을 잠시 읽지 못해도 다시 읽혀 저널이 없으면 회원으로 복원한다`() =
        runTest {
            val fixture = RestoreFixture(this, FlakyDataStore(failuresBeforeSuccess = 1), stored = session)

            assertEquals(SessionRestoreResult.MEMBER, fixture.repository.restore())
            assertEquals(SessionState.Member, fixture.state.sessionState.value)
        }

    @Test
    fun `정리 저널을 끝내 읽지 못하면 정리로 넘긴다`() =
        runTest {
            val fixture = RestoreFixture(this, FlakyDataStore(failuresBeforeSuccess = Int.MAX_VALUE), stored = session)

            assertEquals(SessionRestoreResult.CLEANUP_REQUIRED, fixture.repository.restore())
        }

    private val session =
        StoredSession(
            accessToken = "access",
            refreshToken = "refresh",
            anchors =
                TokenAnchors(
                    expiresInSeconds = 1_800,
                    elapsedRealtimeAnchorMillis = 100,
                    wallClockAnchorMillis = 1_000,
                    bootGeneration = 1,
                ),
        )
}

private class RestoreFixture(
    scope: TestScope,
    journalDataStore: DataStore<Preferences>,
    stored: StoredSession?,
) {
    val state = SessionStateHolder()
    private val gate = SessionGate()
    private val storage = FixedTokenStorage(stored)
    private val signal: Lazy<SessionEndSignal> =
        Lazy {
            object : SessionEndSignal {
                override fun onSessionInvalidated(
                    notice: SessionEndNotice,
                    serverLogoutToken: String?,
                ) = Unit
            }
        }
    private val clock =
        object : SessionClock {
            override fun now(): ClockSnapshot = ClockSnapshot(100, 1_000, 1)
        }
    private val backgroundScope: CoroutineScope = scope.backgroundScope

    val repository =
        SessionRepositoryImpl(
            authApi = UnusedAuthApi,
            userApi =
                object : AccountApi {
                    override suspend fun withdraw(): Response<Unit> = error("not used")
                },
            tokenManager =
                SessionTokenManager(UnusedAuthApi, storage, clock, ProcessAnchorState(), gate, backgroundScope, signal),
            tokenStorage = storage,
            journalStore = TerminationJournalStore(journalDataStore, StandardTestDispatcher(scope.testScheduler)),
            providers = emptyMap(),
            stateHolder = state,
            gate = gate,
            sessionEndSignal = signal,
            signupOnboarding = emptySet(),
        )
}

private class FixedTokenStorage(
    private val stored: StoredSession?,
) : TokenStorage {
    override suspend fun read(): TokenReadResult = stored?.let(TokenReadResult::Available) ?: TokenReadResult.Absent

    override suspend fun write(session: StoredSession): Boolean = error("not used")

    override suspend fun clear(): Boolean = error("not used")
}

/** 처음 몇 번은 파일 읽기가 실패하고, 그 뒤로는 저널이 없는 파일로 읽힌다. */
private class FlakyDataStore(
    private var failuresBeforeSuccess: Int,
) : DataStore<Preferences> {
    override val data: Flow<Preferences> =
        flow {
            if (failuresBeforeSuccess > 0) {
                failuresBeforeSuccess -= 1
                throw IOException("read failed")
            }
            emit(emptyPreferences())
        }

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = error("not used")
}

private object UnusedAuthApi : AuthApi {
    override suspend fun startSocial(
        provider: String,
        request: SocialLoginRequestDto,
    ): Response<SocialAuthResponseDto> = error("not used")

    override suspend fun completeSocial(
        consentToken: String,
        request: SignupConsentRequestDto,
    ): Response<TokenResponseDto> = error("not used")

    override suspend fun refresh(request: RefreshTokenRequestDto): Response<TokenResponseDto> = error("not used")

    override suspend fun logout(request: LogoutRequestDto): Response<Unit> = error("not used")
}
