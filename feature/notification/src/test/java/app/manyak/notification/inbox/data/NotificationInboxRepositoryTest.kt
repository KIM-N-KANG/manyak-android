package app.manyak.notification.inbox.data

import app.manyak.auth.domain.SessionGate
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.notification.inbox.entity.NotificationCategory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class NotificationInboxRepositoryTest {
    @Test fun `서버 응답과 204 읽음 성공을 변환한다`() =
        runTest {
            val dto =
                Json.decodeFromString<NotificationPageDto>(
                    """
                    {"items":[{"notificationId":"n","category":"NEWS","type":"NOTICE",
                    "title":"제목","noticeTag":"UPDATE","createdAt":"2026-10-24T10:00:00Z",
                    "readAt":null}],"nextCursor":"next"}
                    """.trimIndent(),
                )
            val repository =
                NotificationInboxRepositoryImpl(
                    object : NotificationInboxApi {
                        override suspend fun list(
                            category: String,
                            cursor: String?,
                        ) = Response.success(dto)

                        override suspend fun unreadCount() = Response.success(NotificationUnreadCountDto(3, 2, 1))

                        override suspend fun read(id: String): Response<Unit> = Response.success<Unit>(204, null)

                        override suspend fun readAll(): Response<Unit> = Response.success<Unit>(204, null)
                    },
                    SessionGate(),
                    backgroundScope,
                )
            val page = (repository.list(NotificationCategory.NEWS, null) as DomainResult.Success).value
            assertEquals("next", page.nextCursor)
            assertEquals("UPDATE", page.items.single().noticeTag)
            assertEquals(false, page.items.single().isRead)
            assertTrue(page.items.single().createdAtMillis != null)
            assertEquals(DomainResult.Success(Unit), repository.read("n"))
            assertEquals(DomainResult.Success(Unit), repository.readAll())
        }

    @Test fun `읽음 요청은 호출자가 취소돼도 끝까지 보낸다`() =
        runTest {
            val api = ReadApi()
            val repository = NotificationInboxRepositoryImpl(api, SessionGate(), backgroundScope)
            val caller = launch { repository.read("n") }
            runCurrent()
            caller.cancel()
            api.readGate.complete(Unit)
            runCurrent()
            assertEquals(listOf("n"), api.readFinished)
        }

    @Test fun `읽음 요청이 성공하면 호출자가 사라진 뒤에도 끝났다고 알린다`() =
        runTest {
            val api = ReadApi()
            val repository = NotificationInboxRepositoryImpl(api, SessionGate(), backgroundScope)
            var finished = 0
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                repository.readFinished.collect { finished++ }
            }
            val caller = launch { repository.read("n") }
            runCurrent()
            caller.cancel()
            assertEquals(0, finished)
            api.readGate.complete(Unit)
            runCurrent()
            assertEquals(1, finished)
        }

    @Test fun `로그아웃이 시작되면 읽음 요청을 보내지 않고 진행 중인 요청은 취소한다`() =
        runTest {
            val api = ReadApi()
            val gate = SessionGate()
            val repository = NotificationInboxRepositoryImpl(api, gate, backgroundScope)
            var finished = 0
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                repository.readFinished.collect { finished++ }
            }
            val inFlight = async { repository.read("before") }
            runCurrent()
            gate.raiseBarrier()
            assertEquals(DomainResult.Failure(DomainError.Unauthorized), repository.read("after"))
            assertEquals(DomainResult.Failure(DomainError.Unauthorized), inFlight.await())
            assertEquals(listOf("before"), api.readStarted)
            assertTrue(api.readFinished.isEmpty())
            assertEquals(0, finished)
        }
}

private class ReadApi : NotificationInboxApi {
    val readGate = CompletableDeferred<Unit>()
    val readStarted = mutableListOf<String>()
    val readFinished = mutableListOf<String>()

    override suspend fun list(
        category: String,
        cursor: String?,
    ): Response<NotificationPageDto> = Response.success(NotificationPageDto())

    override suspend fun unreadCount() = Response.success(NotificationUnreadCountDto())

    override suspend fun read(id: String): Response<Unit> {
        readStarted += id
        readGate.await()
        readFinished += id
        return Response.success<Unit>(204, null)
    }

    override suspend fun readAll(): Response<Unit> = Response.success<Unit>(204, null)
}
