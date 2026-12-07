package app.manyak.analytics.entity

import app.manyak.common.entity.auth.AuthProvider
import app.manyak.common.entity.story.CreateTutorialStage

/**
 * 이벤트 카탈로그. 이름과 프로퍼티는 웹과 같은 공통 계약을 쓰고, 값을 이름에 넣지 않는다.
 *
 * `screen_name` 은 이름의 두 번째 토큰이다 — 웹 `deriveScreenName` 과 같은 규칙이라 대시보드가
 * 플랫폼을 가르지 않고 같은 필터를 쓴다.
 */
sealed class AnalyticsEvent(
    val name: String,
    val properties: Map<String, Any?> = emptyMap(),
) {
    val screenName: String get() = name.split('_').getOrElse(1) { name }

    // login
    data object LoginViewed : AnalyticsEvent("client_login_viewed")

    data class LoginProviderButtonClicked(
        val provider: AuthProvider,
    ) : AnalyticsEvent("client_login_${provider.wireName}Button_clicked")

    data class LoginOauthErrorShown(
        val errorCode: String,
        val provider: AuthProvider,
    ) : AnalyticsEvent(
            "client_login_oauthError_shown",
            mapOf("error_code" to errorCode, "provider" to provider.wireName),
        )

    // storyList — 홈 탭(original)·스튜디오 탭(created)
    data class StoryListViewed(
        val section: StoryListSection,
    ) : AnalyticsEvent("client_storyList_viewed", mapOf("section" to section.wire))

    data class StoryListCreateButtonClicked(
        val source: CreateButtonSource,
    ) : AnalyticsEvent("client_storyList_createButton_clicked", mapOf("source" to source.wire))

    data class StoryCardClicked(
        val storyId: String,
        val position: Int?,
        val section: StoryListSection,
    ) : AnalyticsEvent(
            "client_storyList_storyCard_clicked",
            mapOf("story_id" to storyId, "position" to position, "section" to section.wire),
        )

    data class StoryCardImpressed(
        val storyId: String,
        val position: Int?,
        val section: StoryListSection,
    ) : AnalyticsEvent(
            "client_storyList_storyCard_impressed",
            mapOf("story_id" to storyId, "position" to position, "section" to section.wire),
        )

    data class StoryOptionsOpened(
        val storyId: String,
    ) : AnalyticsEvent("client_storyList_storyOptions_opened", mapOf("story_id" to storyId))

    data class SubmissionCardClicked(
        val submissionId: String,
        val status: String,
        val action: String,
    ) : AnalyticsEvent(
            "client_storyList_submissionCard_clicked",
            mapOf("submission_id" to submissionId, "status" to status, "action" to action),
        )

    data class StoryListStoryDeleted(
        val storyId: String,
    ) : AnalyticsEvent("client_storyList_story_deleted", mapOf("story_id" to storyId))

    data class StoryListLoadErrorShown(
        val section: StoryListSection,
    ) : AnalyticsEvent("client_storyList_loadError_shown", mapOf("section" to section.wire))

    // storyCreate
    data class StoryCreateMethodSelected(
        val method: String,
    ) : AnalyticsEvent("client_storyCreate_methodOption_selected", mapOf("method" to method))

    data object GeneralCreateViewed : AnalyticsEvent("client_generalCreate_viewed")

    data class GeneralCreateCompleted(
        val submissionId: String,
        val startSettingCount: Int,
        val endingCount: Int,
        val mainEventCount: Int,
        val imageCount: Int,
    ) : AnalyticsEvent(
            "client_generalCreate_completed",
            mapOf(
                "submission_id" to submissionId,
                "start_setting_count" to startSettingCount,
                "ending_count" to endingCount,
                "main_event_count" to mainEventCount,
                "image_count" to imageCount,
            ),
        )

    data class GeneralCreateRegisterErrorShown(
        val status: Int,
    ) : AnalyticsEvent("client_generalCreate_registerError_shown", mapOf("status" to status))

    data class GeneralCreateReviewResultShown(
        val submissionId: String,
        val result: String,
    ) : AnalyticsEvent(
            "client_generalCreate_reviewResult_shown",
            mapOf("submission_id" to submissionId, "result" to result),
        )

    data class StoryEditViewed(
        val storyId: String,
    ) : AnalyticsEvent("client_storyEdit_viewed", mapOf("story_id" to storyId))

    data class StoryEditCompleted(
        val storyId: String,
    ) : AnalyticsEvent("client_storyEdit_completed", mapOf("story_id" to storyId))

    data object StoryCreateViewed : AnalyticsEvent("client_storyCreate_viewed")

    data class StoryCreateStepViewed(
        val step: CreateStep,
    ) : AnalyticsEvent(
            "client_storyCreate_step_viewed",
            mapOf("step_name" to step.stepName, "step_number" to step.number),
        )

    data class TagCategorySelected(
        val from: String,
        val to: String,
        val forward: Boolean,
    ) : AnalyticsEvent(
            "client_storyCreate_tagCategory_selected",
            mapOf(
                "from_category" to from,
                "to_category" to to,
                "direction" to if (forward) "forward" else "backward",
            ),
        )

    data class AddTagSubmitted(
        val category: String,
    ) : AnalyticsEvent("client_storyCreate_addTag_submitted", mapOf("category" to category))

    data object StoryGenerationRequested : AnalyticsEvent("client_storyCreate_storyGeneration_requested")

    data class StorylineOptionSelected(
        val creationId: String,
        val position: Int,
    ) : AnalyticsEvent(
            "client_storyCreate_storylineOption_selected",
            mapOf("creation_id" to creationId, "position" to position),
        )

    data class SelectedTagsButtonClicked(
        val creationId: String,
    ) : AnalyticsEvent("client_storyCreate_selectedTagsButton_clicked", mapOf("creation_id" to creationId))

    data class RegenerateStorylineButtonClicked(
        val creationId: String,
    ) : AnalyticsEvent("client_storyCreate_regenerateButton_clicked", mapOf("creation_id" to creationId))

    data class StorylineTabSelected(
        val creationId: String,
        val position: Int,
    ) : AnalyticsEvent(
            "client_storyCreate_storylineTab_selected",
            mapOf("creation_id" to creationId, "position" to position),
        )

    data class StorylineRatingClicked(
        val storylineId: Long,
        val rating: String,
        val active: Boolean,
    ) : AnalyticsEvent(
            "client_storyCreate_storylineRating_clicked",
            mapOf("storyline_id" to storylineId.toString(), "rating" to rating, "active" to active),
        )

    data object BackToStorylineButtonClicked : AnalyticsEvent("client_storyCreate_backToStorylineButton_clicked")

    data class RecommendedInfoClicked(
        val selected: Boolean,
    ) : AnalyticsEvent("client_storyCreate_recommendedInfo_clicked", mapOf("selected" to selected))

    data object AdditionalInfoAddButtonClicked : AnalyticsEvent("client_storyCreate_additionalInfoAddButton_clicked")

    data object AdditionalInfoRemoveButtonClicked :
        AnalyticsEvent("client_storyCreate_additionalInfoRemoveButton_clicked")

    data class StoryCompletionRequested(
        val creationId: String,
    ) : AnalyticsEvent("client_storyCreate_storyCompletion_requested", mapOf("creation_id" to creationId))

    data class CompleteErrorShown(
        val stage: CompletionStage,
    ) : AnalyticsEvent("client_storyCreate_completeError_shown", mapOf("stage" to stage.wire))

    data class DraftSaved(
        val step: CreateStep,
    ) : AnalyticsEvent("client_storyCreate_draftSaved", mapOf("step" to step.draftName))

    data class ContinueBannerShown(
        val stage: PendingCreationStage,
    ) : AnalyticsEvent("client_storyCreate_continueBanner_shown", mapOf("stage" to stage.name))

    data class ContinueBannerClicked(
        val stage: PendingCreationStage,
    ) : AnalyticsEvent("client_storyCreate_continueBanner_clicked", mapOf("stage" to stage.name))

    data class CreateExitButtonClicked(
        val step: CreateStep,
    ) : AnalyticsEvent(
            "client_storyCreate_exitButton_clicked",
            mapOf("step_name" to step.stepName, "step_number" to step.number),
        )

    data class StoryCreateCompleted(
        val storyId: String,
    ) : AnalyticsEvent("client_storyCreate_completed", mapOf("story_id" to storyId))

    // 간편 제작 첫 진입 안내. 마지막 단계는 제작 탭에서 열지만 같은 storyCreate 이름을 쓴다.
    data class CreateTutorialStepViewed(
        val stage: CreateTutorialStage,
    ) : AnalyticsEvent("client_storyCreate_tutorialStep_viewed", mapOf("stage" to stage.wire))

    /** 첫 단계의 "건너뛰기"와 뒤로가기. */
    data class CreateTutorialSkipButtonClicked(
        val stage: CreateTutorialStage,
    ) : AnalyticsEvent("client_storyCreate_tutorialSkipButton_clicked", mapOf("stage" to stage.wire))

    /** 마지막 단계를 버튼이나 뒤로가기로 닫았다. 뒤로가기는 닫기와 같다. */
    data class CreateTutorialCompleted(
        val toOriginals: Boolean,
    ) : AnalyticsEvent(
            "client_storyCreate_tutorial_completed",
            mapOf("action" to if (toOriginals) "originals" else "close"),
        )

    // storyOnboarding — 신규 가입 첫 화면. position 은 오리지널 목록 안의 0부터 센 순번이다.
    data object StoryOnboardingViewed : AnalyticsEvent("client_storyOnboarding_viewed")

    data class StoryOnboardingCardImpressed(
        val storyId: String,
        val position: Int,
    ) : AnalyticsEvent(
            "client_storyOnboarding_storyCard_impressed",
            mapOf("story_id" to storyId, "position" to position),
        )

    data class StoryOnboardingDetailClicked(
        val storyId: String,
        val position: Int,
        val source: StoryOnboardingDetailSource,
    ) : AnalyticsEvent(
            "client_storyOnboarding_detailButton_clicked",
            mapOf("story_id" to storyId, "position" to position, "source" to source.wire),
        )

    /** [browsedCount] 는 이번 진입에서 가운데에 1초 이상 둔 서로 다른 스토리 수다. */
    data class StoryOnboardingChatStartClicked(
        val storyId: String,
        val position: Int,
        val browsedCount: Int,
    ) : AnalyticsEvent(
            "client_storyOnboarding_chatStartButton_clicked",
            mapOf("story_id" to storyId, "position" to position, "browsed_count" to browsedCount),
        )

    data class StoryOnboardingChatStartErrorShown(
        val storyId: String,
    ) : AnalyticsEvent("client_storyOnboarding_chatStartError_shown", mapOf("story_id" to storyId))

    data class StoryOnboardingCreateClicked(
        val browsedCount: Int,
    ) : AnalyticsEvent("client_storyOnboarding_createButton_clicked", mapOf("browsed_count" to browsedCount))

    data object StoryOnboardingLoadErrorShown : AnalyticsEvent("client_storyOnboarding_loadError_shown")

    /** 온보딩을 벗어났다. 채팅은 생성에 성공했을 때만 보내 버튼 클릭과 실제 시작을 가른다. */
    data class StoryOnboardingCompleted(
        val action: StoryOnboardingAction,
        val source: StoryOnboardingChatSource? = null,
        val storyId: String? = null,
        val chatId: String? = null,
    ) : AnalyticsEvent(
            "client_storyOnboarding_completed",
            mapOf(
                "action" to action.wire,
                "source" to source?.wire,
                "story_id" to storyId,
                "chat_id" to chatId,
            ),
        )

    // storyDetail
    data class StoryDetailViewed(
        val storyId: String,
    ) : AnalyticsEvent("client_storyDetail_viewed", mapOf("story_id" to storyId))

    data class ChatStartButtonClicked(
        val storyId: String,
        val personaType: PersonaType,
    ) : AnalyticsEvent(
            "client_storyDetail_chatStartButton_clicked",
            mapOf("story_id" to storyId, "persona_type" to personaType.wire),
        )

    data class PersonaSelected(
        val storyId: String,
        val personaType: PersonaType,
    ) : AnalyticsEvent(
            "client_storyDetail_persona_selected",
            mapOf("story_id" to storyId, "persona_type" to personaType.wire),
        )

    data class PersonaCreateButtonClicked(
        val storyId: String,
    ) : AnalyticsEvent("client_storyDetail_personaCreateButton_clicked", mapOf("story_id" to storyId))

    data class ThumbnailClicked(
        val storyId: String,
    ) : AnalyticsEvent("client_storyDetail_thumbnail_clicked", mapOf("story_id" to storyId))

    data class StoryDetailCharacterImageClicked(
        val storyId: String,
    ) : AnalyticsEvent("client_storyDetail_characterImage_clicked", mapOf("story_id" to storyId))

    data class StartSettingSelected(
        val storyId: String,
        val startSettingId: String,
    ) : AnalyticsEvent(
            "client_storyDetail_startSetting_selected",
            mapOf("story_id" to storyId, "start_setting_id" to startSettingId),
        )

    data class StoryDetailStoryDeleted(
        val storyId: String,
    ) : AnalyticsEvent("client_storyDetail_story_deleted", mapOf("story_id" to storyId))

    // chatList
    data object ChatListViewed : AnalyticsEvent("client_chatList_viewed")

    data class ChatCardClicked(
        val chatId: String,
        val position: Int?,
    ) : AnalyticsEvent("client_chatList_chatCard_clicked", mapOf("chat_id" to chatId, "position" to position))

    data class ChatCardImpressed(
        val chatId: String,
        val position: Int?,
    ) : AnalyticsEvent("client_chatList_chatCard_impressed", mapOf("chat_id" to chatId, "position" to position))

    data class ChatOptionsOpened(
        val chatId: String,
    ) : AnalyticsEvent("client_chatList_chatOptions_opened", mapOf("chat_id" to chatId))

    data class ChatListChatDeleted(
        val chatId: String,
    ) : AnalyticsEvent("client_chatList_chat_deleted", mapOf("chat_id" to chatId))

    data object ChatListLoadErrorShown : AnalyticsEvent("client_chatList_loadError_shown")

    // chat
    data class ChatViewed(
        val chatId: String,
    ) : AnalyticsEvent("client_chat_viewed", mapOf("chat_id" to chatId))

    data class ChatCharacterImageClicked(
        val chatId: String,
    ) : AnalyticsEvent("client_chat_characterImage_clicked", mapOf("chat_id" to chatId))

    /** 채팅 메뉴의 공유하기(발급 시도). [turnNumber] 는 발급 시점의 진행 턴 수다. */
    data class ChatShareButtonClicked(
        val chatId: String,
        val turnNumber: Int,
    ) : AnalyticsEvent(
            "client_chat_shareButton_clicked",
            mapOf("chat_id" to chatId, "turn_number" to turnNumber),
        )

    data class ChatInputModeSelected(
        val chatId: String,
        val mode: String,
    ) : AnalyticsEvent("client_chat_inputMode_selected", mapOf("chat_id" to chatId, "mode" to mode))

    data class ChoicesToggleClicked(
        val chatId: String,
        val enabled: Boolean,
    ) : AnalyticsEvent("client_chat_choicesToggle_clicked", mapOf("chat_id" to chatId, "enabled" to enabled))

    data class MessageInputSubmitted(
        val chatId: String,
        val turnNumber: Int,
        val inputMode: MessageInputMode,
    ) : AnalyticsEvent(
            "client_chat_messageInput_submitted",
            mapOf("chat_id" to chatId, "turn_number" to turnNumber, "input_mode" to inputMode.wire),
        )

    data class SituationInsertButtonClicked(
        val chatId: String,
    ) : AnalyticsEvent("client_chat_situationInsertButton_clicked", mapOf("chat_id" to chatId))

    data class AddBlockButtonClicked(
        val chatId: String,
        val blockType: String,
    ) : AnalyticsEvent("client_chat_addBlockButton_clicked", mapOf("chat_id" to chatId, "block_type" to blockType))

    data class RemoveBlockButtonClicked(
        val chatId: String,
        val blockType: String,
    ) : AnalyticsEvent(
            "client_chat_removeBlockButton_clicked",
            mapOf("chat_id" to chatId, "block_type" to blockType),
        )

    data class ChoiceOptionSelected(
        val chatId: String,
        val turnNumber: Int,
        val position: Int,
    ) : AnalyticsEvent(
            "client_chat_choiceOption_selected",
            mapOf("chat_id" to chatId, "turn_number" to turnNumber, "position" to position),
        )

    data class ChoiceFillButtonClicked(
        val chatId: String,
        val turnNumber: Int,
        val position: Int,
    ) : AnalyticsEvent(
            "client_chat_choiceFillButton_clicked",
            mapOf("chat_id" to chatId, "turn_number" to turnNumber, "position" to position),
        )

    data class RegenerateTurnButtonClicked(
        val chatId: String,
        val turnNumber: Int,
    ) : AnalyticsEvent("client_chat_regenerateButton_clicked", mapOf("chat_id" to chatId, "turn_number" to turnNumber))

    /** 사용자 입력의 입력 수정 버튼. 편집기를 여는 클릭이며 [turnNumber] 는 고칠 턴의 번호다. */
    data class ChatEditButtonClicked(
        val chatId: String,
        val turnNumber: Int,
    ) : AnalyticsEvent("client_chat_editButton_clicked", mapOf("chat_id" to chatId, "turn_number" to turnNumber))

    /** AI 응답의 포크 버튼. 확인 전 클릭이며 [turnNumber] 는 복사할 마지막 턴의 번호다. */
    data class ChatForkButtonClicked(
        val chatId: String,
        val turnNumber: Int,
    ) : AnalyticsEvent("client_chat_forkButton_clicked", mapOf("chat_id" to chatId, "turn_number" to turnNumber))

    data class StreamErrorShown(
        val chatId: String,
        val turnNumber: Int,
    ) : AnalyticsEvent("client_chat_streamError_shown", mapOf("chat_id" to chatId, "turn_number" to turnNumber))

    data class ChatLoadErrorShown(
        val chatId: String,
    ) : AnalyticsEvent("client_chat_loadError_shown", mapOf("chat_id" to chatId))

    data class ChatRetryButtonClicked(
        val chatId: String,
    ) : AnalyticsEvent("client_chat_retryButton_clicked", mapOf("chat_id" to chatId))

    data class ChatTourShown(
        val chatId: String,
    ) : AnalyticsEvent("client_chat_tour_shown", mapOf("chat_id" to chatId))

    /** [stepNumber] 는 입력 모드별 스텝 목록 안의 0부터 센 자리, [stepId] 는 안내 대상 식별자다. */
    data class ChatTourStepViewed(
        val chatId: String,
        val stepNumber: Int,
        val stepId: String,
    ) : AnalyticsEvent(
            "client_chat_tourStep_viewed",
            mapOf("chat_id" to chatId, "step_number" to stepNumber, "step_id" to stepId),
        )

    data class ChatTourCompleted(
        val chatId: String,
    ) : AnalyticsEvent("client_chat_tour_completed", mapOf("chat_id" to chatId))

    data class ChatTourSkipButtonClicked(
        val chatId: String,
        val stepNumber: Int,
    ) : AnalyticsEvent(
            "client_chat_tourSkipButton_clicked",
            mapOf("chat_id" to chatId, "step_number" to stepNumber),
        )

    // creditShortageDialog — 이름은 웹 호환, 실제 UI 는 바텀 시트
    data class CreditShortageShown(
        val trigger: CreditShortageTrigger,
    ) : AnalyticsEvent("client_creditShortageDialog_shown", mapOf("trigger" to trigger.wire))

    data class CreditShortageChargeButtonClicked(
        val trigger: CreditShortageTrigger,
    ) : AnalyticsEvent("client_creditShortageDialog_chargeButton_clicked", mapOf("trigger" to trigger.wire))

    data class CreditShortageAttendanceButtonClicked(
        val trigger: CreditShortageTrigger,
    ) : AnalyticsEvent("client_creditShortageDialog_attendanceButton_clicked", mapOf("trigger" to trigger.wire))

    // report — 네 화면이 시트를 공유하므로 source 로 가른다
    data class ReportSheetOpened(
        val storyId: String,
        val source: ReportSource,
    ) : AnalyticsEvent(
            "client_report_sheet_opened",
            mapOf("target_type" to "story", "target_id" to storyId, "source" to source.wire),
        )

    data class ReportSubmitted(
        val storyId: String,
        val reason: String,
        val hasDetail: Boolean,
    ) : AnalyticsEvent(
            "client_report_submitted",
            mapOf(
                "target_type" to "story",
                "target_id" to storyId,
                "reason" to reason,
                "has_detail" to hasDetail,
            ),
        )

    data class ReportFailed(
        val errorType: String,
    ) : AnalyticsEvent("client_report_failed", mapOf("target_type" to "story", "error_type" to errorType))

    // account
    data object AccountViewed : AnalyticsEvent("client_account_viewed")

    data object LogoutButtonClicked : AnalyticsEvent("client_account_logoutButton_clicked")

    data class LinkAccountButtonClicked(
        val provider: AuthProvider,
    ) : AnalyticsEvent("client_account_linkAccountButton_clicked", mapOf("provider" to provider.wireName))

    data object CreditChargeButtonClicked : AnalyticsEvent("client_account_creditChargeButton_clicked")

    // creditCharge
    data object CreditChargeViewed : AnalyticsEvent("client_creditCharge_viewed")

    data object AttendanceButtonClicked : AnalyticsEvent("client_creditCharge_attendanceButton_clicked")

    data class CreditChargeTabSelected(
        val tab: String,
    ) : AnalyticsEvent("client_creditCharge_tab_selected", mapOf("tab" to tab))

    data class CreditPurchaseRequested(
        val productId: String,
    ) : AnalyticsEvent("client_creditCharge_purchase_requested", mapOf("product_id" to productId))

    data class CreditPurchaseSucceeded(
        val productId: String,
        val source: CreditPurchaseSource,
    ) : AnalyticsEvent(
            "client_creditCharge_purchase_requested_succeeded",
            mapOf("product_id" to productId, "source" to source.wire),
        )

    data class CreditPurchaseFailed(
        val productId: String,
        val reason: CreditPurchaseFailure,
    ) : AnalyticsEvent(
            "client_creditCharge_purchase_requested_failed",
            mapOf("product_id" to productId, "reason" to reason.wire),
        )

    // withdrawal
    data object WithdrawalViewed : AnalyticsEvent("client_withdrawal_viewed")

    data object WithdrawalCompleted : AnalyticsEvent("client_withdrawal_completed")

    // invite
    data object InviteViewed : AnalyticsEvent("client_invite_viewed")

    data object InviteCopyButtonClicked : AnalyticsEvent("client_invite_copyButton_clicked")

    data object InviteShareButtonClicked : AnalyticsEvent("client_invite_shareButton_clicked")

    data class InviteCodeSubmitted(
        val source: InviteCodeSource,
    ) : AnalyticsEvent("client_invite_codeInput_submitted", mapOf("source" to source.wire))

    data class InviteCodeSucceeded(
        val source: InviteCodeSource,
    ) : AnalyticsEvent("client_invite_codeInput_succeeded", mapOf("source" to source.wire))

    data class InviteCodeFailed(
        val source: InviteCodeSource,
        val errorType: String,
    ) : AnalyticsEvent("client_invite_codeInput_failed", mapOf("source" to source.wire, "error_type" to errorType))

    data object InviteOnboardingShown : AnalyticsEvent("client_inviteOnboarding_shown")

    data object InviteOnboardingSkipped : AnalyticsEvent("client_inviteOnboarding_skipped")

    // persona. 이름, 성별, 특징은 사용자 입력이라 싣지 않는다
    data object PersonaCreateViewed : AnalyticsEvent("client_personaCreate_viewed")

    data object PersonaCreateFormSubmitted : AnalyticsEvent("client_personaCreate_form_submitted")

    data object PersonaCreateCompleted : AnalyticsEvent("client_personaCreate_completed")

    data object PersonaListViewed : AnalyticsEvent("client_personaList_viewed")

    data object PersonaListCreateButtonClicked : AnalyticsEvent("client_personaList_createButton_clicked")

    data object PersonaListPersonaDeleted : AnalyticsEvent("client_personaList_persona_deleted")

    data object PersonaEditViewed : AnalyticsEvent("client_personaEdit_viewed")

    data object PersonaEditFormSubmitted : AnalyticsEvent("client_personaEdit_form_submitted")

    data object PersonaEditCompleted : AnalyticsEvent("client_personaEdit_completed")

    // profileEdit. 닉네임과 프리셋 키는 사용자 입력이라 싣지 않는다
    data object ProfileEditViewed : AnalyticsEvent("client_profileEdit_viewed")

    data class ProfileEditCompleted(
        val nicknameChanged: Boolean,
        val imageChanged: Boolean,
    ) : AnalyticsEvent(
            "client_profileEdit_completed",
            mapOf("nickname_changed" to nicknameChanged, "image_changed" to imageChanged),
        )

    // feedback
    data object FeedbackViewed : AnalyticsEvent("client_feedback_viewed")

    data object FeedbackFormSubmitted : AnalyticsEvent("client_feedback_form_submitted")

    // legal — 앱은 화면 하나지만 screen_name 은 문서별로 웹과 맞춘다
    data object TermsViewed : AnalyticsEvent("client_terms_viewed")

    data object PrivacyViewed : AnalyticsEvent("client_privacy_viewed")
}

