package club.happycupcake.commerce.auth

import club.happycupcake.commerce.auth.oauth.AppleClientSecret
import club.happycupcake.commerce.auth.oauth.OAuthLoginProperties
import com.nimbusds.jose.crypto.ECDSAVerifier
import com.nimbusds.jwt.SignedJWT
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.core.OAuth2AuthenticationException

/** Apple client_secret(ES256 JWT). 하루짜리를 만들어 두고 만료 10분 전부터 새로 만든다. */
class AppleClientSecretTest {

    private val keyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val pem = "-----BEGIN PRIVATE KEY-----\n${Base64.getMimeEncoder().encodeToString(keyPair.private.encoded)}\n-----END PRIVATE KEY-----"
    private var now = Instant.parse("2026-12-18T00:00:00Z")
    private val clock =
        object : Clock() {
            override fun getZone(): ZoneId = ZoneOffset.UTC

            override fun withZone(zone: ZoneId): Clock = this

            override fun instant(): Instant = now
        }

    @Test
    fun `만든 JWT를 다시 쓰다가 만료 10분 전이나 client id가 바뀌면 새로 만든다`() {
        val secret = AppleClientSecret(OAuthLoginProperties(apple = OAuthLoginProperties.Apple("TEAM123", "KEY123", pem)), clock)

        val first = secret.current("club.happycupcake.web")
        assertThat(secret.current("club.happycupcake.web")).isEqualTo(first)
        now = now.plus(Duration.ofHours(23).plusMinutes(51))
        val renewed = secret.current("club.happycupcake.web")
        val other = secret.current("club.happycupcake.other")

        assertThat(listOf(first, renewed, other)).doesNotHaveDuplicates()
        val jwt = SignedJWT.parse(renewed)
        assertThat(jwt.verify(ECDSAVerifier(keyPair.public as ECPublicKey))).isTrue()
        assertThat(jwt.header.keyID).isEqualTo("KEY123")
        assertThat(jwt.jwtClaimsSet.issuer).isEqualTo("TEAM123")
        assertThat(jwt.jwtClaimsSet.subject).isEqualTo("club.happycupcake.web")
        assertThat(jwt.jwtClaimsSet.audience).containsExactly(AppleClientSecret.AUDIENCE)
        assertThat(jwt.jwtClaimsSet.expirationTime).isEqualTo(Date.from(now.plus(Duration.ofDays(1))))
        assertThat(SignedJWT.parse(other).jwtClaimsSet.subject).isEqualTo("club.happycupcake.other")
    }

    @Test
    fun `키를 설정하지 않았으면 invalid_client로 로그인을 거절한다`() {
        val secret = AppleClientSecret(OAuthLoginProperties(), clock)

        assertThatThrownBy { secret.current("club.happycupcake.web") }
            .isInstanceOfSatisfying(OAuth2AuthenticationException::class.java) { assertThat(it.error.errorCode).isEqualTo("invalid_client") }
    }
}
