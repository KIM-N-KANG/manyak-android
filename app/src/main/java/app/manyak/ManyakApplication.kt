package app.manyak

import android.app.Application
import app.manyak.analytics.data.InstallReferrerReporter
import app.manyak.auth.data.provider.KakaoSdkInitializer
import app.manyak.create.data.datastore.LegacyPendingCreationFile
import app.manyak.notification.data.PushNotificationTray
import app.manyak.notification.domain.PushTokenRegistrar
import app.manyak.session.AnalyticsSessionBinder
import app.manyak.session.AppUpdatePolicyRefresher
import app.manyak.session.CurrentActivityProvider
import app.manyak.session.MemberDataLoader
import app.manyak.session.PurchaseResender
import app.manyak.session.SessionBootstrapper
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class ManyakApplication : Application() {
    @Inject
    lateinit var activityProvider: CurrentActivityProvider

    @Inject
    lateinit var kakaoSdkInitializer: KakaoSdkInitializer

    @Inject
    lateinit var sessionBootstrapper: SessionBootstrapper

    @Inject
    lateinit var legacyPendingCreationFile: LegacyPendingCreationFile

    @Inject
    lateinit var analyticsSessionBinder: AnalyticsSessionBinder

    @Inject
    lateinit var installReferrerReporter: InstallReferrerReporter

    @Inject
    lateinit var memberDataLoader: MemberDataLoader

    @Inject
    lateinit var pushTokenRegistrar: PushTokenRegistrar

    @Inject
    lateinit var purchaseResender: PurchaseResender

    @Inject
    lateinit var pushNotificationTray: PushNotificationTray

    @Inject
    lateinit var appUpdatePolicyRefresher: AppUpdatePolicyRefresher

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(activityProvider)
        // 앱이 앞에 올 때마다 버전 정책을 묻는다. 첫 화면이 뜨기 전에 관찰을 붙여야 앱 시작을 놓치지 않는다.
        appUpdatePolicyRefresher.start()
        // 외부 로그인 중 프로세스가 죽으면 리다이렉트 Activity 가 먼저 뜬다. 그전에 SDK 를 준비한다.
        kakaoSdkInitializer.initialize()
        // 저장된 세션을 읽기 전까지 공개 상태는 미확정이며, 그동안 루트는 어느 그래프도 그리지 않는다.
        sessionBootstrapper.start()
        // device_id 를 SDK 에 넣기 전까지 이벤트가 나가지 않으므로 세션 복원과 나란히 시작해도 된다.
        analyticsSessionBinder.start()
        // 사용자 속성도 device_id 주입 뒤에 나가므로 순서를 기다리지 않는다.
        installReferrerReporter.start()
        memberDataLoader.start()
        // 회원 세션과 필수 동의가 확인된 뒤 FCM 토큰을 서버에 맡긴다.
        pushTokenRegistrar.start()
        // 결제를 마쳤지만 적립하지 못한 구매는 화면을 열지 않아도 회원 세션이 확인되면 다시 보낸다.
        purchaseResender.start()
        // 채널은 첫 메시지 전에 있어야 한다. 멱등이라 매 실행마다 불러도 사용자 설정은 유지된다.
        pushNotificationTray.ensureChannels()
        // 진행 레코드가 Room 으로 옮겨 가기 전 쓰던 파일을 치운다. 읽는 곳이 없어진 사용자
        // 귀속 데이터를 기기에 남기지 않는다.
        legacyPendingCreationFile.delete()
    }
}
