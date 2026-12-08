package app.manyak.root

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import app.manyak.analytics.presentation.LocalAnalytics
import app.manyak.auth.entity.SessionState
import app.manyak.chat.room.presentation.ChatRoomScreen
import app.manyak.common.entity.settings.ThemeMode
import app.manyak.common.entity.story.CreationResumePoint
import app.manyak.common.presentation.credit.LocalCreditPolicy
import app.manyak.common.presentation.credit.LocalTrials
import app.manyak.common.presentation.error.messageResOrNull
import app.manyak.core.navigation.ChatRoomRoute
import app.manyak.core.navigation.CreateAdditionalInfoRoute
import app.manyak.core.navigation.CreateKeywordRoute
import app.manyak.core.navigation.CreateMethodRoute
import app.manyak.core.navigation.CreateStorylineRoute
import app.manyak.core.navigation.GeneralCreateRoute
import app.manyak.core.navigation.GeneralSubmissionRoute
import app.manyak.core.navigation.LegalDocument
import app.manyak.core.navigation.LegalRoute
import app.manyak.core.navigation.LoginRoute
import app.manyak.core.navigation.MainTabsRoute
import app.manyak.core.navigation.MyCreditChargeRoute
import app.manyak.core.navigation.MyFeedbackRoute
import app.manyak.core.navigation.MyInviteRoute
import app.manyak.core.navigation.MyOpenSourceLicenseRoute
import app.manyak.core.navigation.MyPersonasRoute
import app.manyak.core.navigation.NoticeListRoute
import app.manyak.core.navigation.NotificationInboxRoute
import app.manyak.core.navigation.NotificationSettingsRoute
import app.manyak.core.navigation.PersonaCreateRoute
import app.manyak.core.navigation.PersonaEditRoute
import app.manyak.core.navigation.ProfileEditRoute
import app.manyak.core.navigation.StoryDetailRoute
import app.manyak.core.navigation.StoryEditRoute
import app.manyak.core.navigation.StoryOnboardingRoute
import app.manyak.core.navigation.StorySearchRoute
import app.manyak.core.navigation.StudioRoute
import app.manyak.core.navigation.WithdrawalRoute
import app.manyak.create.additionalinfo.presentation.CreateAdditionalInfoScreen
import app.manyak.create.keyword.presentation.CreateKeywordScreen
import app.manyak.create.storyline.presentation.CreateStorylineScreen
import app.manyak.credit.presentation.CreditChargeScreen
import app.manyak.designsystem.component.LocalSystemBarIconRequests
import app.manyak.designsystem.component.ManyakNeutralButton
import app.manyak.designsystem.component.ManyakProgressIndicator
import app.manyak.designsystem.component.clearFocusOnTap
import app.manyak.designsystem.component.rememberDelayedProgressVisibility
import app.manyak.designsystem.component.rememberSystemBarIconRequests
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.legal.consent.presentation.LegalConsentPhase
import app.manyak.legal.consent.presentation.LegalConsentSheet
import app.manyak.legal.consent.presentation.LegalConsentUiState
import app.manyak.legal.consent.presentation.LegalConsentViewModel
import app.manyak.legal.presentation.LegalDocumentScreen
import app.manyak.login.presentation.LoginScreen
import app.manyak.my.feedback.presentation.FeedbackScreen
import app.manyak.my.invite.presentation.InviteScreen
import app.manyak.my.licenses.presentation.OpenSourceLicenseScreen
import app.manyak.my.persona.presentation.PersonaFormScreen
import app.manyak.my.persona.presentation.PersonaListScreen
import app.manyak.my.profile.presentation.ProfileEditScreen
import app.manyak.my.profile.presentation.component.InviteMenuItem
import app.manyak.my.withdrawal.presentation.WithdrawalScreen
import app.manyak.notification.settings.presentation.NotificationSettingsScreen
import app.manyak.update.presentation.AppUpdateGate
import app.manyak.R as AppR
import app.manyak.designsystem.R as DesignsystemR

