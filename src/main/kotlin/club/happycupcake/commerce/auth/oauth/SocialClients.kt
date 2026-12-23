package club.happycupcake.commerce.auth.oauth

import club.happycupcake.commerce.auth.controller.dto.response.OAuthProvider
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.net.URI
import java.time.Duration
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.http.converter.FormHttpMessageConverter
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.body

/** 제공자 API(토큰, 사용자 정보) 요청의 타임아웃. 기본값은 무한이라 제공자가 멈추면 콜백 요청도 멈춘다. */
private fun requestFactory() =
    SimpleClientHttpRequestFactory().apply {
        setConnectTimeout(Duration.ofSeconds(3))
        setReadTimeout(Duration.ofSeconds(10))
    }

/**
 * 제공자 토큰 요청. 기본 클라이언트와 같은 설정에 타임아웃만 더했다.
 * Apple은 client_secret을 요청마다 [AppleClientSecret]으로 넣는다(BACKEND_GUIDE: parameters customizer).
 */
class SocialTokenResponseClient(appleClientSecret: AppleClientSecret) : OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> {

    private val errorHandler = OAuth2ErrorResponseErrorHandler()

    private val restClient =
        RestClient.builder()
            .requestFactory(requestFactory())
            .configureMessageConverters {
                it.registerDefaults().addCustomConverter(FormHttpMessageConverter()).addCustomConverter(OAuth2AccessTokenResponseHttpMessageConverter())
            }
            .defaultStatusHandler(HttpStatusCode::isError) { request, response -> errorHandler.handleError(request.uri, request.method, response) }
            .build()

    private val default = RestClientAuthorizationCodeTokenResponseClient().apply { setRestClient(restClient) }

    private val apple =
        RestClientAuthorizationCodeTokenResponseClient().apply {
            setRestClient(restClient)
            // client_secret_post라 본문에 client_id가 있다. 등록의 자리표시자 secret을 만든 JWT로 바꾼다.
            setParametersCustomizer { parameters ->
                val clientId = parameters.getFirst(OAuth2ParameterNames.CLIENT_ID)!!
                parameters.set(OAuth2ParameterNames.CLIENT_SECRET, appleClientSecret.current(clientId))
            }
        }

    override fun getTokenResponse(grantRequest: OAuth2AuthorizationCodeGrantRequest) =
        if (grantRequest.clientRegistration.registrationId == OAuthProvider.apple.value) {
            apple.getTokenResponse(grantRequest)
        } else {
            default.getTokenResponse(grantRequest)
        }
}

/**
 * OIDC가 아닌 제공자(네이버)의 사용자 정보. 네이버는 `{"resultcode":"00","response":{"id":...}}` 모양이라
 * `user-name-attribute=response`로 받은 뒤 `response` 안의 값을 속성으로, `id`를 이름으로 쓴다(BACKEND_GUIDE "등록 정보").
 * Spring Security의 `DefaultOAuth2UserService`는 제거 예정인 `RestTemplate`만 받아서 [RestClient]로 직접 요청한다.
 */
class SocialUserService : OAuth2UserService<OAuth2UserRequest, OAuth2User> {

    private val restClient = RestClient.builder().requestFactory(requestFactory()).build()

    override fun loadUser(userRequest: OAuth2UserRequest): OAuth2User {
        val userInfo = userRequest.clientRegistration.providerDetails.userInfoEndpoint
        val user =
            try {
                // 권한은 쓰지 않는다. 로그인한 회원의 권한은 UserPrincipal이 정한다.
                DefaultOAuth2User(emptyList(), attributes(userInfo.uri!!, userRequest.accessToken.tokenValue), userInfo.userNameAttributeName!!)
            } catch (e: IllegalArgumentException) {
                // 이름 속성(네이버는 response)이나 본문이 없으면 DefaultOAuth2User가 IllegalArgumentException을 던진다. 그대로 두면 500이다.
                throw OAuth2AuthenticationException(OAuth2Error("invalid_user_info_response", "사용자 정보에 이름 속성이 없다", null), e)
            }
        if (userRequest.clientRegistration.registrationId != OAuthProvider.naver.value) return user
        @Suppress("UNCHECKED_CAST")
        val response = user.getAttribute<Any>("response")!! as Map<String, Any>
        if (response["id"] == null) throw OAuth2AuthenticationException(OAuth2Error("invalid_user_info_response", "네이버 사용자 정보에 id가 없다", null))
        return DefaultOAuth2User(user.authorities, response, "id")
    }

    private fun attributes(uri: String, accessToken: String): Map<String, Any> =
        try {
            restClient.get().uri(URI(uri)).accept(MediaType.APPLICATION_JSON).headers { it.setBearerAuth(accessToken) }.retrieve().body<Map<String, Any>>().orEmpty()
        } catch (e: RestClientException) {
            throw OAuth2AuthenticationException(OAuth2Error("invalid_user_info_response", "사용자 정보 요청이 실패했다: ${e.message}", null), e)
        }

    companion object {
        /** OIDC 제공자(Google)의 사용자 정보 요청도 같은 타임아웃을 쓴다. */
        fun oidc(): OidcUserService = OidcUserService().apply { setOauth2UserService(SocialUserService()) }
    }
}

/**
 * 제공자 토큰을 보관하지 않는다. 로그인에만 쓰고 제공자 API를 다시 부르지 않는다.
 * 기본 저장소는 메모리(`InMemoryOAuth2AuthorizedClientService`)에 로그인마다 토큰을 쌓는다.
 */
object DiscardingAuthorizedClientRepository : OAuth2AuthorizedClientRepository {
    override fun <T : OAuth2AuthorizedClient> loadAuthorizedClient(clientRegistrationId: String, principal: Authentication, request: HttpServletRequest): T? = null

    override fun saveAuthorizedClient(client: OAuth2AuthorizedClient, principal: Authentication, request: HttpServletRequest, response: HttpServletResponse) = Unit

    override fun removeAuthorizedClient(clientRegistrationId: String, principal: Authentication, request: HttpServletRequest, response: HttpServletResponse) = Unit
}
