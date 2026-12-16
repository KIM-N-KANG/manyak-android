package app.manyak.auth.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import kotlinx.coroutines.CoroutineScope
import java.io.File

/** 손상된 파일을 대신한 값에만 있다. 이 키가 있으면 그 파일에 무엇이 있었는지 알 수 없다. */
internal val CORRUPTION_MARKER = booleanPreferencesKey("corrupted")

/**
 * 토큰과 종료 저널 DataStore.
 *
 * 손상된 파일을 그대로 두면 정리 단계의 쓰기까지 같은 이유로 실패해 재시도 화면에 갇힌다. 빈 값으로
 * 덮으면 "저장된 것 없음"과 구분되지 않아 이전 사용자의 데이터를 정리하지 않고 시작한다. 그래서
 * 표식을 남기고, 읽기는 표식을 보면 손상으로 판정하며, 쓰기와 지우기는 표식도 함께 지운다.
 */
internal fun createSessionDataStore(
    scope: CoroutineScope,
    produceFile: () -> File,
): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { preferencesOf(CORRUPTION_MARKER to true) },
        scope = scope,
        produceFile = produceFile,
    )
