package app.manyak.auth.data.datastore

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TerminationJournalStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `손상된 저널 파일은 저널 없음과 구분되고 그 위에 정리 저널을 다시 쓸 수 있다`() =
        runTest {
            val file = temporaryFolder.newFile("session_journal.preferences_pb")
            file.writeBytes(CORRUPT_BYTES)
            val store = store(file)

            assertEquals(JournalReadResult.Unreadable, store.readState())
            assertNull(store.read())

            assertTrue(store.write(journal))
            assertEquals(JournalReadResult.Available(journal), store.readState())
            assertEquals(journal, store.read())

            assertTrue(store.clear())
            assertEquals(JournalReadResult.Absent, store.readState())
        }

    @Test
    fun `해석할 수 없는 이전 형식의 저널은 저널 없음으로 보지 않는다`() =
        runTest {
            val dataStore =
                createSessionDataStore(backgroundScope) { temporaryFolder.newFile("journal.preferences_pb") }
            val store = TerminationJournalStore(dataStore, StandardTestDispatcher(testScheduler))
            dataStore.edit {
                it[stringPreferencesKey("termination")] =
                    """{"step":"RENAMED_STEP","newDeviceId":"d","pendingProviders":[],"notice":"USER_REQUESTED"}"""
            }

            assertEquals(JournalReadResult.Unreadable, store.readState())
        }

    private fun TestScope.store(file: File) =
        TerminationJournalStore(createSessionDataStore(backgroundScope) { file }, StandardTestDispatcher(testScheduler))

    private val journal =
        TerminationJournal(
            step = TerminationStep.TOKENS_CLEARED,
            newDeviceId = "device-fixture",
            pendingProviders = listOf("google"),
            notice = "USER_REQUESTED",
        )
}

internal val CORRUPT_BYTES = byteArrayOf(0x0A, 0x7F, 0x01, 0x02, 0xFF.toByte())
