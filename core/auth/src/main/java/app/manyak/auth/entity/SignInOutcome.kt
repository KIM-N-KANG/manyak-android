package app.manyak.auth.entity

import app.manyak.common.entity.consent.RequiredConsent

/** 로그인 성공 결과. */
sealed interface SignInOutcome {
    /** 세션이 열렸다. [isNewUser]가 참이면 신규 가입 초대 코드 안내 대상이다. */
    data class Completed(
        val isNewUser: Boolean,
    ) : SignInOutcome

    /** 계정과 세션 없이 필수 동의를 기다린다. 시트는 [PendingSignup]을 보고 띄운다. */
    data object ConsentRequired : SignInOutcome
}

/**
 * 필수 동의를 마쳐야 완료되는 소셜 가입. 대기 코드는 저장소 안에만 두고 이 모델에 싣지 않는다.
 *
 * @property isNewUser 계정이 아직 없는 신규 가입인가. 거짓이면 계정이 있는 회원의 재동의다. 서버가 값을 주지
 * 않으면 신규 가입으로 본다.
 */
data class PendingSignup(
    val required: List<RequiredConsent>,
    val isNewUser: Boolean = true,
)