/**
 * 세션과 필수 동의가 어느 그래프를 띄울지 결정한다.
 * 동의 확인 전에는 메인 목적지가 백스택에 존재하지 않는다.
 *
 * 상태가 미확정인 동안에는 어느 그래프도 그리지 않는다. 로그인 화면이 잠깐 스쳤다가 메인으로 바뀌는
 * 깜빡임을 막기 위해서다.
 */
@Composable
fun ManyakApp(
    modifier: Modifier = Modifier,
    viewModel: RootViewModel = hiltViewModel(),
    consentViewModel: LegalConsentViewModel = hiltViewModel(),
) {
    val entryState by viewModel.entryState.collectAsStateWithLifecycle()
    val sessionState = entryState.session
    val consentConfirmed by viewModel.isConsentSatisfied.collectAsStateWithLifecycle()
    val consentState by consentViewModel.uiState.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val creditPolicy by viewModel.creditPolicy.collectAsStateWithLifecycle()
    val trials by viewModel.trials.collectAsStateWithLifecycle()
    val storyOnboardingPending by viewModel.storyOnboardingPending.collectAsStateWithLifecycle()
    val showSessionProgress = rememberDelayedProgressVisibility(sessionState == SessionState.Undetermined)
    val darkTheme =
        when (themeMode) {
            ThemeMode.SYSTEM -> isSystemInDarkTheme()
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
        }

    // 이프 수치는 세 기능 모듈의 화면이 함께 쓰므로 화면마다 상태를 늘리지 않고 루트에서 내린다.
    CompositionLocalProvider(
        LocalCreditPolicy provides creditPolicy,
        LocalTrials provides trials,
        LocalAnalytics provides viewModel.analytics,
        LocalSystemBarIconRequests provides rememberSystemBarIconRequests(darkTheme),
    ) {
        ManyakTheme(darkTheme = darkTheme) {
            Surface(modifier = modifier.fillMaxSize().clearFocusOnTap(), color = ManyakTheme.colors.surface) {
                // 필수 업데이트는 세션 상태와 무관하게 어느 그래프보다 먼저 막는다.
                AppUpdateGate {
                    SessionContent(
                        entryState = entryState,
                        showSessionProgress = showSessionProgress,
                        consentState = consentState,
                        consentConfirmed = consentConfirmed,
                        storyOnboardingPending = storyOnboardingPending,
                        viewModel = viewModel,
                        consentViewModel = consentViewModel,
                    )
                }
            }
        }
    }
}

/** 세션과 필수 동의가 정하는 그래프. */
@Suppress("LongParameterList")
@Composable
private fun SessionContent(
    entryState: AppEntryState,
    showSessionProgress: Boolean,
    consentState: LegalConsentUiState,
    consentConfirmed: Boolean,
    storyOnboardingPending: Boolean?,
    viewModel: RootViewModel,
    consentViewModel: LegalConsentViewModel,
) {
    when (val state = entryState.session) {
        SessionState.Undetermined ->
            if (entryState.isStartup) {
                StartupScreen(showProgress = showSessionProgress)
            } else if (showSessionProgress) {
                SessionProgress()
            }
        is SessionState.SignedOut -> SignupConsentGate(consentState.isSignup, consentViewModel)
        SessionState.Member -> {
            MemberConsentGate(
                state = consentState,
                isStartup = entryState.isStartup,
                consentConfirmed = consentConfirmed,
                onIntent = consentViewModel::onIntent,
                loginContent = { AuthNavDisplay() },
                consentContent = {
                    LegalConsentSheet(
                        enabled = !entryState.isStartup || consentState.phase == LegalConsentPhase.REQUIRED,
                        viewModel = consentViewModel,
                    )
                },
            ) {
                // 온보딩 여부가 백스택의 루트를 정한다. 읽기 전에는 그래프를 열지 않는다.
                // 그래프는 홈 탭이 보이는지 알려 초대 코드 안내를 홈에서만 띄우게 한다.
                var homeVisible by remember { mutableStateOf(false) }
                storyOnboardingPending?.let { pending ->
                    MainNavDisplay(pending, viewModel) { homeVisible = it }
                }
                MemberOverlays(viewModel, consentViewModel, homeVisible)
            }
        }
        // 이전 사용자의 데이터가 남아 있다. 정리가 끝날 때까지 어느 그래프도 열지 않는다.
        is SessionState.CleanupFailed -> CleanupFailed(state, onRetry = viewModel::onRetryCleanup)
    }
}

