package app.manyak.my.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import app.manyak.common.entity.user.AccountStatus
import app.manyak.common.entity.user.UserProfile
import app.manyak.my.data.di.createProfileDataStore
import app.manyak.my.invite.data.datastore.InviteOnboardingStore
import app.manyak.my.profile.data.datastore.ProfileCacheStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileDataStoreCorruptionTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `손상된 프로필 파일은 빈 값으로 읽히고 정리와 저장이 다시 동작한다`() =
        runTest {
            val file = temporaryFolder.newFile("profile.preferences_pb")
            file.writeBytes(byteArrayOf(0x0A, 0x7F, 0x01, 0x02, 0xFF.toByte()))
            val dataStore = createProfileDataStore(backgroundScope) { file }
            val dispatcher = StandardTestDispatcher(testScheduler)
            val cache = ProfileCacheStore(dataStore, dispatcher)
            val onboarding = InviteOnboardingStore(dataStore, dispatcher)

            assertNull(cache.cached.first())
            assertFalse(onboarding.pending.first())
            assertTrue(cache.clearUserData())
            assertTrue(onboarding.clearUserData())

            cache.save(profile)
            assertEquals(profile, cache.cached.first())
            assertFalse(dataStore.data.first().contains(booleanPreferencesKey("invite_onboarding_pending")))
        }

    @Test
    fun `프로필 캐시 읽기 실패는 캐시 없음으로 흡수한다`() =
        runTest {
            val cache = ProfileCacheStore(UnreadableDataStore(), StandardTestDispatcher(testScheduler))

            assertNull(cache.cached.first())
        }

    @Test
    fun `첫 읽기가 실패한 뒤 저장하면 계속 수집 중인 프로필이 갱신된다`() =
        runTest {
            val dataStore = FirstReadFailingDataStore()
            val cache = ProfileCacheStore(dataStore, StandardTestDispatcher(testScheduler))
            val profileState = cache.cached.stateIn(backgroundScope, SharingStarted.Eagerly, null)
            runCurrent()
            assertNull(profileState.value)

            cache.save(profile)
            advanceTimeBy(1.minutes)

            assertEquals(profile, profileState.value)
        }
}

private val profile =
    UserProfile(
        id = "user-fixture",
        nickname = "fixture",
        profileImageUrl = null,
        profileThumbnailBase64 = null,
        status = AccountStatus.ACTIVE,
        creditBalance = 3,
        attendedToday = false,
        linkedProviders = emptyList(),
    )

private class FirstReadFailingDataStore : DataStore<Preferences> {
    private val stored = MutableStateFlow(emptyPreferences())
    private var reads = 0

    override val data: Flow<Preferences> =
        flow {
            if (reads++ == 0) throw IOException("read failed")
            emitAll(stored)
        }

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
        transform(stored.value).also { stored.value = it }
}

private class UnreadableDataStore : DataStore<Preferences> {
    override val data: Flow<Preferences> = flow { throw IOException("read failed") }

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
        transform(emptyPreferences())
}
