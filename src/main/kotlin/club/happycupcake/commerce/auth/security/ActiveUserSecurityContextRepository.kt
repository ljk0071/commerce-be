package club.happycupcake.commerce.auth.security

import club.happycupcake.commerce.auth.domain.UserRepository
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.jvm.optionals.getOrNull
import org.slf4j.LoggerFactory
import org.springframework.security.authentication.InternalAuthenticationServiceException
import org.springframework.security.core.context.DeferredSecurityContext
import org.springframework.security.core.context.SecurityContext
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.context.HttpRequestResponseHolder
import org.springframework.security.web.context.SecurityContextRepository

private val MAX_AGE = Duration.ofHours(12)

/**
 * 세션에 저장된 인증을 꺼낼 때, 그 회원이 아직 이 세션을 쓸 수 있는지 DB와 대조한다.
 * 탈퇴했거나(조회되지 않음) 로그인한 뒤 비밀번호가 바뀌었으면([UserPrincipal.passwordChangedAt]이 DB 값과 다름) 세션을 무효화하고 빈 인증을 준다.
 * 그 요청은 비로그인으로 처리되어 인증이 필요한 API는 401이 된다.
 *
 * 다른 기기의 세션을 찾아 지우지 않고 요청마다 확인하는 이유: 사용자별로 세션을 찾으려면 Spring Session의 indexed 저장소가 필요한데,
 * Redis Cluster에서는 인덱스가 정리되지 않을 수 있다. Django의 session auth hash도 같은 방식이다.
 *
 * 만든 지 [MAX_AGE]가 지난 세션도 끝낸다. `spring.session.timeout`(30분)은 요청이 없을 때만 끝내므로, 훔친 세션을 계속 쓰면 끝나지 않는다.
 * Spring Session에는 이 설정이 없어 세션의 `creationTime`을 본다. 세션 id를 바꿔도 이 값은 그대로라, 로그인을 시작할 때 세션이 이미 있으면(소셜 로그인의
 * 동의 화면, 로그인한 채 다시 로그인) 그 세션을 만든 때부터 센다.
 *
 * 확인하다가 실패하면(DB 연결 오류 등) `DaoAuthenticationProvider`처럼 [InternalAuthenticationServiceException]으로 바꾼다.
 * 그러면 `ExceptionTranslationFilter`가 받아 500 `Problem`으로 답한다. 세션은 지우지 않는다.
 *
 * 확인은 인증 정보를 실제로 꺼낼 때만 한다. 공개 API처럼 꺼내지 않는 요청은 DB를 조회하지 않는다.
 * 저장은 [delegate]에 그대로 맡긴다.
 */
class ActiveUserSecurityContextRepository(
    private val delegate: SecurityContextRepository,
    private val userRepository: UserRepository,
    private val clock: Clock,
) : SecurityContextRepository {

    private val log = LoggerFactory.getLogger(javaClass)
    private val securityContextHolderStrategy = SecurityContextHolder.getContextHolderStrategy()

    override fun loadDeferredContext(request: HttpServletRequest): DeferredSecurityContext {
        val stored = delegate.loadDeferredContext(request)
        return object : DeferredSecurityContext {
            private val checked by lazy(LazyThreadSafetyMode.NONE) {
                try {
                    check(request, stored)
                } catch (ex: RuntimeException) {
                    throw InternalAuthenticationServiceException("세션의 회원을 확인하지 못했다", ex)
                }
            }

            override fun get(): SecurityContext = checked.context

            override fun isGenerated(): Boolean = checked.generated
        }
    }

    @Deprecated("SecurityContextRepository.loadContext는 Spring Security에서 deprecated다. loadDeferredContext를 쓴다.")
    override fun loadContext(requestResponseHolder: HttpRequestResponseHolder): SecurityContext =
        loadDeferredContext(requestResponseHolder.request).get()

    override fun saveContext(context: SecurityContext, request: HttpServletRequest, response: HttpServletResponse) =
        delegate.saveContext(context, request, response)

    override fun containsContext(request: HttpServletRequest): Boolean = delegate.containsContext(request)

    private fun check(request: HttpServletRequest, stored: DeferredSecurityContext): Checked {
        val context = stored.get()
        val principal = context.authentication?.principal as? UserPrincipal ?: return Checked(context, stored.isGenerated)
        val session = request.getSession(false)
        val expired = session != null && Instant.ofEpochMilli(session.creationTime) <= clock.instant() - MAX_AGE
        if (!expired && isActive(principal)) {
            return Checked(context, stored.isGenerated)
        }
        log.debug("회원 {}의 세션을 끝낸다. {}시간이 지났거나, 탈퇴했거나, 로그인 뒤 비밀번호가 바뀌었다.", principal.id, MAX_AGE.toHours())
        session?.invalidate()
        return Checked(securityContextHolderStrategy.createEmptyContext(), generated = true)
    }

    private fun isActive(principal: UserPrincipal): Boolean {
        val user = userRepository.findById(principal.id).getOrNull() ?: return false
        return user.passwordChangedAt == principal.passwordChangedAt
    }

    private class Checked(val context: SecurityContext, val generated: Boolean)
}
