package app.manyak.session

import app.manyak.auth.domain.SessionRepository
import app.manyak.auth.entity.SessionState
import app.manyak.common.data.di.ApplicationScope
import app.manyak.common.domain.session.MemberConsent
import app.manyak.common.domain.user.UserProfileRepository
import app.manyak.credit.domain.PurchaseCrediting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 적립하지 못한 Google Play 구매를 화면과 무관하게 다시 보낸다.
 *
 * 회원 세션과 필수 동의가 확인된 동안만 돈다. 회원이 바뀌면 이전 회원의 적립 요청을 취소하고 새 회원으로
 * 다시 시작하므로, 이전 회원의 결제가 새 회원에게 적립되지 않는다.
 */
@Singleton
class PurchaseResender
    @Inject
    constructor(
        private val sessionRepository: SessionRepository,
        private val memberConsent: MemberConsent,
        private val profileRepository: UserProfileRepository,
        private val purchaseCrediting: PurchaseCrediting,
        private val foregroundReturns: ForegroundReturns,
        @param:ApplicationScope private val applicationScope: CoroutineScope,
    ) {
        fun start() {
            applicationScope.launch {
                combine(
                    sessionRepository.sessionState,
                    memberConsent.isSatisfied,
                    profileRepository.profile,
                ) { session, satisfied, profile ->
                    profile?.id?.takeIf { session == SessionState.Member && satisfied }
                }.distinctUntilChanged().collectLatest { memberId ->
                    if (memberId == null) return@collectLatest
                    purchaseCrediting.serve(memberId, foregroundReturns.returns())
                }
            }
        }
    }
