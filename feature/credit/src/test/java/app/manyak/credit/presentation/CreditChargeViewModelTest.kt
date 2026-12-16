package app.manyak.credit.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.user.UserProfileRepository
import app.manyak.common.entity.credit.AttendanceResult
import app.manyak.common.entity.credit.CreditTransaction
import app.manyak.common.entity.credit.CreditTransactionPage
import app.manyak.common.entity.credit.CreditTransactionReason
import app.manyak.common.entity.credit.CreditTransactionType
import app.manyak.common.entity.user.AccountStatus
import app.manyak.common.entity.user.UserProfile
import app.manyak.common.presentation.credit.AttendanceOutcome
import app.manyak.credit.FakeCreditPurchaseRepository
import app.manyak.credit.FakePurchaseCrediting
import app.manyak.credit.FakeStoreBilling
import app.manyak.credit.domain.CreditRepository
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 마이에서 옮겨 온 출석 계약. 지급 결과를 잔액에 직접 더하지 않고 프로필을 다시 읽는지 본다. */
@OptIn(ExperimentalCoroutinesApi::class)
class CreditChargeViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `출석 보상을 받으면 프로필을 다시 읽어 잔액을 맞춘다`() =
        runTest {
            val fixture = fixture()

            fixture.viewModel.onIntent(CreditChargeIntent.ClaimAttendance)
            advanceUntilIdle()

            assertEquals(1, fixture.profileRepository.refreshCount)
            assertFalse(fixture.viewModel.uiState.value.isClaimingAttendance)
        }

    @Test
    fun `출석 요청이 실패하면 다시 누를 수 있다`() =
        runTest {
            val fixture = fixture(attendance = DomainResult.Failure(DomainError.Unknown))

            fixture.viewModel.onIntent(CreditChargeIntent.ClaimAttendance)
            advanceUntilIdle()

            assertEquals(0, fixture.profileRepository.refreshCount)
            assertFalse(fixture.viewModel.uiState.value.isClaimingAttendance)
        }

    @Test
    fun `이미 출석했다는 응답에도 프로필을 다시 읽는다`() =
        runTest {
            val fixture =
                fixture(attendance = DomainResult.Success(AttendanceResult(rewarded = false, amount = null)))

            fixture.viewModel.onIntent(CreditChargeIntent.ClaimAttendance)
            advanceUntilIdle()

            assertEquals(1, fixture.profileRepository.refreshCount)
            assertFalse(fixture.viewModel.uiState.value.isClaimingAttendance)
        }

    @Test
    fun `출석 결과마다 맞는 효과를 보낸다`() =
        runTest {
            val cases =
                listOf(
                    DomainResult.Success(AttendanceResult(rewarded = true, amount = 700)) to
                        CreditChargeEffect.Attendance(AttendanceOutcome.Rewarded(700)),
                    DomainResult.Success(AttendanceResult(rewarded = true, amount = null)) to
                        CreditChargeEffect.Attendance(AttendanceOutcome.Rewarded(0)),
                    DomainResult.Success(AttendanceResult(rewarded = false, amount = null)) to
                        CreditChargeEffect.Attendance(AttendanceOutcome.AlreadyDone),
                    DomainResult.Failure(DomainError.Unknown) to
                        CreditChargeEffect.Attendance(AttendanceOutcome.Failed),
                )
            cases.forEach { (attendance, expected) ->
                val fixture = fixture(attendance = attendance)

                fixture.viewModel.onIntent(CreditChargeIntent.ClaimAttendance)
                advanceUntilIdle()

                assertEquals(expected, fixture.viewModel.uiEffect.first())
            }
        }

    @Test
    fun `오늘 이미 출석했으면 버튼을 누를 수 없다`() =
        runTest {
            val fixture = fixture(attendedToday = true)
            advanceUntilIdle()

            assertFalse(fixture.viewModel.uiState.value.canClaimAttendance)
        }

    @Test
    fun `프로필을 읽으면 오늘 출석 여부가 상태에 실린다`() =
        runTest {
            val fixture = fixture()
            advanceUntilIdle()

            assertTrue(fixture.viewModel.uiState.value.canClaimAttendance)
        }

    @Test
    fun `무료 충전 탭을 당기면 프로필만 다시 읽어 출석 여부를 맞춘다`() =
        runTest {
            val fixture = fixture(attendedToday = false)
            fixture.viewModel.onIntent(CreditChargeIntent.RefreshProfile)
            advanceUntilIdle()

            // 내역 조회 없이 프로필만 다시 읽고, 갱신된 출석 여부가 상태에 실린다.
            assertEquals(1, fixture.profileRepository.refreshCount)
            assertEquals(true, fixture.viewModel.uiState.value.attendedToday)
            assertEquals(false, fixture.viewModel.uiState.value.isRefreshingProfile)
            assertEquals(false, fixture.viewModel.uiState.value.history.isRefreshing)
        }

    @Test
    fun `프로필 갱신을 기다리는 동안에도 내역 첫 페이지를 읽는다`() =
        runTest {
            val fixture = fixture()
            fixture.profileRepository.refreshGate = CompletableDeferred()

            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()

            assertEquals(1, fixture.profileRepository.refreshCount)
            assertEquals(listOf<String?>(null), fixture.creditRepository.transactionCursors)
            assertFalse(fixture.viewModel.uiState.value.history.isLoading)
        }

    @Test
    fun `출석 요청을 기다리는 동안에도 다른 입력을 처리한다`() =
        runTest {
            val fixture = fixture()
            fixture.creditRepository.attendanceGate = CompletableDeferred()

            fixture.viewModel.onIntent(CreditChargeIntent.ClaimAttendance)
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreditChargeIntent.RefreshProfile)
            advanceUntilIdle()

            assertEquals(1, fixture.profileRepository.refreshCount)
            assertTrue(fixture.viewModel.uiState.value.isClaimingAttendance)
        }

    @Test
    fun `출석 전에 보낸 프로필 요청이 늦게 와도 출석 뒤 다시 읽은 값이 남는다`() =
        runTest {
            val fixture = fixture()
            val staleGate = CompletableDeferred<Unit>()
            fixture.profileRepository.scriptedRefreshes += staleGate to false
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()

            fixture.viewModel.onIntent(CreditChargeIntent.ClaimAttendance)
            advanceUntilIdle()
            staleGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(2, fixture.profileRepository.refreshCount)
            assertEquals(true, fixture.viewModel.uiState.value.attendedToday)
        }

    @Test
    fun `출석 버튼을 같은 프레임에 두 번 눌러도 요청은 하나다`() =
        runTest {
            val fixture = fixture()
            advanceUntilIdle()

            fixture.viewModel.onIntent(CreditChargeIntent.ClaimAttendance)
            fixture.viewModel.onIntent(CreditChargeIntent.ClaimAttendance)
            advanceUntilIdle()

            assertEquals(1, fixture.creditRepository.attendanceRequests)
        }

    @Test
    fun `새로고침 중에는 끝에 닿아도 다음 페이지를 읽지 않는다`() =
        runTest {
            val fixture = fixture(firstPageCursor = "next")
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()
            fixture.creditRepository.firstPageGate = CompletableDeferred()

            fixture.viewModel.onIntent(CreditChargeIntent.Refresh)
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreditChargeIntent.LoadMore)
            advanceUntilIdle()

            assertEquals(listOf<String?>(null, null), fixture.creditRepository.transactionCursors)
            assertTrue(fixture.viewModel.uiState.value.history.isRefreshing)

            fixture.creditRepository.firstPageGate?.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf<String?>(null, null), fixture.creditRepository.transactionCursors)
            val history = fixture.viewModel.uiState.value.history
            assertFalse(history.isRefreshing)
            assertFalse(history.isLoadingMore)
            assertEquals(1, history.items.size)
            assertEquals("next", history.nextCursor)
        }

    @Test
    fun `새로고침이 실패하면 보던 목록을 두고 토스트로 알린다`() =
        runTest {
            val fixture = fixture(firstPageCursor = "next")
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()
            fixture.creditRepository.firstPageFails = true

            fixture.viewModel.onIntent(CreditChargeIntent.Refresh)
            advanceUntilIdle()

            assertEquals(CreditChargeEffect.ShowRefreshFailed, fixture.viewModel.uiEffect.first())
            val history = fixture.viewModel.uiState.value.history
            assertFalse(history.isRefreshing)
            assertEquals(1, history.items.size)
        }

    private class Fixture(
        val profileRepository: FakeChargeProfileRepository,
        val creditRepository: FakeChargeCreditRepository,
        val viewModel: CreditChargeViewModel,
    )

    private fun fixture(
        attendedToday: Boolean = false,
        attendance: DomainResult<AttendanceResult> =
            DomainResult.Success(AttendanceResult(rewarded = true, amount = 700)),
        firstPageCursor: String? = null,
    ): Fixture {
        val profileRepository = FakeChargeProfileRepository(attendedToday)
        val creditRepository = FakeChargeCreditRepository(attendance, firstPageCursor)
        return Fixture(
            profileRepository = profileRepository,
            creditRepository = creditRepository,
            viewModel =
                CreditChargeViewModel(
                    creditRepository = creditRepository,
                    userProfileRepository = profileRepository,
                    analytics = NoOpAnalytics,
                    purchaseRepository = FakeCreditPurchaseRepository(),
                    storeBilling = FakeStoreBilling(),
                    purchaseCrediting = FakePurchaseCrediting(),
                ),
        )
    }
}

