package app.manyak.my.invite.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.user.UserProfileRepository
import app.manyak.common.entity.user.UserProfile
import app.manyak.my.invite.domain.InviteRepository
import app.manyak.my.invite.domain.InviteShareLinkProvider
import app.manyak.my.invite.entity.Invite
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import app.manyak.my.R as MyR

@OptIn(ExperimentalCoroutinesApi::class)
class InviteViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** 입력창은 조회 중에도 열려 있다. 입력이 조회 응답 뒤로 밀리면 화면 값이 옛 값에 머문다. */
    @Test
    fun `내 코드를 읽는 동안 입력한 받은 코드가 바로 반영된다`() =
        runTest {
            val invites = FakeInviteRepository()
            val loadGate = CompletableDeferred<Unit>()
            invites.loadGate = loadGate
            val viewModel = viewModel(invites)
            advanceUntilIdle()

            viewModel.onIntent(InviteIntent.CodeChanged("ABCD1234"))
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.isLoading)
            assertEquals("ABCD1234", viewModel.uiState.value.code)
            loadGate.complete(Unit)
            advanceUntilIdle()
            assertEquals("MYCODE12", viewModel.uiState.value.inviteCode)
            assertEquals("ABCD1234", viewModel.uiState.value.code)
        }

    @Test
    fun `다시 시도하는 동안 입력한 받은 코드가 바로 반영된다`() =
        runTest {
            val invites = FakeInviteRepository(loadResult = DomainResult.Failure(DomainError.Network))
            val viewModel = viewModel(invites)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.isCodeUnavailable)
            val retryGate = CompletableDeferred<Unit>()
            invites.loadGate = retryGate

            viewModel.onIntent(InviteIntent.Retry)
            viewModel.onIntent(InviteIntent.CodeChanged("ABCD1234"))
            advanceUntilIdle()

            assertEquals("ABCD1234", viewModel.uiState.value.code)
            retryGate.complete(Unit)
            advanceUntilIdle()
        }

    /** 조회 중 다시 시도가 겹쳐도 요청은 하나다. 늦게 온 응답이 새 결과를 덮지 않는다. */
    @Test
    fun `조회 중에 다시 시도해도 새 요청을 보내지 않는다`() =
        runTest {
            val invites = FakeInviteRepository()
            val loadGate = CompletableDeferred<Unit>()
            invites.loadGate = loadGate
            val viewModel = viewModel(invites)
            advanceUntilIdle()

            viewModel.onIntent(InviteIntent.Retry)
            advanceUntilIdle()
            loadGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, invites.loadCount)
            assertFalse(viewModel.uiState.value.isLoading)
        }

    /** 등록이 끝나면 입력창이 다시 열린다. 잔액을 다시 읽는 동안 다음 코드 입력이 밀리면 안 된다. */
    @Test
    fun `등록 뒤 잔액을 다시 읽는 동안에도 입력과 다음 등록을 받는다`() =
        runTest {
            val invites = FakeInviteRepository()
            val profile = FakeProfileRepository()
            val refreshGate = CompletableDeferred<Unit>()
            profile.refreshGate = refreshGate
            val viewModel = viewModel(invites, profile)
            advanceUntilIdle()
            viewModel.onIntent(InviteIntent.CodeChanged("ABCD1234"))
            advanceUntilIdle()
            viewModel.onIntent(InviteIntent.Redeem)
            advanceUntilIdle()

            viewModel.onIntent(InviteIntent.CodeChanged("EFGH5678"))
            advanceUntilIdle()
            assertEquals("EFGH5678", viewModel.uiState.value.code)
            viewModel.onIntent(InviteIntent.Redeem)
            advanceUntilIdle()

            assertEquals(listOf("ABCD1234", "EFGH5678"), invites.redeemedCodes)
            refreshGate.complete(Unit)
            advanceUntilIdle()
        }

    /** 버튼이 잠기기 전에 두 번 눌러도 한 번만 등록하고, 비워진 값으로 빈 코드 오류를 내지 않는다. */
    @Test
    fun `등록을 연달아 눌러도 한 번만 보낸다`() =
        runTest {
            val invites = FakeInviteRepository()
            val redeemGate = CompletableDeferred<Unit>()
            invites.redeemGate = redeemGate
            val viewModel = viewModel(invites)
            advanceUntilIdle()
            viewModel.onIntent(InviteIntent.CodeChanged("ABCD1234"))
            advanceUntilIdle()

            viewModel.onIntent(InviteIntent.Redeem)
            viewModel.onIntent(InviteIntent.Redeem)
            advanceUntilIdle()
            redeemGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf("ABCD1234"), invites.redeemedCodes)
            assertNull(viewModel.uiState.value.errorRes)
            assertFalse(viewModel.uiState.value.isSubmitting)
        }

    /** 잔액의 정본은 프로필이라 지급액을 더하지 않고 다시 읽는다. */
    @Test
    fun `등록에 성공하면 입력을 비우고 잔액을 다시 읽는다`() =
        runTest {
            val profile = FakeProfileRepository()
            val viewModel = viewModel(FakeInviteRepository(), profile)
            advanceUntilIdle()
            viewModel.onIntent(InviteIntent.CodeChanged("ABCD1234"))
            advanceUntilIdle()

            viewModel.onIntent(InviteIntent.Redeem)
            advanceUntilIdle()

            assertEquals("", viewModel.uiState.value.code)
            assertNull(viewModel.uiState.value.errorRes)
            assertEquals(InviteEffect.Redeemed, withTimeoutOrNull(TIMEOUT_MILLIS) { viewModel.uiEffect.first() })
            assertEquals(1, profile.refreshCount)
        }

    @Test
    fun `등록에 실패하면 서버 코드에 맞는 문구를 보이고 입력을 남긴다`() =
        runTest {
            val invites = FakeInviteRepository()
            invites.redeemResult =
                DomainResult.Failure(DomainError.Server(status = 409, code = "INVITE_SELF_CODE", requestId = null))
            val profile = FakeProfileRepository()
            val viewModel = viewModel(invites, profile)
            advanceUntilIdle()
            viewModel.onIntent(InviteIntent.CodeChanged("ABCD1234"))
            advanceUntilIdle()

            viewModel.onIntent(InviteIntent.Redeem)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(MyR.string.invite_code_error_self, state.errorRes)
            assertEquals("ABCD1234", state.code)
            assertFalse(state.isSubmitting)
            assertEquals(0, profile.refreshCount)
        }

    private fun viewModel(
        invites: FakeInviteRepository,
        profile: FakeProfileRepository = FakeProfileRepository(),
    ): InviteViewModel = InviteViewModel(invites, profile, FakeShareLinkProvider, NoOpAnalytics)

    private companion object {
        const val TIMEOUT_MILLIS = 1_000L
    }
}

