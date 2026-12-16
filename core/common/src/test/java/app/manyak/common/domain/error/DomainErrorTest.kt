package app.manyak.common.domain.error

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DomainErrorTest {
    @Test
    fun `서버 응답 오류만 상태를 가진다`() {
        assertEquals(HttpStatus.NOT_FOUND, DomainError.Server(404, null, null).serverStatus())
        assertEquals(HttpStatus.CONFLICT, DomainError.Server(409, "ANY", "r").serverStatus())
        assertNull(DomainError.Network.serverStatus())
        assertNull(DomainError.Unauthorized.serverStatus())
        assertNull(DomainError.Unknown.serverStatus())
    }
}