/**
 * 종료 정리가 재시도를 소진했을 때의 차단 화면.
 *
 * 로그인 화면을 대신 열면 새 계정이 이전 사용자의 잔여 데이터 위에서 시작되고, 남은 저널 때문에
 * 다음 실행의 재개가 그 새 계정의 데이터를 지운다. 그래서 여기서는 다시 시도만 제공한다.
 */
@Composable
private fun CleanupFailed(
    state: SessionState.CleanupFailed,
    onRetry: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = ManyakTheme.spacing.gutter),
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.component, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        state.notice.messageResOrNull()?.let { noticeRes ->
            Text(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(noticeRes),
                style = ManyakTheme.typography.bodyMedium,
                color = ManyakTheme.colors.text,
                textAlign = TextAlign.Center,
            )
        }
        Text(
            modifier = Modifier.fillMaxWidth(),
            text = stringResource(AppR.string.session_cleanup_failed),
            style = ManyakTheme.typography.bodyMedium,
            color = ManyakTheme.colors.textDanger,
            textAlign = TextAlign.Center,
        )
        ManyakNeutralButton(
            label = stringResource(DesignsystemR.string.common_retry),
            onClick = onRetry,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 상태가 미확정인 동안 보여 주는 표시.
 *
 * 로그아웃 중에는 정리가 끝날 때까지 유지된다. 종료 정리는 서버 호출과 저장소 삭제를 포함해 눈에 띄는
 * 시간이 걸리므로, 빈 화면 대신 진행 중임을 알린다. 반대로 앱 시작 직후처럼 상태가 금방 확정되는
 * 경우에는 호출부가 아예 그리지 않는다 — 스피너가 스쳐 가는 깜빡임을 만들지 않는다.
 */
@Composable
private fun SessionProgress() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        ManyakProgressIndicator()
    }
}

/**
 * 인증 백스택. 필수 동의를 확인한 뒤 이 백스택을 통째로 교체하므로,
 * 메인에서 뒤로가기로 로그인 화면에 돌아갈 수 없다.
 */
@Composable
internal fun AuthNavDisplay() {
    val backStack = rememberNavBackStack(LoginRoute)
    val slide = rememberScreenSlideTransitions()
    NavDisplay(
        backStack = backStack,
        entryDecorators = rememberManyakEntryDecorators(),
        transitionSpec = slide.push,
        popTransitionSpec = slide.pop,
        predictivePopTransitionSpec = slide.predictivePop,
        entryProvider =
            entryProvider<NavKey> {
                entry<LoginRoute> {
                    LoginScreen(onOpenLegalDocument = { document -> backStack.push(LegalRoute(document)) })
                }
                legalEntry(backStack)
            },
    )
}

/**
 * 메인 백스택. 하단 탭 넷은 셸이 소유한 탭별 백스택 안에 있고, 셸을 두르지 않는 화면은
 * 셸 키 위에 쌓여 헤더도 하단 탭도 없이 전체 화면으로 그려진다.
 *
 * 신규 가입 회원은 셸 대신 온보딩이 루트다. 셸이 백스택에 없으니 뒤로가기로 홈에 닿지 않고, 채팅을 시작하거나
 * 간편 제작으로 갈 때 루트를 셸로 바꿔 끼운다.
 *
 * 목적지 등록을 한 자리에 모아 둬야 백스택 구조가 읽히므로 길이 제한을 두지 않는다.
 */
