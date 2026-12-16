package app.manyak.common.domain.error

/** 앱이 갈라 읽는 HTTP 응답 상태. 오류 코드 문자열은 기능 계약이라 각 모듈이 둔다. */
object HttpStatus {
    const val ACCEPTED = 202
    const val BAD_REQUEST = 400
    const val UNAUTHORIZED = 401
    const val PAYMENT_REQUIRED = 402
    const val FORBIDDEN = 403
    const val NOT_FOUND = 404
    const val CONFLICT = 409
    const val UPGRADE_REQUIRED = 426
    const val INTERNAL_SERVER_ERROR = 500
}
