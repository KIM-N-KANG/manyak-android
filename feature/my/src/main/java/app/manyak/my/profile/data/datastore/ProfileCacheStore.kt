package app.manyak.my.profile.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import app.manyak.common.data.di.IoDispatcher
import app.manyak.common.domain.session.UserScopedStore
import app.manyak.common.entity.auth.AuthProvider
import app.manyak.common.entity.user.AccountStatus
import app.manyak.common.entity.user.UserProfile
import app.manyak.my.data.di.ProfileDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

/**
 * 마지막으로 성공한 프로필 응답을 보관해 조회 실패·오프라인에서 표시한다.
 *
 * **사용자 귀속 데이터이므로 세션 종료 정리 대상이다**. 남으면 공용 기기의 다음
 * 사용자에게 이전 회원의 닉네임·프로필이 보인다.
 */
@Singleton
class ProfileCacheStore
    @Inject
    constructor(
        @param:ProfileDataStore private val dataStore: DataStore<Preferences>,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : UserScopedStore {
        override val storeName: String = "profile-cache"

        // 앱 범위에서 한 번만 수집되므로 읽기 실패가 새어 나가면 프로세스가 종료되고, 흐름이 끝나면
        // 이후 저장이 반영되지 않는다. 입출력 실패는 캐시 없음으로 두고 잠시 뒤 다시 읽는다.
        // 그 밖의 예외는 다시 읽어도 낫지 않는 결함이라 캐시 없음으로 끝낸다.
        val cached: Flow<UserProfile?> =
            dataStore.data
                .retryWhen { cause, _ ->
                    (cause is IOException).also { retry ->
                        if (retry) {
                            emit(emptyPreferences())
                            delay(READ_RETRY_INTERVAL)
                        }
                    }
                }.catch { cause ->
                    if (cause is CancellationException) throw cause
                    emit(emptyPreferences())
                }.map { preferences ->
                    preferences[PROFILE_KEY]?.let { raw ->
                        runCatching { json.decodeFromString<CachedProfile>(raw) }.getOrNull()?.toDomain()
                    }
                }

        suspend fun save(profile: UserProfile) {
            withContext(ioDispatcher) {
                runCatching {
                    dataStore.edit { it[PROFILE_KEY] = json.encodeToString(CachedProfile.from(profile)) }
                }
            }
        }

        /** 실패를 삼키지 않는다. 종료 흐름이 재시도하고, 성공 전에는 다음 단계로 넘어가지 않는다. */
        override suspend fun clearUserData(): Boolean =
            withContext(ioDispatcher) {
                runCatching { dataStore.edit { it.remove(PROFILE_KEY) } }.isSuccess
            }

        @Serializable
        private data class CachedProfile(
            val id: String,
            val nickname: String,
            val profileImageUrl: String? = null,
            val profileThumbnailBase64: String? = null,
            val status: String,
            val creditBalance: Long = 0,
            val attendedToday: Boolean = false,
            val linkedProviders: List<String> = emptyList(),
        ) {
            fun toDomain(): UserProfile =
                UserProfile(
                    id = id,
                    nickname = nickname,
                    profileImageUrl = profileImageUrl,
                    profileThumbnailBase64 = profileThumbnailBase64,
                    status = runCatching { AccountStatus.valueOf(status) }.getOrDefault(AccountStatus.UNKNOWN),
                    creditBalance = creditBalance,
                    attendedToday = attendedToday,
                    linkedProviders = linkedProviders.mapNotNull(AuthProvider::fromWireName),
                )

            companion object {
                fun from(profile: UserProfile): CachedProfile =
                    CachedProfile(
                        id = profile.id,
                        nickname = profile.nickname,
                        profileImageUrl = profile.profileImageUrl,
                        profileThumbnailBase64 = profile.profileThumbnailBase64,
                        status = profile.status.name,
                        creditBalance = profile.creditBalance,
                        attendedToday = profile.attendedToday,
                        linkedProviders = profile.linkedProviders.map { it.wireName },
                    )
            }
        }

        private companion object {
            val PROFILE_KEY = stringPreferencesKey("profile")
            val READ_RETRY_INTERVAL = 5.seconds
            val json = Json { ignoreUnknownKeys = true }
        }
    }
