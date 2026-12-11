package cn.enclavekb.enclave.backup

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 备份文件里的接口 Key 加密，和 iOS 的 `App/Backup/BackupCrypto.swift` 一样：
 * 密码（UTF-8）用 PBKDF2-HMAC-SHA256（随机 16 字节盐、310,000 次）派生 256 位密钥，再用 AES-GCM 加密；
 * 密文是 CryptoKit 的 combined 格式：12 字节 nonce + 密文 + 16 字节校验。盐和次数写在 manifest 里。
 * PBKDF2 自己用 HmacSHA256 算：系统的 PBKDF2WithHmacSHA256 在不同安卓版本上对非 ASCII 密码的编码不一样。
 */
object BackupCrypto {
    const val ITERATIONS = 310_000
    private const val NONCE = 12
    private const val TAG_BITS = 128

    class Sealed(val data: ByteArray, val salt: ByteArray, val iterations: Int)

    fun seal(plain: ByteArray, password: String, iterations: Int = ITERATIONS, random: SecureRandom = SecureRandom()): Sealed {
        val salt = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        val key = deriveKey(password, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        return Sealed(nonce + cipher.doFinal(plain), salt, iterations)
    }

    /** 密码错了（校验不过）、数据坏了返回 null。 */
    fun open(sealed: Sealed, password: String): ByteArray? {
        if (sealed.iterations <= 0 || sealed.data.size < NONCE + TAG_BITS / 8) return null
        val key = deriveKey(password, sealed.salt, sealed.iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, sealed.data, 0, NONCE))
            cipher.doFinal(sealed.data, NONCE, sealed.data.size - NONCE)
        } catch (_: AEADBadTagException) {
            null
        } catch (_: java.security.GeneralSecurityException) {
            null
        }
    }

    /** PBKDF2-HMAC-SHA256，输出 32 字节（RFC 8018，只要一块）。 */
    fun deriveKey(password: String, salt: ByteArray, iterations: Int): ByteArray {
        require(iterations > 0)
        val mac = Mac.getInstance("HmacSHA256")
        // HMAC 允许空密码；SecretKeySpec 不收空数组，用一个 0 字节代替（HMAC 会把密钥补零到 64 字节，结果相同）。
        val passwordBytes = password.toByteArray(Charsets.UTF_8).let { if (it.isEmpty()) ByteArray(1) else it }
        mac.init(SecretKeySpec(passwordBytes, "HmacSHA256"))
        mac.update(salt)
        mac.update(byteArrayOf(0, 0, 0, 1))
        val u = mac.doFinal()
        val result = u.copyOf()
        val buffer = ByteArray(u.size)
        var prev = u
        for (i in 1 until iterations) {
            mac.update(prev)
            mac.doFinal(buffer, 0)
            for (j in result.indices) result[j] = (result[j].toInt() xor buffer[j].toInt()).toByte()
            prev = buffer
        }
        return result
    }
}
