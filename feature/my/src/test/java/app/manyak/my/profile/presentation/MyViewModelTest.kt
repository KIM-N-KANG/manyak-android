package app.manyak.my.profile.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.auth.domain.AccountLinkRepository
import app.manyak.auth.domain.SessionRepository
import app.manyak.auth.entity.SessionState
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.settings.ThemePreferenceRepository
import app.manyak.common.domain.user.UserProfileRepository
import app.manyak.common.entity.auth.AuthProvider
import app.manyak.common.entity.settings.ThemeMode
import app.manyak.common.entity.user.AccountStatus
import app.manyak.common.entity.user.UserProfile
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MyViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** 만들자마자 읽지 않는다 — 탭에 살아남는 ViewModel 이라 갱신은 화면이 시작한다. */
    @Test
    fun `생성만으로는 프로필을 읽지 않는다`() =
        runTest {
            val fixture = fixture()

            advanceUntilIdle()

            assertEquals(0, fixture.profileRepository.refreshCount)
        }

    @Test
    fun `화면이 보일 때마다 프로필을 다시 읽는다`() =
        runTest {
            val fixture = fixture()

            fixture.viewModel.onIntent(MyIntent.Refresh)
            advanceUntilIdle()

            assertEquals(1, fixture.profileRepository.refreshCount)
        }

    /** 회전 같은 구성 변경이 같은 요청을 연달아 만든다. 방금 읽었으면 다시 읽지 않는다. */
    @Test
    fun `곧바로 이어진 갱신 요청은 건너뛴다`() =
        runTest {
            val fixture = fixture()

            fixture.viewModel.onIntent(MyIntent.Refresh)
            fixture.viewModel.onIntent(MyIntent.Refresh)
            advanceUntilIdle()

            assertEquals(1, fixture.profileRepository.refreshCount)
        }

    /** 갱신 응답을 기다리는 동안에도 테마 전환 같은 다음 입력은 바로 처리된다. */
    @Test
    fun `프로필을 다시 읽는 동안에도 테마 전환을 처리한다`() =
        runTest {
            val fixture = fixture()
            val gate = CompletableDeferred<Unit>()
            fixture.profileRepository.refreshGate = gate

            fixture.viewModel.onIntent(MyIntent.Refresh)
            fixture.viewModel.onIntent(MyIntent.CycleTheme)
            advanceUntilIdle()

            assertTrue(fixture.viewModel.uiState.value.isRefreshingProfile)
            assertEquals(listOf(ThemeMode.SYSTEM.next()), fixture.theme.savedModes)
            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(false, fixture.viewModel.uiState.value.isRefreshingProfile)
        }

    /** 재인증이 현재 제공자로 진행된다는 예고가 확인의 핵심이라 버튼만으로 시작하지 않는다. */
    @Test
    fun `연동 버튼은 확인 다이얼로그만 연다`() =
        runTest {
            val fixture = fixture()

            fixture.viewModel.onIntent(MyIntent.RequestAccountLink(AuthProvider.KAKAO))
            advanceUntilIdle()

            assertEquals(AuthProvider.KAKAO, fixture.viewModel.uiState.value.accountLinkTarget)
            assertEquals(emptyList<Pair<AuthProvider, AuthProvider>>(), fixture.accountLink.calls)
        }

    @Test
    fun `확인하면 이미 연동된 제공자로 재인증하고 대상을 연동한다`() =
        runTest {
            val fixture = fixture()

            confirmLink(fixture, AuthProvider.KAKAO)
            advanceUntilIdle()

            assertEquals(listOf(AuthProvider.GOOGLE to AuthProvider.KAKAO), fixture.accountLink.calls)
            assertNull(fixture.viewModel.uiState.value.accountLinkTarget)
        }

    /** 연동 결과의 정본은 프로필이다. 칩을 낙관적으로 더하지 않고 다시 읽는다. */
    @Test
    fun `연동에 성공하면 성공 안내와 함께 프로필을 다시 읽는다`() =
        runTest {
            val fixture = fixture()
            val effects = mutableListOf<MyEffect>()
            val collection = launch { fixture.viewModel.uiEffect.collect { effects += it } }

            confirmLink(fixture, AuthProvider.KAKAO)
            advanceUntilIdle()

            assertEquals(listOf(MyEffect.AccountLinked(AuthProvider.KAKAO)), effects)
            assertEquals(1, fixture.profileRepository.refreshCount)
            collection.cancel()
        }

    @Test
    fun `이미 연동된 계정은 토스트와 재조회로 끝난다`() =
        runTest {
            val fixture = fixture()
            fixture.accountLink.result = conflict("PROVIDER_ALREADY_LINKED")
            val effects = mutableListOf<MyEffect>()
            val collection = launch { fixture.viewModel.uiEffect.collect { effects += it } }

            confirmLink(fixture, AuthProvider.KAKAO)
            advanceUntilIdle()

            assertEquals(listOf(MyEffect.AccountAlreadyLinked), effects)
            assertEquals(1, fixture.profileRepository.refreshCount)
            collection.cancel()
        }

    /** 사라지는 토스트로는 "그럼 어떻게 하나"에 답할 수 없어 다이얼로그로 안내한다. */
    @Test
    fun `다른 마냑 계정에 연동된 계정은 다이얼로그로 안내한다`() =
        runTest {
            val fixture = fixture()
            fixture.accountLink.result = conflict("SOCIAL_ACCOUNT_LINKED_TO_OTHER_USER")
            val effects = mutableListOf<MyEffect>()
            val collection = launch { fixture.viewModel.uiEffect.collect { effects += it } }

            confirmLink(fixture, AuthProvider.KAKAO)
            advanceUntilIdle()

            assertTrue(fixture.viewModel.uiState.value.showsLinkedToOtherUserNotice)
            assertEquals(emptyList<MyEffect>(), effects)
            collection.cancel()
        }

    @Test
    fun `제공자 창을 스스로 닫으면 실패 안내를 띄우지 않는다`() =
        runTest {
            val fixture = fixture()
            fixture.accountLink.result = DomainResult.Failure(DomainError.ProviderCancelled)
            val effects = mutableListOf<MyEffect>()
            val collection = launch { fixture.viewModel.uiEffect.collect { effects += it } }

            confirmLink(fixture, AuthProvider.KAKAO)
            advanceUntilIdle()

            assertEquals(emptyList<MyEffect>(), effects)
            collection.cancel()
        }

    @Test
    fun `그 밖의 실패는 실패 안내를 낸다`() =
        runTest {
            val fixture = fixture()
            fixture.accountLink.result = DomainResult.Failure(DomainError.Network)
            val effects = mutableListOf<MyEffect>()
            val collection = launch { fixture.viewModel.uiEffect.collect { effects += it } }

            confirmLink(fixture, AuthProvider.KAKAO)
            advanceUntilIdle()

            assertEquals(listOf(MyEffect.AccountLinkFailed), effects)
            collection.cancel()
        }

    /** 빠른 연속 확인이 제공자 창을 두 번 열면 안 된다. */
    @Test
    fun `진행 중에는 연동을 다시 시작하지 않는다`() =
        runTest {
            val fixture = fixture()
            val gate = CompletableDeferred<Unit>()
            fixture.accountLink.gate = gate

            fixture.viewModel.onIntent(MyIntent.RequestAccountLink(AuthProvider.KAKAO))
            advanceUntilIdle()
            fixture.viewModel.onIntent(MyIntent.ConfirmAccountLink)
            fixture.viewModel.onIntent(MyIntent.ConfirmAccountLink)
            advanceUntilIdle()

            assertEquals(1, fixture.accountLink.calls.size)
            gate.complete(Unit)
            advanceUntilIdle()
        }

    private class Fixture(
        val profileRepository: FakeUserProfileRepository,
        val accountLink: FakeAccountLinkRepository,
        val theme: FakeThemePreferenceRepository,
        val viewModel: MyViewModel,
    )

    /** 사용자는 다이얼로그가 뜬 뒤에 확인을 누른다. 그 사이를 비우지 않으면 대상이 아직 상태에 없다. */
    private fun TestScope.confirmLink(
        fixture: Fixture,
        target: AuthProvider,
    ) {
        fixture.viewModel.onIntent(MyIntent.RequestAccountLink(target))
        advanceUntilIdle()
        fixture.viewModel.onIntent(MyIntent.ConfirmAccountLink)
    }

    private fun conflict(code: String): DomainResult<Unit> =
        DomainResult.Failure(DomainError.Server(status = 409, code = code, requestId = null))

    private fun fixture(): Fixture {
        val profileRepository = FakeUserProfileRepository()
        val accountLink = FakeAccountLinkRepository()
        val theme = FakeThemePreferenceRepository()
        return Fixture(
            profileRepository = profileRepository,
            accountLink = accountLink,
            theme = theme,
            viewModel =
                MyViewModel(
                    FakeSessionRepository(),
                    profileRepository,
                    theme,
                    accountLink,
                    NoOpAnalytics,
                ),
        )
    }
}

