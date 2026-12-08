package app.manyak.root

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import app.manyak.chat.list.presentation.ChatListScreen
import app.manyak.common.entity.story.CreationResumePoint
import app.manyak.core.navigation.ChatListRoute
import app.manyak.core.navigation.ExploreRoute
import app.manyak.core.navigation.HomeRoute
import app.manyak.core.navigation.MyRoute
import app.manyak.core.navigation.StudioRoute
import app.manyak.designsystem.component.ManyakBrandHeader
import app.manyak.designsystem.component.ManyakNavigationBar
import app.manyak.designsystem.component.ManyakNavigationItem
import app.manyak.designsystem.component.ManyakSectionHeader
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.home.explore.presentation.ExploreScreen
import app.manyak.home.presentation.HomeScreen
import app.manyak.home.search.presentation.StorySearchHeaderButton
import app.manyak.my.profile.presentation.MyScreen
import app.manyak.notice.presentation.NoticeUnreadIntent
import app.manyak.notice.presentation.NoticeUnreadViewModel
import app.manyak.notification.inbox.presentation.NotificationHeaderButton
import app.manyak.notification.inbox.presentation.NotificationUnreadViewModel
import app.manyak.studio.presentation.StudioScreen

/**
 * 하단 탭 다섯을 두르는 셸. 헤더와 하단 바를 여기서만 그리고, 탭 화면에는 chrome 이 차지한 여백만 넘긴다.
 *
 * **탭마다 백스택을 따로 소유한다.** 탭을 옮겨도 떠난 탭의 백스택과 그에 묶인 상태가 남아 있어,
 * 돌아왔을 때 스크롤 위치와 목록 상태가 유지된다. 탭 전환 자체는 어느 백스택을 그릴지 고르는 일이라
 * 이력에 쌓이지 않는다.
 */
@Composable
@Suppress("LongParameterList", "LongMethod")
internal fun MainTabsScreen(
    selectedTab: MainTab,
    studioRefreshRequest: Int,
    onSelectTab: (MainTab) -> Unit,
    onOpenStory: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onCreateStory: () -> Unit,
    onEditStory: (String) -> Unit,
    onEditSubmission: (String) -> Unit,
    onResumeCreation: (draftId: String, CreationResumePoint, onServer: Boolean) -> Unit,
    onOpenInvite: () -> Unit,
    onOpenTerms: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onOpenFeedback: () -> Unit,
    onOpenOpenSourceLicense: () -> Unit,
    onOpenWithdrawal: () -> Unit,
    onOpenCreditCharge: () -> Unit,
    onOpenPersonas: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenNotices: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenProfileEdit: () -> Unit,
    modifier: Modifier = Modifier,
    noticeUnreadViewModel: NoticeUnreadViewModel = hiltViewModel(),
    notificationUnreadViewModel: NotificationUnreadViewModel = hiltViewModel(),
) {
    val backStacks = rememberTabBackStacks()
    // 다른 탭에서 탐색 탭으로 들어올 때마다 오른다. 탐색은 이 값이 바뀔 때만 새로 섞고, 상세에서 돌아오거나
    // 탐색 탭을 다시 누를 때는 보던 순서를 남긴다.
    var exploreEntryRequest by rememberSaveable { mutableIntStateOf(0) }
    val unreadNotifications by notificationUnreadViewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(notificationUnreadViewModel) {
        notificationUnreadViewModel.onIntent(Unit)
        onPauseOrDispose {}
    }
    // 마이의 공지 배지는 서버 알림의 읽음과 별개로 기기 읽음 기록을 사용한다.
    val hasUnreadNotice by noticeUnreadViewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(noticeUnreadViewModel) {
        noticeUnreadViewModel.onIntent(NoticeUnreadIntent.Refresh)
        onPauseOrDispose {}
    }

    Scaffold(
        modifier = modifier,
        containerColor = ManyakTheme.colors.surface,
        // 마이 헤더에는 알림함 진입점을 두지 않는다.
        topBar = {
            val notificationButton: @Composable RowScope.() -> Unit = {
                NotificationHeaderButton(hasUnread = unreadNotifications.total > 0, onClick = onOpenNotifications)
            }
            when (selectedTab) {
                MainTab.HOME -> ManyakBrandHeader(actions = notificationButton)
                MainTab.EXPLORE ->
                    ManyakSectionHeader(titleRes = selectedTab.nameRes) {
                        StorySearchHeaderButton(onClick = onOpenSearch)
                        notificationButton()
                    }
                MainTab.MY -> ManyakSectionHeader(titleRes = selectedTab.nameRes)
                else -> ManyakSectionHeader(titleRes = selectedTab.nameRes, actions = notificationButton)
            }
        },
        bottomBar = {
            MainTabsBar(
                selectedTab = selectedTab,
                // 이미 선택된 탭을 다시 누르면 그 탭의 시작 목적지로 되돌린다.
                onSelectTab = { tab ->
                    if (tab == selectedTab) {
                        backStacks.getValue(tab).popToStart()
                    } else {
                        if (tab == MainTab.EXPLORE) exploreEntryRequest++
                        onSelectTab(tab)
                    }
                },
            )
        },
    ) { innerPadding ->
        MainTabsContent(
            selectedTab = selectedTab,
            studioRefreshRequest = studioRefreshRequest,
            exploreEntryRequest = exploreEntryRequest,
            backStacks = backStacks,
            contentPadding = innerPadding,
            onLeaveTab = { onSelectTab(MainTab.HOME) },
            onOpenStory = onOpenStory,
            onOpenChat = onOpenChat,
            onCreateStory = onCreateStory,
            onEditStory = onEditStory,
            onEditSubmission = onEditSubmission,
            onResumeCreation = onResumeCreation,
            onOpenInvite = onOpenInvite,
            onOpenTerms = onOpenTerms,
            onOpenPrivacyPolicy = onOpenPrivacyPolicy,
            onOpenFeedback = onOpenFeedback,
            onOpenOpenSourceLicense = onOpenOpenSourceLicense,
            onOpenWithdrawal = onOpenWithdrawal,
            onOpenCreditCharge = onOpenCreditCharge,
            onOpenPersonas = onOpenPersonas,
            onOpenNotificationSettings = onOpenNotificationSettings,
            onOpenNotices = onOpenNotices,
            onOpenProfileEdit = onOpenProfileEdit,
            hasUnreadNotice = hasUnreadNotice.hasUnread,
        )
    }
}

