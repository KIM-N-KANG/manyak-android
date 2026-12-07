package app.manyak.di

import app.manyak.common.domain.session.UserScopedStore
import app.manyak.credit.data.purchase.RejectedPurchaseStore
import app.manyak.credit.data.repository.TrialsRepositoryImpl
import app.manyak.legal.consent.data.repository.ConsentRepositoryImpl
import app.manyak.my.invite.data.datastore.InviteOnboardingStore
import app.manyak.my.persona.data.repository.PersonaRepositoryImpl
import app.manyak.my.profile.data.datastore.ProfileCacheStore
import app.manyak.notification.consent.data.MarketingConsentPromptStore
import app.manyak.notification.data.PushNotificationTray
import app.manyak.onboarding.data.StoryOnboardingStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

@Module
@InstallIn(SingletonComponent::class)
abstract class UserScopedStoreModule {
    @Binds
    @IntoSet
    abstract fun bindConsentAsUserScoped(impl: ConsentRepositoryImpl): UserScopedStore

    @Binds
    @IntoSet
    abstract fun bindProfileCacheAsUserScoped(impl: ProfileCacheStore): UserScopedStore

    // 간편 제작 초안·완성 요청은 여기 두지 않는다 — 회원 ID 로 격리해 로그아웃 뒤 같은 회원이 돌아오면
    // 완성 중이던 요청이 이어지게 한다(create 의 Room 스토어 참고).

    /** 신규 가입 안내 표시 — 남으면 공용 기기의 다음 사용자에게 이전 회원의 안내가 뜬다. */
    @Binds
    @IntoSet
    abstract fun bindInviteOnboardingAsUserScoped(impl: InviteOnboardingStore): UserScopedStore

    /** 신규 가입 스토리 온보딩 표시 — 남으면 공용 기기의 다음 회원이 홈 대신 온보딩으로 열린다. */
    @Binds
    @IntoSet
    abstract fun bindStoryOnboardingAsUserScoped(impl: StoryOnboardingStore): UserScopedStore

    /** 표시된 알림도 이전 회원의 것이다. 정리 단계에서 트레이를 비워 다음 회원에게 남기지 않는다. */
    @Binds
    @IntoSet
    abstract fun bindNotificationTrayAsUserScoped(impl: PushNotificationTray): UserScopedStore

    /** 광고 동의를 물었다는 표시 — 남으면 다음 회원에게 묻지 않는다. 동의 자체는 서버가 든다. */
    @Binds
    @IntoSet
    abstract fun bindMarketingConsentPromptAsUserScoped(impl: MarketingConsentPromptStore): UserScopedStore

    /** 페르소나 목록과 상세의 미리 선택. 메모리뿐이지만 남으면 다음 회원의 상세에 이전 회원의 페르소나가 보인다. */
    @Binds
    @IntoSet
    abstract fun bindPersonasAsUserScoped(impl: PersonaRepositoryImpl): UserScopedStore

    /** 무료 체험 잔여 — 메모리뿐이지만 남으면 다음 회원의 비용 배지가 이전 회원의 잔여로 그려진다. */
    @Binds
    @IntoSet
    abstract fun bindTrialsAsUserScoped(impl: TrialsRepositoryImpl): UserScopedStore

    /** 서버가 거절한 구매 토큰. 메모리뿐이지만 남으면 다음 회원이 같은 구매를 다시 보내지 못한다. */
    @Binds
    @IntoSet
    abstract fun bindRejectedPurchasesAsUserScoped(impl: RejectedPurchaseStore): UserScopedStore
}
