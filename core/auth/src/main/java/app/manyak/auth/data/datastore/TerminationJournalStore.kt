package app.manyak.auth.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.manyak.auth.data.di.SessionJournalDataStore
import app.manyak.common.data.di.IoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** 종료 정리가 어디까지 끝났는지. 프로세스가 죽어도 이 단계부터 멱등하게 재개한다. */
enum class TerminationStep {
    STARTED,
    SERVER_LOGOUT_ATTEMPTED,
    TOKENS_CLEARED,
    USER_DATA_CLEARED,
    PROVIDERS_CLEARED,
    IDENTIFIERS_ROTATED,
}

/**
 * 종료 정리 저널.
 *
 * **refresh 토큰·사용자 ID 같은 식별·비밀값을 복제하지 않는다**. 남기는 것은 재개에
 * 필요한 최소 정보뿐이다 — 진행 단계, 이번 종료가 쓸 새 `device_id` 후보, 아직 정리하지 못한 제공자,
 * 사용자에게 보여 줄 종료 사유.
 *
 * 새 `device_id` 를 **시작할 때** 고정하는 이유는 멱등성이다. 재시작이 단계 6 을 반복해도 계속 새 UUID 를
 * 만들지 않는다.
 */
@Serializable
data class TerminationJournal(
    val step: TerminationStep,
    val newDeviceId: String,
    val pendingProviders: List<String>,
    val notice: String,
)

sealed interface JournalReadResult {
    data object Absent : JournalReadResult

    data class Available(
        val journal: TerminationJournal,
    ) : JournalReadResult

    /** 파일을 읽지 못했거나 손상됐거나 이전 형식이라 해석하지 못했다. 정리가 중간에 멈췄을 수 있다. */
    data object Unreadable : JournalReadResult
}

@Singleton
class TerminationJournalStore
    @Inject
    constructor(
        @param:SessionJournalDataStore private val dataStore: DataStore<Preferences>,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) {
        /**
         * 읽기 실패와 해석 실패를 저널 없음과 구분한다. 정리가 토큰을 지운 뒤 멈췄다면 저널 없음으로
         * 보는 순간 이전 사용자의 데이터가 남은 채 비회원으로 시작한다.
         */
        suspend fun readState(): JournalReadResult =
            withContext(ioDispatcher) {
                val preferences =
                    runCatching { dataStore.data.first() }.getOrElse { failure ->
                        if (failure is CancellationException) throw failure
                        return@withContext JournalReadResult.Unreadable
                    }
                if (preferences[CORRUPTION_MARKER] == true) return@withContext JournalReadResult.Unreadable
                val raw = preferences[JOURNAL_KEY] ?: return@withContext JournalReadResult.Absent
                runCatching { json.decodeFromString<TerminationJournal>(raw) }
                    .fold(onSuccess = JournalReadResult::Available, onFailure = { JournalReadResult.Unreadable })
            }

        /** 읽지 못한 저널은 null 이다. 앱 시작의 복원이 [readState] 로 따로 판정해 전체 정리로 넘긴다. */
        suspend fun read(): TerminationJournal? = (readState() as? JournalReadResult.Available)?.journal

        /** 각 단계가 끝날 때 다음 단계를 원자 기록한다. 실패하면 삭제를 시작하지 않고 재시도한다. */
        suspend fun write(journal: TerminationJournal): Boolean =
            withContext(ioDispatcher) {
                runCatching {
                    dataStore.edit {
                        it[JOURNAL_KEY] = json.encodeToString(journal)
                        it.remove(CORRUPTION_MARKER)
                    }
                }.isSuccess
            }

        /**
         * 정리 장벽을 닫는다. 이 뒤에야 인증 그래프를 공개한다.
         *
         * 삭제에 실패했는데 로그인을 허용하면 다음 실행의 재개가 **새 사용자의 데이터**를 지운다.
         * 그래서 실패를 돌려주고, 성공할 때까지 장벽을 유지한다.
         */
        suspend fun clear(): Boolean =
            withContext(ioDispatcher) {
                runCatching {
                    dataStore.edit {
                        it.remove(JOURNAL_KEY)
                        it.remove(CORRUPTION_MARKER)
                    }
                }.isSuccess
            }

        private companion object {
            val JOURNAL_KEY = stringPreferencesKey("termination")
            val json = Json { ignoreUnknownKeys = true }
        }
    }
