package club.happycupcake.commerce.auth.oauth

import club.happycupcake.commerce.auth.controller.dto.response.OAuthProvider
import jakarta.servlet.http.HttpServletRequest
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames

/**
 * 기본 resolver가 만든 인가 요청에 프론트엔드의 `binding`을 더한다(BACKEND_GUIDE "코드를 시작한 브라우저에 묶기" 1).
 * `binding`은 `attributes`에 넣는다. `additionalParameters`는 제공자 인가 URL의 쿼리로 나가므로 쓰지 않는다.
 * `binding`의 형식은 앞의 [OAuthStartFilter]가 확인한다.
 *
 * Apple은 `name`, `email` scope를 요청하면 form POST로만 돌려보내므로 `response_mode=form_post`를 더한다.
 */
class BindingAuthorizationRequestResolver(clientRegistrationRepository: ClientRegistrationRepository) : OAuth2AuthorizationRequestResolver {

    private val delegate =
        DefaultOAuth2AuthorizationRequestResolver(clientRegistrationRepository, AUTHORIZATION_BASE_URI).apply {
            setAuthorizationRequestCustomizer { builder ->
                var registrationId: Any? = null
                builder.attributes { registrationId = it[OAuth2ParameterNames.REGISTRATION_ID] }
                if (registrationId == OAuthProvider.apple.value) {
                    builder.additionalParameters { it["response_mode"] = "form_post" }
                }
            }
        }

    override fun resolve(request: HttpServletRequest): OAuth2AuthorizationRequest? = delegate.resolve(request)?.bound(request)

    override fun resolve(request: HttpServletRequest, clientRegistrationId: String): OAuth2AuthorizationRequest? =
        // 제공자 id를 주면 기본 resolver는 null을 돌려주지 않는다(모르는 id는 예외다).
        delegate.resolve(request, clientRegistrationId)!!.bound(request)

    private fun OAuth2AuthorizationRequest.bound(request: HttpServletRequest): OAuth2AuthorizationRequest {
        val binding = request.getParameter(BINDING) ?: return this
        return OAuth2AuthorizationRequest.from(this).attributes { it[BINDING] = binding }.build()
    }

    companion object {
        const val AUTHORIZATION_BASE_URI = "/oauth2/authorization"
        const val BINDING = "binding"
    }
}
