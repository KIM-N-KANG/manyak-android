package app.manyak.update.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.manyak.common.data.di.IoDispatcher
import app.manyak.update.entity.AppVersion
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** 권장 업데이트 안내를 마지막으로 닫은 기록. */
data class RecommendationDismissal(
    val version: AppVersion,
    val atMillis: Long,
)

interface RecommendationDismissalStore {
    suspend fun lastDismissal(): RecommendationDismissal?

    suspend fun record(dismissal: RecommendationDismissal)
}

/**
 * 기기에 귀속된 값이라 로그아웃에도 지우지 않는다. 안내는 계정이 아니라 설치된 앱 버전에 대한 것이다.
 *
 * 읽기 실패는 닫은 적 없음으로 본다. 안내가 한 번 더 뜨는 쪽이 업데이트를 영영 놓치는 쪽보다 낫다.
 */
@Singleton
class DataStoreRecommendationDismissalStore
    @Inject
    constructor(
        @ApplicationContext context: Context,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : RecommendationDismissalStore {
        private val dataStore: DataStore<Preferences> =
            PreferenceDataStoreFactory.create { context.preferencesDataStoreFile(STORE_NAME) }

        override suspend fun lastDismissal(): RecommendationDismissal? =
            withContext(ioDispatcher) {
                try {
                    val preferences = dataStore.data.first()
                    val version = preferences[VERSION_KEY]?.let(AppVersion::parse)
                    val atMillis = preferences[AT_KEY]
                    if (version != null && atMillis != null) RecommendationDismissal(version, atMillis) else null
                } catch (_: IOException) {
                    null
                }
            }

        override suspend fun record(dismissal: RecommendationDismissal) {
            withContext(ioDispatcher) {
                try {
                    dataStore.edit {
                        it[VERSION_KEY] = dismissal.version.toString()
                        it[AT_KEY] = dismissal.atMillis
                    }
                } catch (_: IOException) {
                    // 기록하지 못하면 다음 조회에서 안내가 한 번 더 뜰 뿐이다.
                }
            }
        }

        private companion object {
            const val STORE_NAME = "app-update"
            val VERSION_KEY = stringPreferencesKey("recommended_update_dismissed_version")
            val AT_KEY = longPreferencesKey("recommended_update_dismissed_at")
        }
    }