@Suppress("LongMethod")
@Composable
private fun MainNavDisplay(
    storyOnboardingPending: Boolean,
    viewModel: RootViewModel,
    onHomeVisibleChange: (Boolean) -> Unit,
) {
    val entryDestination by viewModel.entryDestination.collectAsStateWithLifecycle()
    val backStack = rememberNavBackStack(if (storyOnboardingPending) StoryOnboardingRoute else MainTabsRoute)
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.HOME) }
    // 홈 탭은 시작 목적지 하나뿐이라 셸이 맨 위이고 홈이 골라져 있으면 홈 화면이 보인다.
    val homeVisible = backStack.lastOrNull() == MainTabsRoute && selectedTab == MainTab.HOME
    val latestOnHomeVisibleChange by rememberUpdatedState(onHomeVisibleChange)
    DisposableEffect(homeVisible) {
        latestOnHomeVisibleChange(homeVisible)
        onDispose { latestOnHomeVisibleChange(false) }
    }
    var studioRefreshRequest by rememberSaveable { mutableStateOf(0) }
    val finishOnboarding = rememberOnboardingFinisher(backStack, storyOnboardingPending, viewModel) { selectedTab = it }
    // 알림 진입은 셸까지 걷어낸 뒤 탭을 선택하거나 상세 하나를 쌓는다.
    // 이 그래프는 회원일 때만 그려지므로 미로그인 진입은 로그인 뒤 여기서 소비된다.
    LaunchedEffect(entryDestination) {
        val destination = entryDestination ?: return@LaunchedEffect
        backStack.openExternalDestination(destination)?.let { selectedTab = it }
        if (destination == StudioRoute) studioRefreshRequest++
        viewModel.onEntryConsumed()
    }
    val openStudio: () -> Unit = {
        selectedTab = MainTab.STUDIO
        studioRefreshRequest++
    }
    val slide = rememberScreenSlideTransitions()
    NavDisplay(
        backStack = backStack,
        entryDecorators = rememberManyakEntryDecorators(),
        transitionSpec = slide.push,
        popTransitionSpec = slide.pop,
        predictivePopTransitionSpec = slide.predictivePop,
        entryProvider =
            entryProvider<NavKey> {
                storyOnboardingEntry(backStack, finishOnboarding)
                entry<MainTabsRoute> {
                    MainTabsScreen(
                        selectedTab = selectedTab,
                        studioRefreshRequest = studioRefreshRequest,
                        onSelectTab = { tab -> selectedTab = tab },
                        // 상세는 셸 위에 쌓여 헤더도 하단 탭도 없는 전체 화면이 되고, 뒤로가기는
                        // 셸이 든 선택 탭으로 그대로 돌아온다.
                        onOpenStory = { storyId -> backStack.push(StoryDetailRoute(storyId)) },
                        // 채팅 목록에서 이어가기 — 상세에서 시작한 채팅과 같은 목적지를 쌓고,
                        // 뒤로가기는 채팅 탭으로 돌아온다.
                        onOpenChat = { chatId -> backStack.push(ChatRoomRoute(chatId)) },
                        // 제작 방식을 고른 뒤 초안 ID를 정해 복원 가능한 라우트로 진입한다.
                        onCreateStory = { backStack.push(CreateMethodRoute) },
                        onEditStory = { backStack.push(StoryEditRoute(it)) },
                        onEditSubmission = { backStack.push(GeneralSubmissionRoute(it)) },
                        // 재개·복구 진입 — 레코드가 가리키는 단계까지 체인을 쌓는다.
                        onResumeCreation = { draftId, resumePoint, onServer ->
                            backStack.addCreationResumeChain(draftId, resumePoint, onServer)
                        },
                        // 마이 하위 목적지들 — 셸 위에 쌓이는 전체 화면이고 뒤로가기는 마이 탭으로 돌아온다.
                        onOpenInvite = { backStack.push(MyInviteRoute) },
                        onOpenTerms = { backStack.push(LegalRoute(LegalDocument.TERMS)) },
                        onOpenPrivacyPolicy = { backStack.push(LegalRoute(LegalDocument.PRIVACY)) },
                        onOpenFeedback = { backStack.push(MyFeedbackRoute) },
                        onOpenOpenSourceLicense = { backStack.push(MyOpenSourceLicenseRoute) },
                        onOpenWithdrawal = { backStack.push(WithdrawalRoute) },
                        onOpenCreditCharge = { backStack.push(MyCreditChargeRoute()) },
                        onOpenPersonas = { backStack.push(MyPersonasRoute) },
                        onOpenNotificationSettings = { backStack.push(NotificationSettingsRoute) },
                        onOpenNotices = { backStack.push(NoticeListRoute) },
                        onOpenNotifications = { backStack.push(NotificationInboxRoute) },
                        onOpenSearch = { backStack.push(StorySearchRoute) },
                        onOpenProfileEdit = { backStack.push(ProfileEditRoute) },
                    )
                }
                myDestinationEntries(backStack)
                noticeEntries(backStack)
                notificationInboxEntry(backStack, openStudio)
                storySearchEntry(backStack)
                storyDetailEntry(backStack, backStack.enterChat(finishOnboarding)) { selectedTab = MainTab.STUDIO }
                generalStoryEntries(backStack, openStudio)
                creationFunnelEntries(backStack) { selectedTab = MainTab.STUDIO }
                chatRoomEntry(backStack) { selectedTab = MainTab.CHAT }
                legalEntry(backStack)
            },
    )
}

