package app.manyak.my.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object MyStorageModule {
    @Provides
    @Singleton
    @ProfileDataStore
    fun provideProfileDataStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> =
        createProfileDataStore(CoroutineScope(Dispatchers.IO + SupervisorJob())) {
            context.preferencesDataStoreFile(PROFILE_STORE_NAME)
        }

    private const val PROFILE_STORE_NAME = "profile"
}

// 손상된 파일을 그대로 두면 읽기와 세션 종료 정리 쓰기가 계속 실패해 비운다.
// 프로필 캐시는 서버에서 다시 받지만 초대 안내 미표시 기록은 되살릴 수 없어 안내 한 번을 놓친다.
internal fun createProfileDataStore(
    scope: CoroutineScope,
    produceFile: () -> File,
): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = scope,
        produceFile = produceFile,
    )
