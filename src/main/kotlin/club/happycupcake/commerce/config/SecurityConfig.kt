package club.happycupcake.commerce.config

import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.auth.security.ActiveUserSecurityContextRepository
import club.happycupcake.commerce.common.error.ProblemAccessDeniedHandler
import club.happycupcake.commerce.common.error.ProblemAuthenticationEntryPoint
import club.happycupcake.commerce.auth.oauth.AppleClientSecret
import club.happycupcake.commerce.auth.oauth.BindingAuthorizationRequestResolver
import club.happycupcake.commerce.auth.oauth.DiscardingAuthorizedClientRepository
import club.happycupcake.commerce.auth.oauth.OAuthLoginFailureHandler
import club.happycupcake.commerce.auth.oauth.OAuthLoginProperties
import club.happycupcake.commerce.auth.oauth.OAuthLoginSuccessHandler
import club.happycupcake.commerce.auth.oauth.OAuthStartFilter
import club.happycupcake.commerce.auth.oauth.RedisAuthorizationRequestRepository
import club.happycupcake.commerce.auth.oauth.SocialTokenResponseClient
import club.happycupcake.commerce.auth.oauth.SocialUserService
import org.springframework.beans.factory.annotation.Qualifier
import java.time.Clock
import org.springframework.context.annotation.Bean
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.security.config.ObjectPostProcessor
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter
import org.springframework.security.oauth2.client.web.OAuth2LoginAuthenticationFilter
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.web.servlet.HandlerExceptionResolver
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.authentication.dao.DaoAuthenticationProvider
import org.springframework.jdbc.core.JdbcOperations
import org.springframework.security.authentication.ott.JdbcOneTimeTokenService
import org.springframework.security.authentication.ott.OneTimeTokenService
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.ExceptionTranslationFilter
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler
import org.springframework.security.web.authentication.logout.LogoutFilter
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.security.web.csrf.CookieCsrfTokenRepository
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy
import org.springframework.security.web.csrf.CsrfTokenRepository
import org.springframework.security.web.savedrequest.NullRequestCache
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher

/**
 * Redis 세션(Spring Session) + `SESSION` 쿠키 기반 인증.
 * - CSRF: Spring Security의 SPA 설정(`csrf.spa()`). 토큰은 `XSRF-TOKEN` 쿠키로 내려가고, 클라이언트는 같은 값을 `X-XSRF-TOKEN` 헤더로 보낸다.
 *   토큰을 쿠키에 두므로 서버 여러 대가 상태를 공유하지 않아도 된다. 저장소는 [csrfTokenRepository] 빈 하나를 로그인과 로그아웃이 함께 쓴다.
 * - 로그인: [club.happycupcake.commerce.auth.security.LoginSession]이 [sessionAuthenticationStrategy]로 세션 id와 CSRF 토큰을 바꾸고
 *   [securityContextRepository]로 세션에 저장한다.
 * - 세션에서 꺼낸 인증은 [ActiveUserSecurityContextRepository]가 회원 상태와 대조한다. 탈퇴했거나 비밀번호가 바뀌었거나 만든 지 12시간이 지난 세션은 끝난다.
 * - 로그아웃: `POST /api/{version}/auth/logout`. 세션을 무효화하고 SESSION·CSRF 토큰 쿠키를 지운 뒤 204로 답한다. 세션이 이미 끝났어도 같다.
 * - 소셜 로그인: `oauth2Login`. 콜백은 1회용 코드만 발급하고, 세션은 `POST /api/{version}/auth/oauth/token`이 만든다([club.happycupcake.commerce.auth.oauth]).
 * - 인증 실패는 401, CSRF 실패는 403 `application/problem+json`으로 응답한다. `oauth2Login`이 만드는 로그인 페이지 진입점 대신 401을 쓴다.
 */