/** 채팅방. 셸 없이 전체 화면으로 열리고, 메뉴의 새 채팅은 지금 방을 걷어내고 그 자리에 서며 포크는 위에 쌓인다. */
private fun EntryProviderScope<NavKey>.chatRoomEntry(
    backStack: MutableList<NavKey>,
    onSelectChatTab: () -> Unit,
) {
    entry<ChatRoomRoute> { route ->
        ChatRoomScreen(
            chatId = route.chatId,
            onBack = { backStack.pop() },
            // 지운 방이 뒤로가기로 되살아나면 안 되므로 셸까지 걷어내고 채팅 탭을 편다.
            // 상세에서 시작한 채팅이면 상세도 함께 걷힌다.
            onDeleted = {
                backStack.popToMainTabs()
                onSelectChatTab()
            },
            onReplaceChat = { chatId -> backStack.replaceTop(ChatRoomRoute(chatId)) },
            // 포크한 방은 원래 방 위에 쌓는다. 뒤로가면 원래 채팅이 그대로 있다.
            onOpenChat = { chatId -> backStack.push(ChatRoomRoute(chatId)) },
            onOpenCreditCharge = { backStack.push(MyCreditChargeRoute()) },
        )
    }
}

/** 마이 탭의 하위 목적지들. 셸 없이 전체 화면으로 열리고 뒤로가기는 마이 탭으로 돌아온다. */
private fun EntryProviderScope<NavKey>.myDestinationEntries(backStack: MutableList<NavKey>) {
    entry<MyInviteRoute> {
        InviteScreen(onBack = { backStack.pop() })
    }
    entry<MyCreditChargeRoute> { route ->
        CreditChargeScreen(
            initialTab = route.initialTab,
            onBack = { backStack.pop() },
            // 무료 충전 탭의 초대 줄은 마이의 같은 줄을 그대로 넣어 같은 목적지로 간다.
            inviteEntry = { InviteMenuItem(onClick = { backStack.push(MyInviteRoute) }) },
        )
    }
    entry<MyFeedbackRoute> {
        FeedbackScreen(onBack = { backStack.pop() })
    }
    entry<MyOpenSourceLicenseRoute> {
        OpenSourceLicenseScreen(
            librariesRes = AppR.raw.aboutlibraries,
            onBack = { backStack.pop() },
        )
    }
    entry<WithdrawalRoute> {
        WithdrawalScreen(onBack = { backStack.pop() })
    }
    entry<ProfileEditRoute> {
        ProfileEditScreen(onBack = { backStack.pop() }, onDone = { backStack.pop() })
    }
    entry<MyPersonasRoute> {
        PersonaListScreen(
            onBack = { backStack.pop() },
            onOpenCreate = { backStack.push(PersonaCreateRoute()) },
            onOpenEdit = { personaId -> backStack.push(PersonaEditRoute(personaId)) },
        )
    }
    // 생성은 관리 목록과 스토리 상세 두 곳에서 들어오고, 저장하면 들어온 화면으로 돌아간다.
    entry<PersonaCreateRoute> { route ->
        PersonaFormScreen(
            personaId = null,
            originStoryId = route.originStoryId,
            onBack = { backStack.pop() },
            onDone = { backStack.pop() },
        )
    }
    entry<PersonaEditRoute> { route ->
        PersonaFormScreen(
            personaId = route.personaId,
            originStoryId = null,
            onBack = { backStack.pop() },
            onDone = { backStack.pop() },
        )
    }
    entry<NotificationSettingsRoute> {
        NotificationSettingsScreen(
            onBack = { backStack.pop() },
            onOpenPrivacyPolicy = { backStack.push(LegalRoute(LegalDocument.PRIVACY)) },
        )
    }
}

