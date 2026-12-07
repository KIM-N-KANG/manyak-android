package app.manyak.core.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * 앱의 모든 목적지. **라우트 정의는 이 모듈 한 곳에만 등록한다**.
 * `:feature:*` 끼리 직접 참조하지 않으므로 화면 이동은 이 모듈을 거친다.
 *
 * 라우트에는 **복원 가능한 식별자만** 싣는다. 화면이 그릴 데이터는 목적지에서 다시 얻는다 —
 * 객체를 통째로 넘기면 프로세스 재시작 복원과 딥링크에서 깨진다.
 *
 * 백스택은 이 키들의 리스트 그 자체이고 프로세스 사망 시 클래스 이름과 함께 직렬화된다.
 * 그래서 모든 키는 `NavKey` 이면서 `@Serializable` 이어야 하고, 난독화에서 이름이 살아 있어야 한다.
 */
@Serializable
data object LoginRoute : NavKey

/**
 * 하단 탭 다섯을 두르는 셸. 메인 백스택에서는 이 키 하나로 보이고, 탭 목적지들은 셸이 소유한
 * 탭별 백스택 안에만 있다.
 *
 * 셸을 두르지 않는 화면(스토리 상세·제작 퍼널·채팅 화면 등)은 이 키 위에 쌓아, 헤더와 하단 탭이
 * 두르는 범위를 백스택 구조가 그대로 드러내게 한다.
 */
@Serializable
data object MainTabsRoute : NavKey

/**
 * 신규 가입 회원의 첫 화면. 메인 백스택의 루트로만 놓이고, 채팅을 시작하거나 간편 제작으로 가면
 * 앱이 이 키를 [MainTabsRoute] 로 바꿔 끼운다. 셸 위에 쌓지 않으므로 뒤로가기로 홈에 닿지 않는다.
 */
@Serializable
data object StoryOnboardingRoute : NavKey

@Serializable
data object HomeRoute : NavKey

@Serializable
data object ChatListRoute : NavKey

@Serializable
data object StudioRoute : NavKey

@Serializable
data object ExploreRoute : NavKey

@Serializable
data object MyRoute : NavKey

/**
 * 스토리 검색. 탐색 헤더의 검색 버튼이 진입점이고 `:home` 이 화면을 소유한다. 셸 위에 쌓여 하단 탭이 없고,
 * 뒤로가기는 탐색 탭으로 돌아온다. 제출한 검색어는 화면 상태가 지키므로 라우트에 싣지 않는다.
 */
@Serializable
data object StorySearchRoute : NavKey

/**
 * 스토리 상세. 셸 없이 [MainTabsRoute] 위에 쌓이는 전체 화면이고, 홈, 탐색과 제작 목록의 카드 탭이 진입점이다.
 *
 * 규칙대로 식별자만 싣는다 — 목록 카드가 이미 그린 값을 함께 넘기지 않는다. 카드는 축소 썸네일과
 * 요약 필드만 들고 있어 히어로 원본·주요 내용·시작 설정은 어차피 조회해야 하고, 두 경로로 그린
 * 화면이 잠깐 어긋나 보인다.
 */
@Serializable
data class StoryDetailRoute(
    val storyId: String,
) : NavKey

/**
 * 퍼널 단계는 각각 목적지이며, 이 화면은 셸 없이 [MainTabsRoute] 위에 쌓인다.
 *
 * 세 단계 모두 [draftId] 를 싣는다 — 초안이 여러 개라 프로세스 재시작 뒤 어느 초안을 복원할지
 * 라우트가 알아야 한다. 새 제작은 진입할 때 새 ID 를, 초안 카드는 그 초안의 ID 를 싣는다. [resume]은 제작 탭
 * 카드로 이어서 연 경우라, 그 초안을 찾지 못했을 때만 새로 시작한다고 알린다. [server]는 같은 ID 의 기기 안 카드와
 * 따로 보이던 서버 초안 카드로 연 경우다.
 */
@Serializable
data class CreateKeywordRoute(
    val draftId: String,
    val resume: Boolean = false,
    val server: Boolean = false,
) : NavKey

@Serializable
data object CreateMethodRoute : NavKey

/** [resume]은 제작 탭 카드로 이어서 연 경우다. 그 초안이 없으면 새로 시작한다고 알린다. */
@Serializable
data class GeneralCreateRoute(
    val draftId: String,
    val resume: Boolean = false,
) : NavKey

@Serializable
data class GeneralSubmissionRoute(
    val submissionId: String,
) : NavKey

