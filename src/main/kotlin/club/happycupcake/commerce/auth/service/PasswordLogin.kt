package club.happycupcake.commerce.auth.service

import com.giffing.bucket4j.spring.boot.starter.context.RateLimiting
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.Authentication
import org.springframework.stereotype.Component

/** 로그인 요청의 이메일과 비밀번호를 확인하고, 같은 IP에서 난 실패를 센다. */
@Component
class PasswordLogin(private val authenticationManager: AuthenticationManager) {

    /**
     * 이메일이 없거나 비밀번호가 틀리면 null이다. 라이브러리는 메서드가 정상으로 끝났을 때만 실패를 셀 수 있어(`post-execute-condition`) 예외 대신 null로 돌려준다.
     *
     * [remoteAddr]와 [human]은 횟수 제한(application.yaml의 `bucket4j.methods`)이 쓴다. 제한은 [human]을 실행 앞뒤로 두 번 보는데 Turnstile 토큰은 한 번만 쓸 수 있어,
     * 토큰이 아니라 확인한 결과를 받는다.
     */
    @RateLimiting(name = "login-failures-per-ip")
    fun authenticate(email: String, password: String, remoteAddr: String, human: Boolean): Authentication? =
        try {
            authenticationManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(email, password))
        } catch (_: BadCredentialsException) {
            null
        }
}
