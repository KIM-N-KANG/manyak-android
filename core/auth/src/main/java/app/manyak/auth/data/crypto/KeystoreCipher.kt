package app.manyak.auth.data.crypto

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Base64
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android Keystore 키로 AES/GCM 암호화하고, IV 를 앞에 붙인 암호문을 Base64 문자열로 봉인한다.
 *
 * 키는 **사용자 인증을 요구하지 않는다** — 앱 시작 시 사용자 상호작용 없이 세션을 복원해야 하기
 * 때문이다. 하드웨어 보호(StrongBox)는 가능하면 쓰되 없는 기기에서 로그인을 막지 않는다.
 */
@Singleton
class KeystoreCipher
    @Inject
    constructor() : TokenCipher {
        override fun seal(plain: ByteArray): String? = encrypt(plain)?.let { Base64.encodeToString(it, Base64.NO_WRAP) }

        override fun open(sealed: String): OpenResult {
            val blob = runCatching { Base64.decode(sealed, Base64.NO_WRAP) }.getOrNull() ?: return OpenResult.Corrupt
            return decrypt(blob)
        }

        /** 실패를 예외로 올리지 않는다. 손상은 재로그인, 일시 오류는 이 요청의 실패로 처리해야 한다. */
        internal fun decrypt(blob: ByteArray): OpenResult =
            runCatching {
                if (blob.size <= IV_SIZE_BYTES) return OpenResult.Corrupt
                val iv = blob.copyOfRange(0, IV_SIZE_BYTES)
                val cipherText = blob.copyOfRange(IV_SIZE_BYTES, blob.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                // Android 11 이하는 Keystore 서비스에 닿지 못해도 키가 없다고 답하므로 키 없음을 손상으로 확정하지 않는다.
                val key = loadKey() ?: return OpenResult.Unavailable
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_SIZE_BITS, iv))
                OpenResult.Opened(cipher.doFinal(cipherText))
            }.getOrElse(::decryptFailure)

        /** IV 를 앞에 붙인 한 덩어리를 돌려준다. 실패하면 null 이다. */
        private fun encrypt(plain: ByteArray): ByteArray? =
            runCatching {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
                cipher.iv + cipher.doFinal(plain)
            }.getOrNull()

        override fun destroyKey() {
            runCatching { keyStore().deleteEntry(KEY_ALIAS) }
        }

        private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

        private fun loadKey(): SecretKey? = keyStore().getKey(KEY_ALIAS, null) as? SecretKey

        private fun loadOrCreateKey(): SecretKey = loadKey() ?: createKey()

        private fun createKey(): SecretKey =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { generateKey(strongBox = true) }
                    .recoverCatching { cause ->
                        if (cause is StrongBoxUnavailableException) generateKey(strongBox = false) else throw cause
                    }.getOrElse { generateKey(strongBox = false) }
            } else {
                generateKey(strongBox = false)
            }

        private fun generateKey(strongBox: Boolean): SecretKey {
            val spec =
                KeyGenParameterSpec
                    .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(KEY_SIZE_BITS)
                    .setRandomizedEncryptionRequired(true)
                    .apply {
                        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            setIsStrongBoxBacked(true)
                        }
                    }.build()
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(spec)
            return generator.generateKey()
        }

        private companion object {
            const val ANDROID_KEYSTORE = "AndroidKeyStore"
            const val KEY_ALIAS = "manyak.auth.session"
            const val TRANSFORMATION = "AES/GCM/NoPadding"
            const val KEY_SIZE_BITS = 256
            const val TAG_SIZE_BITS = 128
            const val IV_SIZE_BYTES = 12
        }
    }

/**
 * 다시 시도해도 같은 결과인 실패만 손상이다. Keystore 는 서비스 오류를 여러 예외 형태로 던지므로
 * 손상을 확정하는 예외만 고르고 나머지는 일시 오류로 본다. 앱 시작은 일시 오류가 이어지면 정리로 넘긴다.
 */
internal fun decryptFailure(cause: Throwable): OpenResult =
    when (cause) {
        is AEADBadTagException, is KeyPermanentlyInvalidatedException -> OpenResult.Corrupt
        else -> OpenResult.Unavailable
    }