/** 채팅을 시작하거나 고른 주인공의 종류. */
enum class PersonaType(
    val wire: String,
) {
    DEFAULT("default"),
    PERSONA("persona"),
}

enum class StoryOnboardingDetailSource(
    val wire: String,
) {
    BUTTON("button"),
    CARD("card"),
}

enum class StoryOnboardingAction(
    val wire: String,
) {
    CHAT("chat"),
    CREATE("create"),
}

/** 온보딩 채팅이 시작된 자리. 캐러셀의 CTA 이거나 온보딩 위에서 연 상세다. */
enum class StoryOnboardingChatSource(
    val wire: String,
) {
    CAROUSEL("carousel"),
    STORY_DETAIL("storyDetail"),
}

enum class StoryListSection(
    val wire: String,
) {
    ORIGINAL("original"),
    CREATED("created"),
    EXPLORE("explore"),
    SEARCH("search"),
}

enum class CreateButtonSource(
    val wire: String,
) {
    FAB("fab"),
    EMPTY_STATE("emptyState"),
}

/** 제작 퍼널 단계. 앱은 완료 단계가 화면이 아니라 `complete` 가 없다. */
enum class CreateStep(
    val stepName: String,
    val draftName: String,
) {
    KEYWORD("keyword", "keyword"),
    STORYLINE_SELECT("storylineSelect", "storyline-select"),
    ADDITIONAL_INFO("additionalInfo", "additional-info"),
    ;

    /** 선언 순서가 곧 퍼널 순서다. 웹과 같이 1부터 센다. */
    val number: Int get() = ordinal + 1
}

