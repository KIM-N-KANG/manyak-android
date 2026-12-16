package app.manyak.auth.data.crypto

import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.IllegalBlockSizeException

class KeystoreCipherTest {
    @Test
    fun `Keystore 를 열지 못한 복호화는 손상으로 알리지 않는다`() {
        // JVM 에는 AndroidKeyStore 제공자가 없어 KeyStore.getInstance 가 KeyStoreException 을 던진다.
        assertEquals(OpenResult.Unavailable, KeystoreCipher().decrypt(ByteArray(40)))
    }

    @Test
    fun `IV 보다 짧은 암호문은 손상이다`() {
        assertEquals(OpenResult.Corrupt, KeystoreCipher().decrypt(ByteArray(12)))
    }

    @Test
    fun `태그가 맞지 않는 암호문만 손상이고 Keystore 서비스 오류는 일시 오류다`() {
        assertEquals(OpenResult.Corrupt, decryptFailure(AEADBadTagException()))
        listOf(
            KeyStoreException(),
            ProviderException(),
            UnrecoverableKeyException(),
            IllegalBlockSizeException(),
            IllegalStateException(),
        ).forEach { cause -> assertEquals(OpenResult.Unavailable, decryptFailure(cause)) }
    }
}