private class FakeAccountLinkRepository : AccountLinkRepository {
    val calls = mutableListOf<Pair<AuthProvider, AuthProvider>>()
    var result: DomainResult<Unit> = DomainResult.Success(Unit)

    /** 진행 중 재확인을 검증할 때만 채운다. 완료 전까지 연동이 끝나지 않는다. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun link(
        current: AuthProvider,
        target: AuthProvider,
    ): DomainResult<Unit> {
        calls += current to target
        gate?.await()
        return result
    }
}

private class FakeUserProfileRepository : UserProfileRepository {
    var refreshCount: Int = 0
        private set

    /** 응답 대기 중의 입력 처리를 검증할 때만 채운다. */
    var refreshGate: CompletableDeferred<Unit>? = null

    private val cached = MutableStateFlow<UserProfile?>(sampleProfile())

    override val profile: StateFlow<UserProfile?> = cached.asStateFlow()

    override suspend fun refresh(): DomainResult<UserProfile> {
        refreshCount++
        refreshGate?.await()
        val refreshed = sampleProfile()
        cached.value = refreshed
        return DomainResult.Success(refreshed)
    }
}

private class FakeSessionRepository : SessionRepository {
    override val sessionState: StateFlow<SessionState> = MutableStateFlow(SessionState.Member)

    override val signInInProgress: StateFlow<AuthProvider?> = MutableStateFlow(null)

    override suspend fun signIn(provider: AuthProvider) = error("로그인은 이 테스트의 대상이 아니다")

    override suspend fun signOut() = Unit

    override suspend fun withdraw() = error("탈퇴는 이 테스트의 대상이 아니다")

    override suspend fun acknowledgeSessionEndNotice() = Unit
}

private class FakeThemePreferenceRepository : ThemePreferenceRepository {
    val savedModes = mutableListOf<ThemeMode>()

    override val themeMode: Flow<ThemeMode> = MutableStateFlow(ThemeMode.SYSTEM)

    override suspend fun setThemeMode(mode: ThemeMode) {
        savedModes += mode
    }
}

private fun sampleProfile(): UserProfile =
    UserProfile(
        id = "user-1",
        nickname = "낭만적인 표류자",
        profileImageUrl = null,
        profileThumbnailBase64 = null,
        status = AccountStatus.ACTIVE,
        creditBalance = 1_630,
        attendedToday = false,
        linkedProviders = listOf(AuthProvider.GOOGLE),
    )