@Serializable
data class StoryEditRoute(
    val storyId: String,
) : NavKey

/** 스토리라인 선택 단계. 키워드 목적지를 대체해 뒤로가기가 곧 퍼널 이탈이다. */
@Serializable
data class CreateStorylineRoute(
    val draftId: String,
    val resume: Boolean = false,
    val server: Boolean = false,
) : NavKey

/**
 * 추가 정보 단계. 라우트에 식별자만 싣는 규칙에 따라 선택한 스토리라인의 순번만 담고,
 * 화면이 그릴 스토리라인 본문·추천 정보는 목적지에서 다시 얻는다.
 */
@Serializable
data class CreateAdditionalInfoRoute(
    val draftId: String,
    val storylineIndex: Int,
) : NavKey

/**
 * 채팅방. 셸 없이 [MainTabsRoute] 위에 쌓이는 전체 화면이다.
 * 규칙대로 식별자만 싣고, 화면이 그릴 제목·프롤로그·턴 이력은 목적지에서 상세 조회로 얻는다.
 */
@Serializable
data class ChatRoomRoute(
    val chatId: String,
) : NavKey

/**
 * 마이 탭의 하위 목적지들. 셸 없이 [MainTabsRoute] 위에 쌓이는 전체 화면이고,
 * 뒤로가기는 마이 탭으로 돌아온다.
 */
@Serializable
data object MyInviteRoute : NavKey

/** [initialTab] 은 처음 열 탭만 정한다. 이후 탭 전환은 화면 상태라 라우트에 다시 쓰지 않는다. */
@Serializable
data class MyCreditChargeRoute(
    val initialTab: CreditChargeInitialTab = CreditChargeInitialTab.PURCHASE,
) : NavKey

/** 이프 충전을 처음 열 탭. 딥링크의 `tab` 값과 같은 세 가지다. */
@Serializable
enum class CreditChargeInitialTab {
    PURCHASE,
    FREE,
    HISTORY,
}

@Serializable
data object MyFeedbackRoute : NavKey

@Serializable
data object MyOpenSourceLicenseRoute : NavKey

@Serializable
data object WithdrawalRoute : NavKey

/** 프로필 수정. 마이의 프로필 영역이 진입점이다. */
@Serializable
data object ProfileEditRoute : NavKey

/** 페르소나 관리 목록. 마이의 페르소나 섹션이 진입점이다. */
@Serializable
data object MyPersonasRoute : NavKey

/**
 * 페르소나 생성. 스토리 상세에서 왔으면 [originStoryId] 에 그 스토리를 싣는다. 만든 뒤 돌아간 상세가 새
 * 페르소나를 미리 선택하려면 생성 화면이 출발 스토리를 알아야 한다.
 */
@Serializable
data class PersonaCreateRoute(
    val originStoryId: String? = null,
) : NavKey

@Serializable
data class PersonaEditRoute(
    val personaId: String,
) : NavKey

/** 알림 수신 동의 설정. 마이 알림 섹션이 진입점이고 `:notification` 이 화면을 소유한다. */
@Serializable
data object NotificationSettingsRoute : NavKey

/**
 * 공지사항 목록. 홈·채팅·제작 헤더의 종 버튼과 마이 알림 섹션이 진입점이고 `:notice` 가 화면을 소유한다.
 * 셸 없이 [MainTabsRoute] 위에 쌓여 뒤로가기는 들어온 탭으로 돌아온다.
 */
@Serializable
data object NoticeListRoute : NavKey

/**
 * 공지 상세. 목록 줄과 공지 게시 푸시의 `https://manyak.app/notices/{noticeId}` 가 진입점이다.
 * 푸시로 바로 열 때는 [NoticeListRoute] 를 먼저 쌓아 뒤로가기가 목록으로 가게 한다.
 */
@Serializable
data class NoticeDetailRoute(
    val noticeId: String,
) : NavKey

/**
 * 웹이 정본인 공용 문서. **제품 백스택 밖에 두고 양쪽 백스택 모두에 등록해** 인증 상태와 무관하게 연다.
 * 뒤로가기는 진입한 화면으로 돌아가고, 여기서 임의의 메인 목적지로 이동하는 경로는 두지 않는다.
 */
@Serializable
data class LegalRoute(
    val document: LegalDocument,
) : NavKey

enum class LegalDocument {
    TERMS,
    PRIVACY,
}

@Serializable
data object NotificationInboxRoute : NavKey
