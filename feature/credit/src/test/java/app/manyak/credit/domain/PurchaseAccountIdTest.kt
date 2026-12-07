package app.manyak.credit.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PurchaseAccountIdTest {
    @Test
    fun `공개 ID를 소문자로 바꾼 SHA-256 소문자 16진수다`() {
        // printf '%s' 'abc' | shasum -a 256
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(expected, purchaseAccountIdOf("abc"))
        assertEquals(expected, purchaseAccountIdOf("ABC"))
    }
}
