package club.happycupcake.commerce.auth.oauth

import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 소셜 로그인 설정. 제공자 등록(client id, secret)은 Spring Boot의 `spring.security.oauth2.client`에 있다.
 *
 * @param codeTtl 1회용 로그인 코드를 쓸 수 있는 시간(BACKEND_GUIDE: 60초)
 * @param requestTtl 인가 요청(state)을 보관하는 시간. 사용자가 제공자 동의 화면에 머무를 수 있는 시간이다
 * @param apple Apple client_secret(ES256 JWT)을 만들 값
 */
@ConfigurationProperties("commerce.oauth")
data class OAuthLoginProperties(
    val codeTtl: Duration = Duration.ofSeconds(60),
    val requestTtl: Duration = Duration.ofMinutes(10),
    val apple: Apple = Apple(),
) {
    /**
     * @param teamId Apple 개발자 Team ID. client_secret의 `iss`
     * @param keyId Sign in with Apple 키의 Key ID. client_secret 헤더의 `kid`
     * @param privateKey 그 키의 `.p8` 파일 내용(PKCS#8 PEM). 환경 변수로만 받는다
     */
    data class Apple(val teamId: String = "", val keyId: String = "", val privateKey: String = "") {
        val configured: Boolean get() = teamId.isNotBlank() && keyId.isNotBlank() && privateKey.isNotBlank()

        override fun toString(): String = "Apple(teamId=$teamId, keyId=$keyId, privateKey=${if (privateKey.isBlank()) "" else "****"})"
    }
}
