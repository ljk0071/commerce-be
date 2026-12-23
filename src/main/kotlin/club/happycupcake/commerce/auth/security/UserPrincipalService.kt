package club.happycupcake.commerce.auth.security

import club.happycupcake.commerce.auth.domain.UserRepository
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.core.userdetails.UsernameNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 이메일로 회원을 찾아 [UserPrincipal]로 만든다. 탈퇴한(soft delete된) 회원은 찾지 못한다.
 * 비밀번호가 없는(소셜 로그인으로만 가입한) 회원도 찾지 못한 것으로 한다. 비교할 해시가 없어 바로 실패하면, 응답이 빨라 소셜 회원인 것이 드러난다.
 * 찾지 못하면 `DaoAuthenticationProvider`가 해시를 한 번 계산해 응답 시간을 맞춘다.
 */
@Service
class UserPrincipalService(private val userRepository: UserRepository) : UserDetailsService {

    @Transactional(readOnly = true)
    override fun loadUserByUsername(username: String): UserPrincipal {
        val user = userRepository.findByEmail(username.lowercase())?.takeIf { it.passwordHash != null }
            ?: throw UsernameNotFoundException("비밀번호로 가입하지 않은 이메일")
        return UserPrincipal(
            id = user.id,
            email = user.email,
            passwordChangedAt = user.passwordChangedAt,
            passwordHash = user.passwordHash,
        )
    }
}
