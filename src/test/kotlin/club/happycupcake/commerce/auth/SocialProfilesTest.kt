package club.happycupcake.commerce.auth

import club.happycupcake.commerce.auth.controller.dto.response.OAuthProvider
import club.happycupcake.commerce.auth.oauth.SocialProfile
import club.happycupcake.commerce.auth.oauth.SocialProfiles
import java.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import tools.jackson.databind.json.JsonMapper

/** 제공자 사용자 정보를 회원 정보로 옮긴다. 로그인 흐름으로 확인하는 경우는 [OAuthLoginTest]에 있다. */
class SocialProfilesTest {

    private val profiles = SocialProfiles(JsonMapper.builder().build())
    private val request = MockHttpServletRequest()

    private fun oidc(provider: String, claims: Map<String, Any>, nameKey: String = "sub"): OAuth2AuthenticationToken {
        val idToken = OidcIdToken("id-token", Instant.now(), Instant.now().plusSeconds(60), claims)
        return OAuth2AuthenticationToken(DefaultOidcUser(emptyList(), idToken, nameKey), emptyList(), provider)
    }

    private fun naver(attributes: Map<String, Any>, nameKey: String = "id") =
        OAuth2AuthenticationToken(DefaultOAuth2User(emptyList(), attributes, nameKey), emptyList(), "naver")

    @Test
    fun `모르는 제공자이거나 제공자의 사용자 id가 없으면 거절한다`() {
        assertThat(profiles.from(oidc("kakao", mapOf("sub" to "1", "email" to "a@example.com")), request)).isNull()
        assertThat(profiles.from(oidc("google", mapOf("email" to "a@example.com"), nameKey = "email"), request)).isNull()
        assertThat(profiles.from(naver(mapOf("email" to "a@example.com"), nameKey = "email"), request)).isNull()
    }

    @Test
    fun `이름이 없으면 Google은 given_name, 네이버는 nickname을 쓴다`() {
        val google = profiles.from(oidc("google", mapOf("sub" to "g1", "email" to "A@Example.com", "given_name" to "길동")), request)
        val naver = profiles.from(naver(mapOf("id" to 42, "email" to "b@example.com", "nickname" to "별명")), request)

        assertThat(google).isEqualTo(SocialProfile(OAuthProvider.google, "g1", "a@example.com", "길동"))
        assertThat(naver).isEqualTo(SocialProfile(OAuthProvider.naver, "42", "b@example.com", "별명"))
    }

    @Test
    fun `이름이 비었거나 Apple의 user 필드를 읽지 못하면 이메일 앞부분을, 30자가 넘으면 앞 30자를 쓴다`() {
        val blank = profiles.from(oidc("google", mapOf("sub" to "g1", "email" to "blank@example.com", "name" to "  ")), request)
        val long = profiles.from(oidc("google", mapOf("sub" to "g2", "email" to "long@example.com", "name" to "가".repeat(40))), request)
        val appleBlank = request.apply { setParameter("user", """{"name":{"firstName":" ","lastName":""}}""") }
        val apple = profiles.from(oidc("apple", mapOf("sub" to "a1", "email" to "apple@example.com")), appleBlank)
        val broken = MockHttpServletRequest().apply { setParameter("user", "{not json") }
        val appleBroken = profiles.from(oidc("apple", mapOf("sub" to "a2", "email" to "broken@example.com")), broken)

        assertThat(blank?.name).isEqualTo("blank")
        assertThat(long?.name).isEqualTo("가".repeat(30))
        assertThat(apple?.name).isEqualTo("apple")
        assertThat(appleBroken?.name).isEqualTo("broken")
    }
}
