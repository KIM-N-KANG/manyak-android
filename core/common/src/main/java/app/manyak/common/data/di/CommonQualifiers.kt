package app.manyak.common.data.di

import javax.inject.Qualifier

/** IO 디스패처. 암복호화·저장소 접근처럼 무거운 작업은 호출된 쪽이 이 디스패처로 옮긴다. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

/** 앱 수명 코루틴 스코프. 화면 이탈로 중단되면 안 되는 작업(로그아웃 등)이 쓴다. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/**
 * 계정이 아니라 기기에 귀속되는 설정과 표식(기기 ID, 테마, 채팅 설정, 최근 검색, 공지 읽음 등)을 함께 두는
 * DataStore.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DeviceDataStore