@Composable
private fun MainTabsBar(
    selectedTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
) {
    ManyakNavigationBar(
        items =
            MainTab.entries.map { tab ->
                ManyakNavigationItem(
                    selectedIconRes = tab.selectedIconRes,
                    unselectedIconRes = tab.unselectedIconRes,
                    nameRes = tab.nameRes,
                    selected = tab == selectedTab,
                    onSelect = { onSelectTab(tab) },
                )
            },
    )
}

/**
 * 홈이 아닌 탭에서는 홈의 시작 목적지를 밑에 깔아 둔다. 뒤로가기가 방문 순서를 거슬러 오르지 않고
 * 홈으로 한 번에 돌아오는 것이 여기서 나오고, 홈 탭에서는 밑에 아무것도 없어 앱을 벗어난다.
 */
@Composable
@Suppress("LongParameterList", "LongMethod")
private fun MainTabsContent(
    selectedTab: MainTab,
    studioRefreshRequest: Int,
    exploreEntryRequest: Int,
    backStacks: Map<MainTab, NavBackStack<NavKey>>,
    contentPadding: PaddingValues,
    onLeaveTab: () -> Unit,
    onOpenStory: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onCreateStory: () -> Unit,
    onEditStory: (String) -> Unit,
    onEditSubmission: (String) -> Unit,
    onResumeCreation: (draftId: String, CreationResumePoint, onServer: Boolean) -> Unit,
    onOpenInvite: () -> Unit,
    onOpenTerms: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onOpenFeedback: () -> Unit,
    onOpenOpenSourceLicense: () -> Unit,
    onOpenWithdrawal: () -> Unit,
    onOpenCreditCharge: () -> Unit,
    onOpenPersonas: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenNotices: () -> Unit,
    onOpenProfileEdit: () -> Unit,
    hasUnreadNotice: Boolean,
) {
    // 목적지는 백스택이 바뀔 때만 다시 만들어지므로, 그 사이에 바뀌는 여백을 값으로 붙잡으면 오래된 값이
    // 화면에 남는다. 상태로 넘겨 화면이 그릴 때마다 현재 값을 읽게 한다.
    val padding = rememberUpdatedState(contentPadding)
    val studioRefresh = rememberUpdatedState(studioRefreshRequest)
    val exploreEntry = rememberUpdatedState(exploreEntryRequest)
    val unreadNotice = rememberUpdatedState(hasUnreadNotice)
    val screenTransition = rememberTabCrossfade()

    val homeEntries =
        rememberTabEntries(MainTab.HOME, backStacks) {
            entry<HomeRoute> {
                HomeScreen(
                    contentPadding = padding.value,
                    onOpenStory = onOpenStory,
                    onOpenTerms = onOpenTerms,
                    onOpenPrivacyPolicy = onOpenPrivacyPolicy,
                )
            }
        }
    val chatEntries =
        rememberTabEntries(MainTab.CHAT, backStacks) {
            entry<ChatListRoute> {
                ChatListScreen(contentPadding = padding.value, onOpenChat = onOpenChat)
            }
        }
    val studioEntries =
        rememberTabEntries(MainTab.STUDIO, backStacks) {
            entry<StudioRoute> {
                StudioScreen(
                    refreshRequest = studioRefresh.value,
                    contentPadding = padding.value,
                    onOpenStory = onOpenStory,
                    onCreateStory = onCreateStory,
                    onEditStory = onEditStory,
                    onEditSubmission = onEditSubmission,
                    onResumeCreation = onResumeCreation,
                    onOpenHome = onLeaveTab,
                )
            }
        }
    val exploreEntries =
        rememberTabEntries(MainTab.EXPLORE, backStacks) {
            entry<ExploreRoute> {
                ExploreScreen(
                    contentPadding = padding.value,
                    entryRequest = exploreEntry.value,
                    onOpenStory = onOpenStory,
                )
            }
        }
    val myEntries =
        rememberTabEntries(MainTab.MY, backStacks) {
            entry<MyRoute> {
                MyScreen(
                    contentPadding = padding.value,
                    onOpenInvite = onOpenInvite,
                    onOpenTerms = onOpenTerms,
                    onOpenPrivacyPolicy = onOpenPrivacyPolicy,
                    onOpenFeedback = onOpenFeedback,
                    onOpenOpenSourceLicense = onOpenOpenSourceLicense,
                    onOpenWithdrawal = onOpenWithdrawal,
                    onOpenCreditCharge = onOpenCreditCharge,
                    onOpenPersonas = onOpenPersonas,
                    onOpenNotificationSettings = onOpenNotificationSettings,
                    onOpenNotices = onOpenNotices,
                    onOpenProfileEdit = onOpenProfileEdit,
                    hasUnreadNotice = unreadNotice.value,
                )
            }
        }

    val entries =
        when (selectedTab) {
            MainTab.HOME -> homeEntries
            MainTab.CHAT -> homeEntries.take(1) + chatEntries
            MainTab.STUDIO -> homeEntries.take(1) + studioEntries
            MainTab.EXPLORE -> homeEntries.take(1) + exploreEntries
            MainTab.MY -> homeEntries.take(1) + myEntries
        }

    NavDisplay(
        entries = entries,
        transitionSpec = screenTransition,
        popTransitionSpec = screenTransition,
        // 탭 밑으로 떨어지는 예측형 뒤로가기도 탭 전환이므로 같은 페이드다.
        predictivePopTransitionSpec = { screenTransition() },
        onBack = {
            val backStack = backStacks.getValue(selectedTab)
            if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) else onLeaveTab()
        },
    )
}