@Configuration
@EnableWebSecurity
class SecurityConfig {

    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        securityContextRepository: SecurityContextRepository,
        csrfTokenRepository: CsrfTokenRepository,
        problemAuthenticationEntryPoint: ProblemAuthenticationEntryPoint,
        problemAccessDeniedHandler: ProblemAccessDeniedHandler,
        clientRegistrationRepository: ClientRegistrationRepository,
        redis: StringRedisTemplate,
        oauthProperties: OAuthLoginProperties,
        appleClientSecret: AppleClientSecret,
        oauthSuccessHandler: OAuthLoginSuccessHandler,
        oauthFailureHandler: OAuthLoginFailureHandler,
        @Qualifier("handlerExceptionResolver") handlerExceptionResolver: HandlerExceptionResolver,
    ): SecurityFilterChain {
        // Spring Security 7.2.0의 Kotlin DSL(CsrfDsl)에는 spa()가 없어 Java 설정 API로 켠다.
        // spa()가 만드는 저장소와 같은 설정의 빈으로 바꿔, 로그인([sessionAuthenticationStrategy])과 같은 인스턴스를 쓰게 한다.
        // Apple의 소셜 로그인 콜백은 appleid.apple.com에서 오는 form POST라 CSRF 토큰이 없다. state가 그 요청을 지킨다.
        http.csrf {
            it.spa()
                .csrfTokenRepository(csrfTokenRepository)
                .ignoringRequestMatchers(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/login/oauth2/code/*"))
        }

        // 로그아웃 필터도 세션의 회원을 확인하는데, 기본 ExceptionTranslationFilter보다 앞에 있어 그 실패가 Tomcat까지 나간다. 같은 필터를 앞에도 둔다.
        http.addFilterBefore(ExceptionTranslationFilter(problemAuthenticationEntryPoint, NullRequestCache()), LogoutFilter::class.java)

        // 소셜 로그인(BACKEND_GUIDE "소셜 로그인"). 경로는 기본값(/oauth2/authorization/{id}, /login/oauth2/code/{id})이다.
        // 콜백은 로그인 세션을 만들지 않고 1회용 코드만 발급한다. 그래서 인증 결과를 세션에 저장하지 않고, 세션 id와 CSRF 토큰도 바꾸지 않는다.
        // 저장소와 세션 전략은 ObjectPostProcessor로 정한다. Spring Security 7.2.0의 AbstractAuthenticationFilterConfigurer.configure()는
        // oauth2Login().securityContextRepository(...)로 준 값을 securityContext의 저장소(HTTP 세션)로 덮어쓰고, 그 뒤에 postProcess를 부른다.
        http.oauth2Login { oauth2 ->
            oauth2
                .loginPage("/login")
                .authorizedClientRepository(DiscardingAuthorizedClientRepository)
                .authorizationEndpoint {
                    it.authorizationRequestResolver(BindingAuthorizationRequestResolver(clientRegistrationRepository))
                        .authorizationRequestRepository(RedisAuthorizationRequestRepository(redis, oauthProperties.requestTtl))
                }
                .tokenEndpoint { it.accessTokenResponseClient(SocialTokenResponseClient(appleClientSecret)) }
                .userInfoEndpoint { it.userService(SocialUserService()).oidcUserService(SocialUserService.oidc()) }
                .successHandler(oauthSuccessHandler)
                .failureHandler(oauthFailureHandler)
                .addObjectPostProcessor(
                    object : ObjectPostProcessor<OAuth2LoginAuthenticationFilter> {
                        override fun <O : OAuth2LoginAuthenticationFilter> postProcess(filter: O): O =
                            filter.apply {
                                setSecurityContextRepository(RequestAttributeSecurityContextRepository())
                                setSessionAuthenticationStrategy(NullAuthenticatedSessionStrategy())
                            }
                    },
                )
        }
        http.addFilterBefore(
            OAuthStartFilter(clientRegistrationRepository, handlerExceptionResolver),
            OAuth2AuthorizationRequestRedirectFilter::class.java,
        )

        http {
            formLogin { disable() }
            httpBasic { disable() }
            logout {
                logoutRequestMatcher = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/*/auth/logout")
                logoutSuccessHandler = HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)
                // Spring Session은 살아 있는 세션을 무효화할 때만 SESSION 쿠키를 지운다. 이미 만료된 세션으로 로그아웃해도 지운다(계약: 멱등).
                deleteCookies("SESSION")
            }
            requestCache { requestCache = NullRequestCache() }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.IF_REQUIRED }
            securityContext { this.securityContextRepository = securityContextRepository }

            authorizeHttpRequests {
                authorize("/error", permitAll)
                // Health shows only UP or DOWN (no details), for the deploy script and probes.
                authorize(HttpMethod.GET, "/actuator/health", permitAll)
                authorize(HttpMethod.GET, "/actuator/health/**", permitAll)
                authorize(HttpMethod.GET, "/docs", permitAll)
                authorize(HttpMethod.GET, "/docs/**", permitAll)
                authorize(HttpMethod.POST, "/api/*/auth/signup/email", permitAll)
                authorize(HttpMethod.POST, "/api/*/auth/signup/token", permitAll)
                authorize(HttpMethod.POST, "/api/*/auth/signup", permitAll)
                authorize(HttpMethod.POST, "/api/*/auth/login", permitAll)
                authorize(HttpMethod.POST, "/api/*/auth/oauth/token", permitAll)
                authorize(HttpMethod.POST, "/api/*/auth/password-reset/email", permitAll)
                authorize(HttpMethod.POST, "/api/*/auth/password-reset/token", permitAll)
                authorize(HttpMethod.POST, "/api/*/auth/password-reset", permitAll)
                authorize(HttpMethod.GET, "/oauth2/authorization/*", permitAll)
                authorize("/login/oauth2/code/*", permitAll)
                authorize(HttpMethod.GET, "/api/*/categories", permitAll)
                authorize(HttpMethod.GET, "/api/*/products", permitAll)
                authorize(HttpMethod.GET, "/api/*/products/*", permitAll)
                authorize(anyRequest, authenticated)
            }

            exceptionHandling {
                authenticationEntryPoint = problemAuthenticationEntryPoint
                accessDeniedHandler = problemAccessDeniedHandler
            }
        }
        return http.build()
    }

    /** `csrf.spa()`의 기본 저장소와 같다(HttpOnly가 아닌 `XSRF-TOKEN` 쿠키). SameSite만 세션 쿠키와 같은 Lax로 정한다. */
    @Bean
    fun csrfTokenRepository(): CsrfTokenRepository =
        CookieCsrfTokenRepository.withHttpOnlyFalse().apply { setCookieCustomizer { it.sameSite("Lax") } }

    /** formLogin이 쓰는 기본 전략과 같은 구성. 세션 id를 바꾸고(세션 고정 공격 방지) CSRF 토큰을 새로 만든다. */
    @Bean
    fun sessionAuthenticationStrategy(csrfTokenRepository: CsrfTokenRepository): SessionAuthenticationStrategy =
        CompositeSessionAuthenticationStrategy(
            listOf(ChangeSessionIdAuthenticationStrategy(), CsrfAuthenticationStrategy(csrfTokenRepository)),
        )

    @Bean
    fun securityContextRepository(userRepository: UserRepository, clock: Clock): SecurityContextRepository =
        ActiveUserSecurityContextRepository(HttpSessionSecurityContextRepository(), userRepository, clock)

    @Bean
    fun passwordEncoder(): PasswordEncoder = BCryptPasswordEncoder()

    /** 로그인 처리에서 이메일과 비밀번호를 검증할 때 쓴다. 인증이 끝나면 principal의 비밀번호 해시를 지운다. */
    @Bean
    fun authenticationManager(userDetailsService: UserDetailsService, passwordEncoder: PasswordEncoder): AuthenticationManager {
        val provider = DaoAuthenticationProvider(userDetailsService)
        provider.setPasswordEncoder(passwordEncoder)
        return ProviderManager(provider)
    }

    /** 가입과 비밀번호 재설정 메일([club.happycupcake.commerce.auth.service.AccountEmails])의 토큰. PostgreSQL의 `one_time_tokens`에 둔다. */
    @Bean
    fun oneTimeTokenService(jdbc: JdbcOperations, clock: Clock): OneTimeTokenService = JdbcOneTimeTokenService(jdbc).apply { setClock(clock) }
}
