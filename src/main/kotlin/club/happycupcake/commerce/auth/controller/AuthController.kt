package club.happycupcake.commerce.auth.controller

import club.happycupcake.commerce.auth.controller.dto.request.EmailTokenRequest
import club.happycupcake.commerce.auth.controller.dto.request.LoginRequest
import club.happycupcake.commerce.auth.controller.dto.request.OAuthTokenRequest
import club.happycupcake.commerce.auth.controller.dto.request.PasswordResetEmailRequest
import club.happycupcake.commerce.auth.controller.dto.request.PasswordResetRequest
import club.happycupcake.commerce.auth.controller.dto.request.SignupEmailRequest
import club.happycupcake.commerce.auth.controller.dto.request.SignupRequest
import club.happycupcake.commerce.auth.oauth.OAuthLoginCodes
import club.happycupcake.commerce.auth.service.OAuthCodeInvalidException
import club.happycupcake.commerce.auth.controller.dto.response.AuthResponse
import club.happycupcake.commerce.auth.controller.dto.response.EmailTokenResponse
import club.happycupcake.commerce.auth.controller.dto.response.UserResponse
import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.security.LoginSession
import club.happycupcake.commerce.auth.security.UserPrincipal
import club.happycupcake.commerce.auth.service.AuthService
import club.happycupcake.commerce.auth.service.AccountEmails
import club.happycupcake.commerce.auth.service.EmailTokenPurpose
import club.happycupcake.commerce.auth.service.PasswordLogin
import club.happycupcake.commerce.auth.service.PasswordResetTokenInvalidException
import club.happycupcake.commerce.auth.service.SignupTokenInvalidException
import club.happycupcake.commerce.common.error.ProblemDetails
import club.happycupcake.commerce.common.turnstile.HumanCheck
import com.giffing.bucket4j.spring.boot.starter.context.RateLimiting
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.Authentication
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.ErrorResponseException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/**
 * 회원가입, 로그인, 소셜 로그인 코드 교환, 내 정보. 로그아웃은 Spring Security `logout`이 처리한다([club.happycupcake.commerce.config.SecurityConfig]).
 * 로그인에 성공하면 세션 id와 CSRF 토큰이 바뀌고, 새 `SESSION`, `XSRF-TOKEN` 쿠키가 응답에 실린다([LoginSession]).
 */
@RestController
@RequestMapping(version = "v1", path = ["/api/{version}"])
class AuthController(
    private val authService: AuthService,
    private val authenticationManager: AuthenticationManager,
    private val passwordLogin: PasswordLogin,
    private val humanCheck: HumanCheck,
    private val accountEmails: AccountEmails,
    private val loginSession: LoginSession,
    private val oauthLoginCodes: OAuthLoginCodes,
) {

    /** 가입하려는 이메일로 확인 링크를 보낸다. 회원은 [signup]에서 만든다. [request]는 IP별 횟수 제한(application.yaml의 `bucket4j.methods`)이 쓴다. */
    @RateLimiting(name = "mail-per-ip")
    @PostMapping("/auth/signup/email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun requestSignupEmail(@Valid @RequestBody body: SignupEmailRequest, request: HttpServletRequest) = accountEmails.sendSignup(body.email)

    /** 확인 메일의 토큰을 쓰지 않고, 어느 이메일로 보낸 것인지만 알려 준다. */
    @PostMapping("/auth/signup/token")
    fun readSignupToken(@Valid @RequestBody body: EmailTokenRequest) =
        EmailTokenResponse(accountEmails.peek(EmailTokenPurpose.SIGNUP, body.token) ?: throw SignupTokenInvalidException())

    /** 확인 메일의 토큰으로 가입하고 바로 로그인한다. */
    @PostMapping("/auth/signup")
    @ResponseStatus(HttpStatus.CREATED)
    fun signup(
        @Valid @RequestBody body: SignupRequest,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): AuthResponse {
        val user = authService.signup(token = body.token, password = body.password, name = body.name)
        startSession(authenticationManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(user.email, body.password)), request, response)
        return AuthResponse(user.toResponse())
    }

    /** 이메일이 없거나 비밀번호가 틀리면 `BadCredentialsException`이 나고 401 INVALID_CREDENTIALS가 된다. 이메일별과 IP별([PasswordLogin]) 횟수 제한은 application.yaml의 `bucket4j.methods`에 있다. */
    @RateLimiting(name = "login")
    @PostMapping("/auth/login")
    fun login(
        @Valid @RequestBody body: LoginRequest,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): AuthResponse {
        val authentication = passwordLogin.authenticate(body.email, body.password, request.remoteAddr, human = humanCheck.passed(body.humanCheckToken))
            ?: throw BadCredentialsException("이메일이 없거나 비밀번호가 틀렸다")
        val principal = startSession(authentication, request, response)
        return AuthResponse(currentUser(principal).toResponse())
    }

    /**
     * 소셜 로그인 1회용 코드로 로그인한다. Next.js 서버가 콜백에서 받은 코드와 쿠키의 `binding`을 보낸다.
     * 코드를 꺼내면서 지우므로 같은 코드는 한 번만 쓸 수 있다. 처음 로그인한 회원도 200이다.
     */
    @PostMapping("/auth/oauth/token")
    fun exchangeOAuthCode(
        @Valid @RequestBody body: OAuthTokenRequest,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): AuthResponse {
        val user = oauthLoginCodes.redeem(body.code, body.binding)?.let(authService::findUser) ?: throw OAuthCodeInvalidException()
        val principal = UserPrincipal(id = user.id, email = user.email, passwordChangedAt = user.passwordChangedAt, passwordHash = null)
        loginSession.start(UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.authorities), request, response)
        return AuthResponse(user.toResponse())
    }

    /** 비밀번호를 다시 정할 링크를 보낸다. [request]는 [requestSignupEmail]처럼 IP별 횟수 제한이 쓴다. */
    @RateLimiting(name = "mail-per-ip")
    @PostMapping("/auth/password-reset/email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun requestPasswordResetEmail(@Valid @RequestBody body: PasswordResetEmailRequest, request: HttpServletRequest) =
        accountEmails.sendPasswordReset(body.email)

    /** 재설정 메일의 토큰을 쓰지 않고, 어느 이메일로 보낸 것인지만 알려 준다. */
    @PostMapping("/auth/password-reset/token")
    fun readPasswordResetToken(@Valid @RequestBody body: EmailTokenRequest) =
        EmailTokenResponse(accountEmails.peek(EmailTokenPurpose.PASSWORD_RESET, body.token) ?: throw PasswordResetTokenInvalidException())

    /** 재설정 메일의 토큰으로 비밀번호를 바꾼다. 로그인시키지는 않는다. */
    @PostMapping("/auth/password-reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun resetPassword(@Valid @RequestBody body: PasswordResetRequest) = authService.resetPassword(token = body.token, password = body.password)

    @GetMapping("/me")
    fun me(@AuthenticationPrincipal principal: UserPrincipal): UserResponse = currentUser(principal).toResponse()

    private fun startSession(authentication: Authentication, request: HttpServletRequest, response: HttpServletResponse): UserPrincipal {
        loginSession.start(authentication, request, response)
        return authentication.principal as UserPrincipal
    }

    /** 세션을 확인한 뒤 응답을 만들기 전에 탈퇴한 경우만 여기서 걸린다. */
    private fun currentUser(principal: UserPrincipal): User =
        authService.findUser(principal.id) ?: throw ErrorResponseException(HttpStatus.UNAUTHORIZED, ProblemDetails.unauthorized(), null)

    private fun User.toResponse() = UserResponse(id = id, email = email, name = name)
}
