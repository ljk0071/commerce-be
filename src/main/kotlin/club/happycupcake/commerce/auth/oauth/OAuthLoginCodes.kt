package club.happycupcake.commerce.auth.oauth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component

/**
 * 소셜 로그인 성공 뒤 프론트엔드로 넘기는 1회용 코드(BACKEND_GUIDE "성공과 실패 핸들러", "코드를 시작한 브라우저에 묶기").
 * - 32바이트 난수를 base64url로 쓴다. Redis에는 SHA-256 해시만 키로 두고, 값은 회원 id와 `binding`이다. 만료는 Redis TTL(60초)이 맡는다.
 * - 교환은 `GETDEL`로 꺼내면서 지운다. 같은 코드로 두 요청이 동시에 와도 하나만 값을 받는다.
 * - `binding`은 꺼낸 뒤 [MessageDigest.isEqual]로 비교한다. 틀려도 코드는 이미 지웠으므로 다시 쓸 수 없다.
 */
@Component
class OAuthLoginCodes(private val redis: StringRedisTemplate, private val properties: OAuthLoginProperties) {

    private val random = SecureRandom()

    fun issue(userId: UUID, binding: String): String {
        val code = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(CODE_BYTES).also(random::nextBytes))
        redis.opsForValue().set(key(code), "$userId:$binding", properties.codeTtl)
        return code
    }

    /** 코드를 쓰고 회원 id를 준다. 없거나, 이미 썼거나, 만료되었거나, `binding`이 다르면 null이다. */
    fun redeem(code: String, binding: String): UUID? {
        val stored = redis.opsForValue().getAndDelete(key(code)) ?: return null
        val userId = UUID.fromString(stored.substringBefore(':'))
        val issuedFor = stored.substringAfter(':')
        return userId.takeIf { MessageDigest.isEqual(issuedFor.toByteArray(), binding.toByteArray()) }
    }

    private fun key(code: String): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(code.toByteArray())
        return KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(hash)
    }

    private companion object {
        const val CODE_BYTES = 32
        const val KEY_PREFIX = "commerce:oauth2:code:"
    }
}
