package app.manyak.legal.consent.presentation

import app.manyak.auth.domain.SessionRepository
import app.manyak.auth.domain.SignupRepository
import app.manyak.auth.entity.PendingSignup
import app.manyak.auth.entity.SessionState
import app.manyak.auth.entity.SignInOutcome
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.auth.AuthProvider
import app.manyak.common.entity.consent.ConsentItem
import app.manyak.common.entity.consent.RequiredConsent
import app.manyak.legal.consent.domain.ConsentRepository
import app.manyak.legal.consent.entity.ConsentStatus
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 회원 진입 판정, 체크·제출 규칙, 버전 불일치 재조회, 뒤로가기 로그아웃, 세션 교체, 가입 대기 동의를 고정한다. */
@OptIn(ExperimentalCoroutinesApi::class)
class LegalConsentViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `회원이 되면 조회하고 필요 항목이 있으면 시트를 띄운다`() =
        runTest {
            val viewModel = consentViewModel(FakeConsents(ALL_REQUIRED), FakeSession())
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(LegalConsentPhase.REQUIRED, state.phase)
            assertTrue(state.isSheetVisible)
            assertFalse(state.isSatisfied)
            assertEquals(ALL_REQUIRED.required, state.required)
        }

    @Test
    fun `필요 항목이 없으면 시트 없이 만족한다`() =
        runTest {
            val viewModel = consentViewModel(FakeConsents(SATISFIED), FakeSession())
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.isSatisfied)
            assertNull(viewModel.uiState.value.marketingAnswer)
        }

    @Test
    fun `조회 실패는 실패 시트를 띄우고 다시 시도로 재조회한다`() =
        runTest {
            val consents = FakeConsents(ALL_REQUIRED, getResults = mutableListOf(NETWORK_FAILURE))
            val viewModel = consentViewModel(consents, FakeSession())
            advanceUntilIdle()
            assertEquals(LegalConsentPhase.LOAD_FAILED, viewModel.uiState.value.phase)

            viewModel.onIntent(LegalConsentIntent.Retry)
            advanceUntilIdle()

            assertEquals(LegalConsentPhase.REQUIRED, viewModel.uiState.value.phase)
            assertEquals(2, consents.getCount)
        }

    @Test
    fun `재조회를 기다리는 동안 뒤로가기를 누르면 바로 로그아웃하고 늦은 응답은 시트를 띄우지 않는다`() =
        runTest {
            val session = FakeSession()
            val consents = FakeConsents(ALL_REQUIRED, getResults = mutableListOf(NETWORK_FAILURE))
            val viewModel = consentViewModel(consents, session)
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            consents.getGate = gate

            viewModel.onIntent(LegalConsentIntent.Retry)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Abandon)
            advanceUntilIdle()
            assertEquals(1, session.signOuts)

            gate.complete(Unit)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.isSheetVisible)
            assertTrue(viewModel.uiState.value.isLoggingOut)
        }

    @Test
    fun `다시 시도를 같은 프레임에 두 번 눌러도 재조회는 하나다`() =
        runTest {
            val consents = FakeConsents(ALL_REQUIRED, getResults = mutableListOf(NETWORK_FAILURE))
            val viewModel = consentViewModel(consents, FakeSession())
            advanceUntilIdle()

            viewModel.onIntent(LegalConsentIntent.Retry)
            viewModel.onIntent(LegalConsentIntent.Retry)
            advanceUntilIdle()

            assertEquals(2, consents.getCount)
            assertEquals(LegalConsentPhase.REQUIRED, viewModel.uiState.value.phase)
        }

    @Test
    fun `조회 403은 재시도 없이 로그아웃을 제공한다`() =
        runTest {
            val session = FakeSession()
            val consents =
                FakeConsents(
                    ALL_REQUIRED,
                    getResults = mutableListOf(DomainResult.Failure(DomainError.AccountSuspended)),
                )
            val viewModel = consentViewModel(consents, session)
            advanceUntilIdle()
            assertEquals(LegalConsentPhase.FORBIDDEN, viewModel.uiState.value.phase)
            assertTrue(viewModel.uiState.value.isSheetVisible)
            assertFalse(viewModel.uiState.value.isSatisfied)
            viewModel.onIntent(LegalConsentIntent.Retry)
            advanceUntilIdle()
            assertEquals(1, consents.getCount)
            viewModel.onIntent(LegalConsentIntent.Abandon)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.isLoggingOut)
        }

    @Test
    fun `재동의는 선택 항목을 받지 않고 전체 동의가 필수 항목만 켠다`() =
        runTest {
            val viewModel = consentViewModel(FakeConsents(ALL_REQUIRED), FakeSession())
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.offersMarketing)

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.isAllChecked)
            assertFalse(viewModel.uiState.value.marketingOptIn)

            viewModel.onIntent(LegalConsentIntent.ToggleMarketing)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.marketingOptIn)
            assertTrue(viewModel.uiState.value.isAllChecked)

            viewModel.onIntent(LegalConsentIntent.Toggle(ConsentItem.AGE14))
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isEveryRequiredChecked)
            assertFalse(viewModel.uiState.value.isAllChecked)
        }

    @Test
    fun `가입 동의의 전체 동의는 선택 항목까지 켜고 필수만 모두 켜면 제출할 수 있다`() =
        runTest {
            val session = FakeSession(SessionState.SignedOut(notice = null))
            session.pending.value = PendingSignup(ALL_REQUIRED.required)
            val viewModel = consentViewModel(FakeConsents(SATISFIED), session)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.offersMarketing)

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.isAllChecked)
            assertTrue(viewModel.uiState.value.marketingOptIn)

            viewModel.onIntent(LegalConsentIntent.ToggleMarketing)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isAllChecked)
            assertTrue(viewModel.uiState.value.isEveryRequiredChecked)
        }

    @Test
    fun `재동의 제출은 필요 항목의 요구 버전만 싣고 성공하면 만족하며 선택 항목 답을 남기지 않는다`() =
        runTest {
            val consents = FakeConsents(ALL_REQUIRED)
            val viewModel = consentViewModel(consents, FakeSession())
            advanceUntilIdle()

            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()
            assertEquals(emptyList<Map<ConsentItem, String>>(), consents.records)

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()

            val expected = mapOf(ConsentItem.TERMS to "v1", ConsentItem.PRIVACY to "v2", ConsentItem.AGE14 to "1")
            assertEquals(listOf(expected), consents.records)
            assertTrue(viewModel.uiState.value.isSatisfied)
            assertNull(viewModel.uiState.value.marketingAnswer)
        }

    @Test
    fun `버전 불일치면 안내를 띄우고 재조회해 체크를 비운다`() =
        runTest {
            val mismatch = DomainResult.Failure(DomainError.Server(400, ConsentRepository.ERROR_VERSION_MISMATCH, null))
            val consents = FakeConsents(ALL_REQUIRED, recordResults = mutableListOf(mismatch))
            val viewModel = consentViewModel(consents, FakeSession())
            advanceUntilIdle()

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(LegalConsentNotice.VERSION_MISMATCH, state.notice)
            assertEquals(LegalConsentPhase.REQUIRED, state.phase)
            assertEquals(emptySet<ConsentItem>(), state.checked)
            assertEquals(2, consents.getCount)
        }

    @Test
    fun `기록 응답에 필요 항목이 남아도 불일치로 보고 다시 받는다`() =
        runTest {
            val remaining = ConsentStatus(listOf(RequiredConsent(ConsentItem.PRIVACY, "v3")))
            val consents = FakeConsents(ALL_REQUIRED, recordResults = mutableListOf(DomainResult.Success(remaining)))
            val viewModel = consentViewModel(consents, FakeSession())
            advanceUntilIdle()

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isSatisfied)
            assertEquals(LegalConsentNotice.VERSION_MISMATCH, state.notice)
            assertEquals(remaining.required, state.required)
        }

    @Test
    fun `저장 실패는 시트를 유지하고 재시도 안내를 띄운다`() =
        runTest {
            val consents = FakeConsents(ALL_REQUIRED, recordResults = mutableListOf(NETWORK_FAILURE))
            val viewModel = consentViewModel(consents, FakeSession())
            advanceUntilIdle()

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(LegalConsentNotice.RETRYABLE, state.notice)
            assertTrue(state.isSheetVisible)
            assertTrue(state.isAllChecked)
            assertFalse(state.isSubmitting)
        }

    @Test
    fun `뒤로가기는 로그아웃을 시작하고 잠근다`() =
        runTest {
            val session = FakeSession()
            val viewModel = consentViewModel(FakeConsents(ALL_REQUIRED), session)
            advanceUntilIdle()

            viewModel.onIntent(LegalConsentIntent.Abandon)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Abandon)
            advanceUntilIdle()

            assertEquals(1, session.signOuts)
            assertTrue(viewModel.uiState.value.isLocked)
        }

    @Test
    fun `세션이 끝나면 상태를 비우고 다음 회원을 다시 판정한다`() =
        runTest {
            val session = FakeSession()
            val consents = FakeConsents(ALL_REQUIRED)
            val viewModel = consentViewModel(consents, session)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()

            session.state.value = SessionState.SignedOut(notice = null)
            advanceUntilIdle()
            assertEquals(LegalConsentUiState(), viewModel.uiState.value)

            session.state.value = SessionState.Member
            advanceUntilIdle()

            assertEquals(2, consents.getCount)
            assertEquals(LegalConsentPhase.REQUIRED, viewModel.uiState.value.phase)
        }

    @Test
    fun `가입 대기면 세션 없이 시트를 띄우고 뒤로가기는 가입만 취소한다`() =
        runTest {
            val session = FakeSession(SessionState.SignedOut(notice = null))
            session.pending.value = PendingSignup(ALL_REQUIRED.required)
            val consents = FakeConsents(ALL_REQUIRED)
            val viewModel = consentViewModel(consents, session)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue(state.isSignup)
            assertTrue(state.isSheetVisible)
            assertEquals(ALL_REQUIRED.required, state.required)
            assertEquals(0, consents.getCount)

            viewModel.onIntent(LegalConsentIntent.Abandon)
            advanceUntilIdle()

            assertEquals(1, session.signupCancels)
            assertEquals(0, session.signOuts)
            assertEquals(LegalConsentUiState(), viewModel.uiState.value)
        }

    @Test
    fun `계정이 있는 회원의 가입 대기는 재동의로 선택 항목 없이 받고 답을 남기지 않는다`() =
        runTest {
            val session = FakeSession(SessionState.SignedOut(notice = null))
            session.pending.value = PendingSignup(ALL_REQUIRED.required, isNewUser = false)
            val viewModel = consentViewModel(FakeConsents(SATISFIED), session)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.isSignup)
            assertFalse(viewModel.uiState.value.isNewSignup)
            assertFalse(viewModel.uiState.value.offersMarketing)

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.isAllChecked)
            assertFalse(viewModel.uiState.value.marketingOptIn)
            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()

            assertEquals(1, session.completions.size)
            assertTrue(viewModel.uiState.value.isSatisfied)
            assertNull(viewModel.uiState.value.marketingAnswer)
        }

    @Test
    fun `가입 제출은 가입 완료로 보내고 회원 확인 뒤 선택 항목 답을 남긴다`() =
        runTest {
            val session = FakeSession(SessionState.SignedOut(notice = null))
            session.pending.value = PendingSignup(ALL_REQUIRED.required)
            val consents = FakeConsents(SATISFIED)
            val viewModel = consentViewModel(consents, session)
            advanceUntilIdle()

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()

            val expected = mapOf(ConsentItem.TERMS to "v1", ConsentItem.PRIVACY to "v2", ConsentItem.AGE14 to "1")
            assertEquals(listOf(expected), session.completions)
            assertEquals(emptyList<Map<ConsentItem, String>>(), consents.records)
            assertEquals(1, consents.getCount)
            assertTrue(viewModel.uiState.value.isSatisfied)
            assertFalse(viewModel.uiState.value.isSignup)
            assertEquals(true, viewModel.uiState.value.marketingAnswer)

            viewModel.onIntent(LegalConsentIntent.MarketingAnswerConsumed)
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.marketingAnswer)
        }

    @Test
    fun `가입 직후 재동의를 마쳐도 아직 넘기지 않은 가입의 선택 항목 답은 남는다`() =
        runTest {
            val session = FakeSession(SessionState.SignedOut(notice = null))
            session.pending.value = PendingSignup(ALL_REQUIRED.required)
            val viewModel = consentViewModel(FakeConsents(ALL_REQUIRED), session)
            advanceUntilIdle()

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()
            assertEquals(LegalConsentPhase.REQUIRED, viewModel.uiState.value.phase)
            assertFalse(viewModel.uiState.value.offersMarketing)

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.isSatisfied)
            assertEquals(true, viewModel.uiState.value.marketingAnswer)
        }

    @Test
    fun `가입 완료 뒤 회원 조회가 실패해도 다시 시도를 잠그지 않는다`() =
        runTest {
            val session = FakeSession(SessionState.SignedOut(notice = null))
            session.pending.value = PendingSignup(ALL_REQUIRED.required)
            val consents = FakeConsents(SATISFIED, getResults = mutableListOf(NETWORK_FAILURE))
            val viewModel = consentViewModel(consents, session)
            advanceUntilIdle()

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()

            assertEquals(LegalConsentPhase.LOAD_FAILED, viewModel.uiState.value.phase)
            assertFalse(viewModel.uiState.value.isLocked)
        }

    @Test
    fun `가입 일시 실패는 시트를 유지하고 재시도 안내를 띄운다`() =
        runTest {
            val session = FakeSession(SessionState.SignedOut(notice = null))
            session.pending.value = PendingSignup(ALL_REQUIRED.required)
            session.completeResult = NETWORK_FAILURE
            val viewModel = consentViewModel(FakeConsents(ALL_REQUIRED), session)
            advanceUntilIdle()

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(LegalConsentNotice.RETRYABLE, state.notice)
            assertTrue(state.isSignup)
            assertTrue(state.isSheetVisible)
            assertFalse(state.isSubmitting)
        }

    @Test
    fun `만료나 약관 갱신으로 가입이 끝나면 안내 없이 시트를 닫는다`() =
        runTest {
            val session = FakeSession(SessionState.SignedOut(notice = null))
            session.pending.value = PendingSignup(ALL_REQUIRED.required)
            session.completeResult = DomainResult.Failure(DomainError.Unauthorized)
            session.completeEndsSignup = true
            val viewModel = consentViewModel(FakeConsents(ALL_REQUIRED), session)
            advanceUntilIdle()

            viewModel.onIntent(LegalConsentIntent.ToggleAll)
            advanceUntilIdle()
            viewModel.onIntent(LegalConsentIntent.Submit)
            advanceUntilIdle()

            assertEquals(LegalConsentUiState(), viewModel.uiState.value)
        }

    private fun consentViewModel(
        consents: ConsentRepository,
        session: FakeSession,
    ) = LegalConsentViewModel(consents, session, session)

    private class FakeConsents(
        private val current: ConsentStatus,
        private val getResults: MutableList<DomainResult<ConsentStatus>> = mutableListOf(),
        private val recordResults: MutableList<DomainResult<ConsentStatus>> = mutableListOf(),
    ) : ConsentRepository {
        var getCount = 0

        /** 주면 조회 응답 전에 이 값을 기다린다. */
        var getGate: CompletableDeferred<Unit>? = null
        val records = mutableListOf<Map<ConsentItem, String>>()

        override suspend fun get(): DomainResult<ConsentStatus> {
            getCount++
            getGate?.await()
            return getResults.removeFirstOrNull() ?: DomainResult.Success(current)
        }

        override suspend fun record(versions: Map<ConsentItem, String>): DomainResult<ConsentStatus> {
            records += versions
            return recordResults.removeFirstOrNull() ?: DomainResult.Success(SATISFIED)
        }
    }

    private class FakeSession(
        initial: SessionState = SessionState.Member,
    ) : SessionRepository,
        SignupRepository {
        val state = MutableStateFlow(initial)
        val pending = MutableStateFlow<PendingSignup?>(null)
        var signOuts = 0
        var signupCancels = 0
        var completeResult: DomainResult<Unit> = DomainResult.Success(Unit)
        var completeEndsSignup = false
        val completions = mutableListOf<Map<ConsentItem, String>>()
        override val pendingSignup: StateFlow<PendingSignup?> = pending
        override val sessionState: StateFlow<SessionState> = state
        override val signInInProgress: StateFlow<AuthProvider?> = MutableStateFlow(null)

        override suspend fun signIn(provider: AuthProvider): DomainResult<SignInOutcome> = error("unused")

        override suspend fun signOut() {
            signOuts++
        }

        override suspend fun withdraw(): DomainResult<Unit> = error("unused")

        override suspend fun acknowledgeSessionEndNotice() = Unit

        /** 저장소처럼 회원을 공개한 뒤에 대기를 비운다. */
        override suspend fun completeSignup(versions: Map<ConsentItem, String>): DomainResult<Unit> {
            completions += versions
            if (completeResult is DomainResult.Success) state.value = SessionState.Member
            if (completeResult is DomainResult.Success || completeEndsSignup) pending.value = null
            return completeResult
        }

        override fun cancelSignup() {
            signupCancels++
            pending.value = null
        }
    }

    private companion object {
        val ALL_REQUIRED =
            ConsentStatus(
                listOf(
                    RequiredConsent(ConsentItem.TERMS, "v1"),
                    RequiredConsent(ConsentItem.PRIVACY, "v2"),
                    RequiredConsent(ConsentItem.AGE14, "1"),
                ),
            )
        val SATISFIED = ConsentStatus(emptyList())
        val NETWORK_FAILURE = DomainResult.Failure(DomainError.Network)
    }
}
