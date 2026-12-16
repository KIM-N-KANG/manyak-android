package app.manyak.chat.data.sse

import app.manyak.common.domain.error.DomainError
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class ChatSseFailureTest {
    @Test
    fun `응답 상태를 오류 타입으로 옮긴다`() {
        assertEquals(DomainError.Unauthorized, sseDomainError(null, 401, null))
        assertEquals(DomainError.AccountSuspended, sseDomainError(null, 403, null))
        assertEquals(DomainError.Serialization, sseDomainError(null, 200, null))
        assertEquals(DomainError.Server(402, null, "r"), sseDomainError(null, 402, "r"))
        assertEquals(DomainError.Unknown, sseDomainError(null, null, null))
        assertEquals(DomainError.Network, sseDomainError(IOException(), null, null))
    }
}