private class FakeChargeCreditRepository(
    private val attendance: DomainResult<AttendanceResult>,
    private val firstPageCursor: String?,
) : CreditRepository {
    /** 주면 출석 응답 전에 이 값을 기다린다. */
    var attendanceGate: CompletableDeferred<Unit>? = null

    /** 주면 첫 페이지 응답 전에 이 값을 기다린다. */
    var firstPageGate: CompletableDeferred<Unit>? = null

    var firstPageFails = false

    var attendanceRequests = 0
        private set

    val transactionCursors = mutableListOf<String?>()

    override suspend fun claimAttendance(): DomainResult<AttendanceResult> {
        attendanceRequests++
        attendanceGate?.await()
        return attendance
    }

    override suspend fun getTransactions(cursor: String?): DomainResult<CreditTransactionPage> {
        transactionCursors += cursor
        if (cursor != null) return DomainResult.Success(CreditTransactionPage(items = emptyList(), nextCursor = null))
        firstPageGate?.await()
        if (firstPageFails) return DomainResult.Failure(DomainError.Network)
        return DomainResult.Success(CreditTransactionPage(items = listOf(transaction()), nextCursor = firstPageCursor))
    }
}

internal class FakeChargeProfileRepository(
    attendedToday: Boolean,
) : UserProfileRepository {
    var refreshCount = 0
        private set

    /** 주면 프로필 응답 전에 이 값을 기다린다. */
    var refreshGate: CompletableDeferred<Unit>? = null

    /** 요청마다 차례로 쓰는 응답 대기와 출석 여부. 비면 [refreshGate] 와 출석 완료다. */
    val scriptedRefreshes = ArrayDeque<Pair<CompletableDeferred<Unit>?, Boolean>>()

    private val cached = MutableStateFlow<UserProfile?>(profile(attendedToday))

    override val profile: StateFlow<UserProfile?> = cached.asStateFlow()

    override suspend fun refresh(): DomainResult<UserProfile> {
        refreshCount++
        val (gate, attendedToday) = scriptedRefreshes.removeFirstOrNull() ?: (refreshGate to true)
        gate?.await()
        val refreshed = profile(attendedToday = attendedToday)
        cached.value = refreshed
        return DomainResult.Success(refreshed)
    }

    private fun profile(attendedToday: Boolean) =
        UserProfile(
            id = "user-1",
            nickname = "낭만적인 표류자",
            profileImageUrl = null,
            profileThumbnailBase64 = null,
            status = AccountStatus.ACTIVE,
            creditBalance = 3230,
            attendedToday = attendedToday,
            linkedProviders = emptyList(),
        )
}

private fun transaction() =
    CreditTransaction(
        type = CreditTransactionType.EARN,
        reason = CreditTransactionReason.ATTENDANCE_REWARD,
        amount = 700,
        title = null,
        expiresDate = null,
        createdDate = "2026-12-16",
    )
