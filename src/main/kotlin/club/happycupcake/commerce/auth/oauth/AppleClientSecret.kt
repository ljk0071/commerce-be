package club.happycupcake.commerce.auth.oauth

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.ECDSASigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import java.security.KeyFactory
import java.security.interfaces.ECPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.Date
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.stereotype.Component

/**
 * Apple 토큰 요청의 client_secret(BACKEND_GUIDE "client_secret은 ES256 JWT다").
 * `.p8` 키로 서명한 JWT이고 헤더 `kid`는 Key ID, 클레임은 `iss`=Team ID, `sub`=Services ID(client id), `aud`=`https://appleid.apple.com`이다.
 * 설정 파일에 고정하지 않고 [LIFETIME]짜리를 만들어 두었다가 만료 [RENEW_BEFORE] 전에 다시 만든다.
 */
@Component
class AppleClientSecret(private val properties: OAuthLoginProperties, private val clock: Clock) {

    private class Issued(val clientId: String, val value: String, val expiresAt: Instant)

    @Volatile private var issued: Issued? = null

    private val signer: ECDSASigner? by lazy {
        val apple = properties.apple
        if (!apple.configured) return@lazy null
        val der = Base64.getMimeDecoder().decode(apple.privateKey.replace(Regex("-----[A-Z ]+-----"), ""))
        ECDSASigner(KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(der)) as ECPrivateKey)
    }

    fun current(clientId: String): String {
        val now = Instant.now(clock)
        issued?.takeIf { it.clientId == clientId && it.expiresAt.minus(RENEW_BEFORE).isAfter(now) }?.let { return it.value }
        synchronized(this) {
            issued?.takeIf { it.clientId == clientId && it.expiresAt.minus(RENEW_BEFORE).isAfter(now) }?.let { return it.value }
            return create(clientId, now).also { issued = it }.value
        }
    }

    private fun create(clientId: String, now: Instant): Issued {
        val signer = signer ?: throw OAuth2AuthenticationException(OAuth2Error(OAuth2ErrorCodes.INVALID_CLIENT, "Apple 로그인 키를 설정하지 않았다", null))
        val expiresAt = now.plus(LIFETIME)
        val jwt =
            SignedJWT(
                JWSHeader.Builder(JWSAlgorithm.ES256).keyID(properties.apple.keyId).build(),
                JWTClaimsSet.Builder()
                    .issuer(properties.apple.teamId)
                    .subject(clientId)
                    .audience(AUDIENCE)
                    .issueTime(Date.from(now))
                    .expirationTime(Date.from(expiresAt))
                    .build(),
            )
        jwt.sign(signer)
        return Issued(clientId, jwt.serialize(), expiresAt)
    }

    companion object {
        const val AUDIENCE = "https://appleid.apple.com"
        private val LIFETIME: Duration = Duration.ofDays(1)
        private val RENEW_BEFORE: Duration = Duration.ofMinutes(10)
    }
}
