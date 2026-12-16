package app.manyak.auth.data.crypto

/**
 * 토큰 레코드를 저장할 문자열로 봉인하고 다시 연다.
 *
 * 여는 데 실패한 이유를 결과로 나눠 돌려준다. Keystore 의 일시 오류까지 손상으로 보면 사용자 데이터를
 * 전부 지우는 종료로 이어지고, 키를 폐기하므로 되돌릴 수 없다.
 */
interface TokenCipher {
    /** 실패하면 null 이며 호출부가 저장을 포기한다. */
    fun seal(plain: ByteArray): String?

    fun open(sealed: String): OpenResult

    /** 키를 폐기한다. 남은 암호문은 더 이상 열리지 않는다. */
    fun destroyKey()
}

sealed interface OpenResult {
    class Opened(
        val plain: ByteArray,
    ) : OpenResult

    /** 다시 시도해도 열 수 없다. 암호문이 깨졌거나 키와 짝이 맞지 않는다. */
    data object Corrupt : OpenResult

    /** Keystore 가 잠시 응답하지 못했을 수 있다. 세션을 폐기할 근거가 아니다. */
    data object Unavailable : OpenResult
}
