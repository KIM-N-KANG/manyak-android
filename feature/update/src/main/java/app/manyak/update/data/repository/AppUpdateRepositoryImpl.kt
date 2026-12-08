package app.manyak.update.data.repository

import app.manyak.common.domain.error.DomainResult
import app.manyak.network.data.api.apiCall
import app.manyak.network.data.di.DataLayerConfig
import app.manyak.network.domain.AppUpdateRequiredSignal
import app.manyak.update.data.RecommendationDismissal
import app.manyak.update.data.RecommendationDismissalStore
import app.manyak.update.data.api.AppVersionPolicyApi
import app.manyak.update.domain.AppUpdateRepository
import app.manyak.update.entity.AppUpdateRequirement
import app.manyak.update.entity.AppUpdateState
import app.manyak.update.entity.AppVersion
import app.manyak.update.entity.AppVersionPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 정책 조회와 426 거절을 한 상태로 모은다.
 *
 * 426은 정책 조회보다 확실한 근거다. 서버가 이미 요청을 거절하고 있으므로 다음 조회가 성공해 판정을 바꿀 때까지
 * 업데이트 화면을 유지하고, 조회가 실패해도 풀지 않는다.
 */
@Singleton
class AppUpdateRepositoryImpl
    @Inject
    constructor(
        private val api: AppVersionPolicyApi,
        private val dismissals: RecommendationDismissalStore,
        config: DataLayerConfig,
    ) : AppUpdateRepository,
        AppUpdateRequiredSignal {
        private val currentVersion = AppVersion.parse(config.appVersion)
        private val mutableState = MutableStateFlow(AppUpdateState())

        override val state: StateFlow<AppUpdateState> = mutableState.asStateFlow()

        /** 앞뒤 전환이 빠르면 조회가 겹친다. 진행 중인 조회의 결과를 같이 쓴다. */
        private val reading = Mutex()

        /** 받은 426의 수. 조회를 보낸 뒤 늘었으면 그 응답은 426보다 앞선 판정이다. */
        private val rejections = AtomicLong()

        /** 권장 안내를 닫은 수. 조회가 닫은 기록을 읽은 뒤에 닫았으면 그 조회의 권장 판정은 이미 닫힌 안내다. */
        private val dismissCount = AtomicLong()

        /** 띄운 권장 안내의 권장 버전. 닫으면 이 버전을 기록한다. */
        @Volatile
        private var shownRecommendation: AppVersion? = null

        override suspend fun refresh() {
            if (currentVersion == null || !reading.tryLock()) return
            try {
                readPolicy()
            } finally {
                reading.unlock()
            }
        }

        override suspend fun storeUrlForUpdate(): String? {
            state.value.storeUrl?.let { return it }
            reading.withLock { if (state.value.storeUrl == null) readPolicy() }
            return state.value.storeUrl
        }

        override fun onAppUpdateRequired() {
            rejections.incrementAndGet()
            mutableState.update { it.copy(requirement = AppUpdateRequirement.REQUIRED) }
        }

        override suspend fun dismissRecommendation() {
            dismissCount.incrementAndGet()
            val shown = shownRecommendation
            mutableState.update {
                val recommended = it.requirement == AppUpdateRequirement.RECOMMENDED
                if (recommended) it.copy(requirement = AppUpdateRequirement.NONE) else it
            }
            shown?.let { dismissals.record(RecommendationDismissal(it, System.currentTimeMillis())) }
        }

        /**
         * 426보다 먼저 보낸 조회의 판정은 버리고 한 번 더 읽는다. 늦게 온 이전 판정이 필수 화면을 걷으면 안 된다.
         * 링크는 판정과 달리 늦게 와도 맞는 값이라 버리지 않는다. 버리면 필수 화면 버튼이 링크를 받고도 열 수 없다고 알린다.
         */
        private suspend fun readPolicy() {
            repeat(MAX_READS) {
                val rejectionsBefore = rejections.get()
                val dismissesBefore = dismissCount.get()
                val policy =
                    when (val result = apiCall { api.androidPolicy() }) {
                        is DomainResult.Success -> result.value.toEntity()
                        is DomainResult.Failure -> return
                    }
                // 버전을 모르면 정책으로 막지 않고, 426으로 띄운 화면의 버튼이 열 링크만 받는다.
                val requirement = currentVersion?.let { requirementOf(policy, it) }
                var applied: AppUpdateRequirement? = null
                mutableState.update {
                    if (rejections.get() != rejectionsBefore) {
                        applied = null
                        return@update it.copy(storeUrl = policy.storeUrl ?: it.storeUrl)
                    }
                    val settled = settle(requirement, dismissesBefore) ?: it.requirement
                    applied = settled
                    AppUpdateState(settled, policy.storeUrl)
                }
                if (applied != null) {
                    shownRecommendation = policy.recommended.takeIf { applied == AppUpdateRequirement.RECOMMENDED }
                    return
                }
            }
        }

        /** 조회하는 사이 안내를 닫았으면 그 응답으로 다시 띄우지 않는다. */
        private fun settle(
            requirement: AppUpdateRequirement?,
            dismissesBefore: Long,
        ): AppUpdateRequirement? {
            val dismissedMeanwhile = dismissCount.get() != dismissesBefore
            return if (requirement == AppUpdateRequirement.RECOMMENDED && dismissedMeanwhile) {
                AppUpdateRequirement.NONE
            } else {
                requirement
            }
        }

        private suspend fun requirementOf(
            policy: AppVersionPolicy,
            current: AppVersion,
        ): AppUpdateRequirement {
            val requirement = policy.requirementFor(current)
            val dismissed = requirement == AppUpdateRequirement.RECOMMENDED && isDismissed(policy.recommended)
            return if (dismissed) AppUpdateRequirement.NONE else requirement
        }

        /**
         * 같은 권장 버전을 하루 안에 닫았으면 띄우지 않는다. 권장 버전이 바뀌면 아직 보지 않은 안내다.
         * 기기 시각을 되돌려 닫은 시각이 미래가 되면 닫은 것으로 보지 않는다.
         */
        private suspend fun isDismissed(recommended: AppVersion?): Boolean {
            val dismissal = dismissals.lastDismissal() ?: return false
            val elapsed = System.currentTimeMillis() - dismissal.atMillis
            return dismissal.version == recommended && elapsed in 0 until DISMISS_MILLIS
        }

        private companion object {
            const val MAX_READS = 2
            const val DISMISS_MILLIS = 24L * 60 * 60 * 1000
        }
    }
