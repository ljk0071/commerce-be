package club.happycupcake.commerce.auth

import club.happycupcake.commerce.auth.oauth.BindingAuthorizationRequestResolver
import club.happycupcake.commerce.auth.oauth.DiscardingAuthorizedClientRepository
import club.happycupcake.commerce.auth.oauth.OAuthLoginProperties
import club.happycupcake.commerce.payments.toss.TossProperties
import java.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.core.OAuth2AccessToken

/** 소셜 로그인의 작은 부품: binding을 더하는 resolver, 토큰을 버리는 저장소, 비밀값을 숨기는 설정 */
class OAuthClientPartsTest {

    private val google = CommonOAuth2Provider.GOOGLE.getBuilder("google").clientId("google-client-id").clientSecret("google-secret").build()

    @Test
    fun `제공자 id로 인가 요청을 만들 때도 binding을 더하고, binding이 없으면 그대로 둔다`() {
        val resolver = BindingAuthorizationRequestResolver(InMemoryClientRegistrationRepository(google))
        val withoutBinding = MockHttpServletRequest("GET", "/oauth2/authorization/google")
        val withBinding = MockHttpServletRequest("GET", "/oauth2/authorization/google").apply { setParameter("binding", "b1") }

        assertThat(resolver.resolve(withoutBinding, "google")!!.attributes).doesNotContainKey(BindingAuthorizationRequestResolver.BINDING)
        assertThat(resolver.resolve(withBinding, "google")!!.getAttribute<String>(BindingAuthorizationRequestResolver.BINDING)).isEqualTo("b1")
    }

    @Test
    fun `제공자 토큰은 저장하지 않고 지울 것도 없다`() {
        val principal = TestingAuthenticationToken("user", null)
        val token = OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access-token", Instant.now(), Instant.now().plusSeconds(60))
        val request = MockHttpServletRequest()

        DiscardingAuthorizedClientRepository.saveAuthorizedClient(OAuth2AuthorizedClient(google, "user", token), principal, request, MockHttpServletResponse())

        assertThat(DiscardingAuthorizedClientRepository.loadAuthorizedClient<OAuth2AuthorizedClient>("google", principal, request)).isNull()
        DiscardingAuthorizedClientRepository.removeAuthorizedClient("google", principal, request, MockHttpServletResponse())
    }

    @Test
    fun `Apple 키는 세 값이 모두 있어야 쓰고, 설정을 출력해도 비밀값은 나오지 않는다`() {
        val apple = OAuthLoginProperties.Apple("TEAM", "KEY", "-----BEGIN PRIVATE KEY-----secret")

        assertThat(apple.configured).isTrue()
        assertThat(listOf(apple.copy(teamId = ""), apple.copy(keyId = ""), apple.copy(privateKey = "")).map { it.configured }).containsOnly(false)
        assertThat(apple.toString()).isEqualTo("Apple(teamId=TEAM, keyId=KEY, privateKey=****)")
        assertThat(apple.copy(privateKey = "").toString()).isEqualTo("Apple(teamId=TEAM, keyId=KEY, privateKey=)")
        assertThat(TossProperties(clientKey = "test_gck_x", secretKey = "test_gsk_secret").toString()).doesNotContain("test_gsk_secret").contains("secretKey=****")
    }
}
