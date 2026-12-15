package club.happycupcake.commerce.common.jpa

import club.happycupcake.commerce.auth.security.UserPrincipal
import java.util.Optional
import org.springframework.data.domain.AuditorAware
import org.springframework.security.core.context.SecurityContextHolder

/** `@CreatedBy`, `@LastModifiedBy`에 현재 로그인한 사용자 id를 넣는다. 로그인하지 않았으면 비워 둔다. */
class SecurityAuditorAware : AuditorAware<Long> {

    override fun getCurrentAuditor(): Optional<Long> = Optional.ofNullable(currentUserId())

    companion object {
        fun currentUserId(): Long? {
            val principal = SecurityContextHolder.getContext().authentication?.principal
            return (principal as? UserPrincipal)?.id
        }
    }
}
