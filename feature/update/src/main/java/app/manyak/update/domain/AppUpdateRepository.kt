package app.manyak.update.domain

import app.manyak.update.entity.AppUpdateState
import kotlinx.coroutines.flow.StateFlow

/** 서버 버전 정책과 426 거절로 정하는 업데이트 안내. */
interface AppUpdateRepository {
    /** 조회 전과 조회 실패는 안내 없음이다. 정책을 받지 못했다고 앱을 막지 않는다. */
    val state: StateFlow<AppUpdateState>

    /** 정책을 다시 읽는다. 실패하면 이전 판정을 그대로 둔다. 이미 읽는 중이면 그 조회에 맡긴다. */
    suspend fun refresh()

    /**
     * 업데이트 버튼이 열 스토어 링크. 아직 받은 링크가 없으면 정책을 다시 읽어 받은 링크를 준다.
     * 받지 못하면 null 이다.
     */
    suspend fun storeUrlForUpdate(): String?

    /** 권장 업데이트 안내를 닫는다. 같은 권장 버전은 하루 동안 다시 띄우지 않는다. */
    suspend fun dismissRecommendation()
}
