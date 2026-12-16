package app.manyak.my.invite.presentation.onboarding

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.user.UserProfileRepository
import app.manyak.common.entity.user.UserProfile
import app.manyak.my.invite.domain.InviteOnboardingRepository
import app.manyak.my.invite.domain.InviteRepository
import app.manyak.my.invite.entity.Invite
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InviteOnboardingViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    @Test
    fun `보상 지급 후 닫기 기록 실패는 지급 실패와 구분하고 중복 제출하지 않는다`() =
        runTest(dispatcher) {
            val invite = FakeInviteRepository()
            val onboarding = FakeOnboardingRepository(false)
            val vm = InviteOnboardingViewModel(invite, onboarding, FakeProfileRepository(), NoOpAnalytics)
            advanceUntilIdle()
            vm.onIntent(InviteOnboardingIntent.CodeChanged("ABC12345"))
            advanceUntilIdle()
            vm.onIntent(InviteOnboardingIntent.Submit)
            advanceUntilIdle()
            assertEquals(InviteOnboardingEffect.Redeemed(closeFailed = true), vm.uiEffect.first())
            assertTrue(vm.uiState.value.dismissed)
            assertFalse(vm.uiState.value.isSubmitting)
            assertTrue(onboarding.pending.value)
            vm.onIntent(InviteOnboardingIntent.Submit)
            advanceUntilIdle()
            assertEquals(1, invite.redeemCount)
        }

    @Test
    fun `보상과 닫기 기록 성공은 정상 지급 안내를 보낸다`() =
        runTest(dispatcher) {
            val onboarding = FakeOnboardingRepository(true)
            val vm =
                InviteOnboardingViewModel(FakeInviteRepository(), onboarding, FakeProfileRepository(), NoOpAnalytics)
            advanceUntilIdle()
            vm.onIntent(InviteOnboardingIntent.CodeChanged("ABC12345"))
            advanceUntilIdle()
            vm.onIntent(InviteOnboardingIntent.Submit)
            advanceUntilIdle()
            assertEquals(InviteOnboardingEffect.Redeemed(closeFailed = false), vm.uiEffect.first())
            assertFalse(onboarding.pending.value)
            assertFalse(vm.uiState.value.isVisible)
        }

    /** 등록 중에는 건너뛰기가 잠겨 있다. 같은 프레임에 들어온 건너뛰기가 등록 뒤에 닫기를 한 번 더 하면 안 된다. */
    @Test
    fun `등록 중에 들어온 건너뛰기와 두 번째 등록은 무시한다`() =
        runTest(dispatcher) {
            val invite = FakeInviteRepository()
            val gate = CompletableDeferred<Unit>()
            invite.redeemGate = gate
            val onboarding = FakeOnboardingRepository(false)
            val vm = InviteOnboardingViewModel(invite, onboarding, FakeProfileRepository(), NoOpAnalytics)
            val effects = mutableListOf<InviteOnboardingEffect>()
            val collection = launch { vm.uiEffect.collect { effects += it } }
            advanceUntilIdle()
            vm.onIntent(InviteOnboardingIntent.CodeChanged("ABC12345"))
            advanceUntilIdle()

            vm.onIntent(InviteOnboardingIntent.Submit)
            vm.onIntent(InviteOnboardingIntent.Submit)
            vm.onIntent(InviteOnboardingIntent.Skip)
            advanceUntilIdle()
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, invite.redeemCount)
            assertEquals(listOf(InviteOnboardingEffect.Redeemed(closeFailed = true)), effects)
            assertNull(vm.uiState.value.errorRes)
            collection.cancel()
        }

    @Test
    fun `건너뛰기 저장 실패는 보상 안내 없이 기록 실패를 알린다`() =
        runTest(dispatcher) {
            val invite = FakeInviteRepository()
            val vm =
                InviteOnboardingViewModel(
                    invite,
                    FakeOnboardingRepository(false),
                    FakeProfileRepository(),
                    NoOpAnalytics,
                )
            advanceUntilIdle()
            vm.onIntent(InviteOnboardingIntent.Skip)
            advanceUntilIdle()
            assertEquals(InviteOnboardingEffect.DismissFailed, vm.uiEffect.first())
            assertFalse(vm.uiState.value.isVisible)
            assertEquals(0, invite.redeemCount)
        }
}

private class FakeOnboardingRepository(
    private val canAcknowledge: Boolean,
) : InviteOnboardingRepository {
    override val pending = MutableStateFlow(true)

    override suspend fun markPending() {
        pending.value = true
    }

    override suspend fun acknowledge(): Boolean {
        if (canAcknowledge) pending.value = false
        return canAcknowledge
    }
}

private class FakeInviteRepository : InviteRepository {
    var redeemCount = 0
    var redeemGate: CompletableDeferred<Unit>? = null

    override suspend fun getMyInvite(): DomainResult<Invite> = DomainResult.Failure(DomainError.Network)

    override suspend fun redeemInviteCode(code: String): DomainResult<Unit> {
        redeemCount++
        redeemGate?.await()
        return DomainResult.Success(Unit)
    }
}

private class FakeProfileRepository : UserProfileRepository {
    override val profile = MutableStateFlow<UserProfile?>(null)

    override suspend fun refresh(): DomainResult<UserProfile> = DomainResult.Failure(DomainError.Network)
}