private object FakeShareLinkProvider : InviteShareLinkProvider {
    override fun shareUrl(): String = "https://manyak.app/invite"
}

private class FakeInviteRepository(
    private val loadResult: DomainResult<Invite> = DomainResult.Success(Invite("MYCODE12", 0, 5)),
) : InviteRepository {
    var loadGate: CompletableDeferred<Unit>? = null
    var redeemGate: CompletableDeferred<Unit>? = null
    var redeemResult: DomainResult<Unit> = DomainResult.Success(Unit)
    var loadCount = 0
        private set
    val redeemedCodes = mutableListOf<String>()

    override suspend fun getMyInvite(): DomainResult<Invite> {
        loadCount++
        loadGate?.await()
        return loadResult
    }

    override suspend fun redeemInviteCode(code: String): DomainResult<Unit> {
        redeemedCodes += code
        redeemGate?.await()
        return redeemResult
    }
}

private class FakeProfileRepository : UserProfileRepository {
    var refreshGate: CompletableDeferred<Unit>? = null
    var refreshCount = 0
        private set

    override val profile = MutableStateFlow<UserProfile?>(null)

    override suspend fun refresh(): DomainResult<UserProfile> {
        refreshCount++
        refreshGate?.await()
        return DomainResult.Failure(DomainError.Network)
    }
}