enum class CompletionStage(
    val wire: String,
) {
    STORY("story"),
    CHAT("chat"),
}

enum class PendingCreationStage {
    KEYWORD_DRAFT,
    STORYLINE_GENERATION,
    STORY_COMPLETION,
    STORY_DRAFT,
}

enum class MessageInputMode(
    val wire: String,
) {
    BLOCK("block"),
    PLAIN("plain"),
    CHOICE("choice"),
}

enum class CreditShortageTrigger(
    val wire: String,
) {
    STORY_CREATE("story_create"),
    CHAT_TURN("chat_turn"),
}

enum class ReportSource(
    val wire: String,
) {
    STORY_DETAIL("storyDetail"),
    STUDIO("studio"),
    CHAT_LIST("chatList"),
    CHAT("chat"),
}

enum class InviteCodeSource(
    val wire: String,
) {
    INVITE_PAGE("invite_page"),
    ONBOARDING("onboarding"),
}

/** 적립된 구매가 이 실행에서 구매 탭이 연 결제의 첫 적립인지, 그 밖의 재전송인지. */
enum class CreditPurchaseSource(
    val wire: String,
) {
    PURCHASE("purchase"),
    RESEND("resend"),
}

/** 결제 한 번이 적립까지 가지 못한 사유. 취소와 결제 대기는 오류가 아니지만 같은 실패 이벤트로 센다. */
enum class CreditPurchaseFailure(
    val wire: String,
) {
    CANCELED("canceled"),
    PENDING("pending"),
    STORE_ERROR("store_error"),
    REJECTED("rejected"),
    UNCONFIRMED("unconfirmed"),
}
