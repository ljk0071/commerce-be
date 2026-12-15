package club.happycupcake.commerce.config

import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.auth.security.ActiveUserSecurityContextRepository
import club.happycupcake.commerce.common.error.ProblemAccessDeniedHandler
import club.happycupcake.commerce.common.error.ProblemAuthenticationEntryPoint
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.authentication.dao.DaoAuthenticationProvider
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler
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
 * - 세션에서 꺼낸 인증은 [ActiveUserSecurityContextRepository]가 회원 상태와 대조한다. 탈퇴했거나 비밀번호가 바뀐 세션은 끝난다.
 * - 로그아웃: `POST /api/{version}/auth/logout`. 세션을 무효화하고 CSRF 토큰 쿠키를 지운 뒤 204로 답한다.
 * - 인증 실패는 401, CSRF 실패는 403 `application/problem+json`으로 응답한다.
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
    ): SecurityFilterChain {
        // Spring Security 7.2.0의 Kotlin DSL(CsrfDsl)에는 spa()가 없어 Java 설정 API로 켠다.
        // spa()가 만드는 저장소와 같은 설정의 빈으로 바꿔, 로그인([sessionAuthenticationStrategy])과 같은 인스턴스를 쓰게 한다.
        http.csrf { it.spa().csrfTokenRepository(csrfTokenRepository) }

        http {
            formLogin { disable() }
            httpBasic { disable() }
            logout {
                logoutRequestMatcher = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/*/auth/logout")
                logoutSuccessHandler = HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)
            }
            requestCache { requestCache = NullRequestCache() }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.IF_REQUIRED }
            securityContext { this.securityContextRepository = securityContextRepository }

            authorizeHttpRequests {
                authorize("/error", permitAll)
                authorize(HttpMethod.GET, "/docs", permitAll)
                authorize(HttpMethod.GET, "/docs/**", permitAll)
                authorize(HttpMethod.POST, "/api/*/auth/signup", permitAll)
                authorize(HttpMethod.POST, "/api/*/auth/login", permitAll)
                authorize(HttpMethod.POST, "/api/*/auth/oauth/token", permitAll)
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
    fun securityContextRepository(userRepository: UserRepository): SecurityContextRepository =
        ActiveUserSecurityContextRepository(HttpSessionSecurityContextRepository(), userRepository)

    @Bean
    fun passwordEncoder(): PasswordEncoder = BCryptPasswordEncoder()

    /** 로그인 처리에서 이메일과 비밀번호를 검증할 때 쓴다. 인증이 끝나면 principal의 비밀번호 해시를 지운다. */
    @Bean
    fun authenticationManager(userDetailsService: UserDetailsService, passwordEncoder: PasswordEncoder): AuthenticationManager {
        val provider = DaoAuthenticationProvider(userDetailsService)
        provider.setPasswordEncoder(passwordEncoder)
        return ProviderManager(provider)
    }
}