/** 탭마다 백스택과 등록할 목적지만 다르고 데코레이터는 같으므로, 그 배선은 여기 한 곳에만 둔다. */
@Composable
private fun rememberTabEntries(
    tab: MainTab,
    backStacks: Map<MainTab, NavBackStack<NavKey>>,
    builder: EntryProviderScope<NavKey>.() -> Unit,
): List<NavEntry<NavKey>> =
    rememberDecoratedNavEntries(
        backStack = backStacks.getValue(tab),
        entryDecorators = rememberManyakTabEntryDecorators(tabKey = "app.manyak.root.MainTab.${tab.name}"),
        entryProvider = entryProvider(builder = builder),
    )

@Composable
private fun rememberTabBackStacks(): Map<MainTab, NavBackStack<NavKey>> {
    val home = rememberNavBackStack(HomeRoute)
    val chat = rememberNavBackStack(ChatListRoute)
    val studio = rememberNavBackStack(StudioRoute)
    val explore = rememberNavBackStack(ExploreRoute)
    val my = rememberNavBackStack(MyRoute)
    return remember(home, chat, studio, explore, my) {
        mapOf(
            MainTab.HOME to home,
            MainTab.CHAT to chat,
            MainTab.STUDIO to studio,
            MainTab.EXPLORE to explore,
            MainTab.MY to my,
        )
    }
}

/** 탭 안에 하위 목적지가 없는 동안에는 아무 일도 일어나지 않는다. */
private fun NavBackStack<NavKey>.popToStart() {
    while (size > 1) removeAt(lastIndex)
}
