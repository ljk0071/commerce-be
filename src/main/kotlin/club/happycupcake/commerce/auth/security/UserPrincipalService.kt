package club.happycupcake.commerce.auth.security

import club.happycupcake.commerce.auth.domain.UserRepository
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.core.userdetails.UsernameNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 이메일로 회원을 찾아 [UserPrincipal]로 만든다. 탈퇴한(soft delete된) 회원은 찾지 못한다. */
@Service
class UserPrincipalService(private val userRepository: UserRepository) : UserDetailsService {

    @Transactional(readOnly = true)
    override fun loadUserByUsername(username: String): UserPrincipal {
        val user = userRepository.findByEmail(username.lowercase()) ?: throw UsernameNotFoundException("가입하지 않은 이메일")
        return UserPrincipal(
            id = requireNotNull(user.id),
            email = user.email,
            passwordChangedAt = user.passwordChangedAt,
            passwordHash = user.passwordHash,
        )
    }
}