private fun MutableList<NavKey>.addCreationResumeChain(
    draftId: String,
    resumePoint: CreationResumePoint,
    onServer: Boolean,
) {
    when (resumePoint) {
        CreationResumePoint.GeneralStep -> push(GeneralCreateRoute(draftId, resume = true))
        CreationResumePoint.KeywordStep -> push(CreateKeywordRoute(draftId, resume = true, server = onServer))
        CreationResumePoint.StorylineStep -> push(CreateStorylineRoute(draftId, resume = true, server = onServer))
        is CreationResumePoint.AdditionalInfoStep -> {
            push(CreateStorylineRoute(draftId, resume = true))
            push(CreateAdditionalInfoRoute(draftId, resumePoint.storylineIndex))
        }
    }
}

/**
 * 간편 제작 퍼널 세 단계. 셸을 두르지 않는 전체 화면이며 백스택 구조가 단계 관계를 그대로 드러낸다.
 */
private fun EntryProviderScope<NavKey>.creationFunnelEntries(
    backStack: MutableList<NavKey>,
    onSelectStudioTab: () -> Unit,
) {
    entry<CreateKeywordRoute> { route ->
        CreateKeywordScreen(
            draftId = route.draftId,
            resume = route.resume,
            server = route.server,
            onLeaveFunnel = { backStack.pop() },
            // 스토리라인 단계는 키워드 목적지를 대체한다 — 그 화면의 뒤로가기가
            // 홈 복귀(퍼널 이탈)가 되도록 한다.
            onOpenStorylineStep = {
                backStack.pop()
                backStack.push(CreateStorylineRoute(route.draftId))
            },
        )
    }
    entry<CreateStorylineRoute> { route ->
        CreateStorylineScreen(
            draftId = route.draftId,
            resume = route.resume,
            server = route.server,
            onLeaveFunnel = { backStack.pop() },
            onOpenAdditionalInfoStep = { storylineIndex ->
                backStack.push(CreateAdditionalInfoRoute(route.draftId, storylineIndex))
            },
            // 이어 갈 스토리라인이 없으면 같은 초안을 키워드 단계부터 시작한다.
            onRestartAtKeyword = { backStack.replaceTop(CreateKeywordRoute(route.draftId)) },
        )
    }
    entry<CreateAdditionalInfoRoute> { route ->
        CreateAdditionalInfoScreen(
            draftId = route.draftId,
            storylineIndex = route.storylineIndex,
            // 이탈은 퍼널 단계를 전부 걷어내고 홈으로 돌아간다. 스토리라인 단계만 pop 하면
            // 홈으로 나가려던 조작이 한 단계 뒤로 가기로 보인다.
            onLeaveFunnel = { backStack.popToMainTabs() },
            onBackToStoryline = { backStack.pop() },
            // 완성 제출 — 퍼널을 걷어내고 제작 탭을 편다. 응답은 제작 탭의 카드가 받으므로 뒤로가기로
            // 제출한 편집 화면이 되살아나지 않는다.
            onSubmitted = {
                backStack.popToMainTabs()
                onSelectStudioTab()
            },
            // 이프 부족 시트의 충전 — 초안을 저장한 퍼널을 걷어내고 그 자리에 이프 충전을 연다. 뒤로가기는
            // 초안 카드가 있는 제작 탭으로 돌아온다.
            onOpenCreditCharge = {
                backStack.popToMainTabs()
                onSelectStudioTab()
                backStack.push(MyCreditChargeRoute())
            },
        )
    }
}

/**
 * 웹이 정본인 공용 문서. 제품 백스택 양쪽에 등록해 뒤로가기가 진입한 화면으로 돌아간다.
 * 여기서 임의의 메인 목적지로 이동하는 경로는 두지 않는다.
 */
private fun EntryProviderScope<NavKey>.legalEntry(backStack: MutableList<NavKey>) {
    entry<LegalRoute> { route ->
        LegalDocumentScreen(document = route.document, onBack = { backStack.pop() })
    }
}
