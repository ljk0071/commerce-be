package club.happycupcake.commerce.auth.oauth

import club.happycupcake.commerce.auth.AuthConstraints
import club.happycupcake.commerce.auth.controller.dto.response.OAuthProvider
import club.happycupcake.commerce.common.truncate
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/** 제공자가 알려 준 사용자. [subject]는 제공자 안에서 바뀌지 않는 사용자 id다. */
data class SocialProfile(val provider: OAuthProvider, val subject: String, val email: String, val name: String)

/**
 * 제공자마다 다른 사용자 정보를 [SocialProfile]로 바꾼다.
 * - Google, Apple: OIDC ID 토큰(`sub`, `email`, `email_verified`). Google은 사용자 정보 API의 `name`도 읽는다.
 * - Apple: 이름은 ID 토큰에 없고, 처음 동의할 때만 콜백 폼의 `user` 필드(JSON)로 온다.
 * - 네이버: [SocialUserService]가 `response` 안의 값을 꺼내 둔다(`id`, `email`, `name`, `nickname`).
 *
 * 이메일이 없거나 제공자가 확인하지 않은 이메일이면 null이다. 확인하지 않은 이메일로 가입시키면 그 이메일의 주인이 나중에 가입하지 못한다.
 */
@Component
class SocialProfiles(private val jsonMapper: JsonMapper) {

    private val log = LoggerFactory.getLogger(javaClass)

    fun from(authentication: OAuth2AuthenticationToken, request: HttpServletRequest): SocialProfile? {
        val provider = OAuthProvider.entries.firstOrNull { it.value == authentication.authorizedClientRegistrationId } ?: return null
        val user = authentication.principal!!
        val subject: String
        val email: String?
        val name: String?
        if (user is OidcUser) {
            if (user.emailVerified == false) {
                log.info("{} 로그인을 거절한다: 제공자가 확인하지 않은 이메일", provider.value)
                return null
            }
            subject = user.subject ?: return null
            email = user.email
            name = if (provider == OAuthProvider.apple) appleName(request) else user.fullName ?: user.givenName
        } else {
            subject = (user.getAttribute<Any>("id") ?: return null).toString()
            email = user.getAttribute<String>("email")
            name = user.getAttribute<String>("name") ?: user.getAttribute<String>("nickname")
        }
        if (email.isNullOrBlank()) {
            log.info("{} 로그인을 거절한다: 이메일을 받지 못했다", provider.value)
            return null
        }
        return SocialProfile(provider, subject, email.lowercase(), displayName(name, email))
    }

    /** `user={"name":{"firstName":"길동","lastName":"홍"},"email":"..."}`. 한국어 이름 순서(성 이름)로 붙인다. */
    private fun appleName(request: HttpServletRequest): String? {
        val user = request.getParameter("user") ?: return null
        return runCatching {
            val name = jsonMapper.readTree(user).path("name")
            listOf(name.path("lastName").asString(""), name.path("firstName").asString(""))
                .filter { it.isNotBlank() }
                .joinToString("")
                .ifBlank { null }
        }.getOrNull()
    }

    companion object {
        /** 이름이 없으면 이메일 앞부분을 쓴다. 계약의 이름 길이(30자)에 맞춘다. */
        internal fun displayName(name: String?, email: String): String =
            name?.trim().orEmpty().ifEmpty { email.substringBefore('@') }.truncate(AuthConstraints.SignupRequest.NAME_MAX_LENGTH)
    }
}
