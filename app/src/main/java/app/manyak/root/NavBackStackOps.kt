package app.manyak.root

import androidx.navigation3.runtime.NavKey
import app.manyak.core.navigation.MainTabsRoute
import app.manyak.core.navigation.NoticeDetailRoute
import app.manyak.core.navigation.NoticeListRoute
import app.manyak.core.navigation.StudioRoute

/** 연타로 같은 목적지가 두 번 쌓이지 않는다. 같은 키가 스택에 두 번 있어야 하는 흐름은 없다. */
internal fun MutableList<NavKey>.push(key: NavKey) {
    if (key !in this) add(key)
}

/** 루트는 걷어내지 않는다 — 뒤로가기 연타가 빈 백스택을 만들면 NavDisplay 가 죽는다. */
internal fun MutableList<NavKey>.pop() {
    if (size > 1) removeAt(lastIndex)
}

/** 한 번 쓰고 끝나는 퍼널 단계를 모두 걷어내 셸만 남긴다. */
internal fun MutableList<NavKey>.popToMainTabs() {
    while (size > 1 && lastOrNull() != MainTabsRoute) removeLastOrNull()
}

/** 맨 위 목적지를 바꿔 끼운다. 채팅방에서 새 채팅이나 포크를 만들면 지운 방처럼 뒤로가기로 되돌아가지 않는다. */
internal fun MutableList<NavKey>.replaceTop(key: NavKey) {
    if (isNotEmpty()) this[lastIndex] = key
}

/** 탭 목적지는 셸 위에 쌓지 않고 기존 탭을 선택한다. 공지 상세는 목록을 먼저 쌓아 뒤로가기가 목록으로 가게 한다. */
internal fun MutableList<NavKey>.openExternalDestination(destination: NavKey): MainTab? {
    popToMainTabs()
    return when (destination) {
        StudioRoute -> MainTab.STUDIO
        MainTabsRoute -> MainTab.HOME
        is NoticeDetailRoute -> {
            push(NoticeListRoute)
            push(destination)
            null
        }
        else -> {
            push(destination)
            null
        }
    }
}
