package club.happycupcake.commerce.auth

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.auth.security.UserPrincipal
import java.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.core.userdetails.UsernameNotFoundException
import org.springframework.security.crypto.password.PasswordEncoder

@SpringBootTest
@Import(TestcontainersConfiguration::class)
class PasswordAuthenticationTest(
    @Autowired private val authenticationManager: AuthenticationManager,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
    @Autowired private val userDetailsService: UserDetailsService,
) {

    private fun memberWithPassword(email: String, name: String): User =
        User(email, name).apply { changePassword(requireNotNull(passwordEncoder.encode("password1234")), Instant.now()) }

    @Test
    fun `이메일 대소문자와 상관없이 비밀번호가 맞으면 UserPrincipal로 인증되고 해시는 지워진다`() {
        val user = userRepository.save(memberWithPassword("login@example.com", "로그인"))

        val authentication =
            authenticationManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("Login@Example.com", "password1234"))

        val principal = authentication.principal as UserPrincipal
        assertThat(principal.id).isEqualTo(user.id)
        assertThat(principal.password).isNull()
        // Spring Security 7은 비밀번호로 인증하면 FACTOR_PASSWORD 권한을 붙인다(다중 인증용).
        assertThat(authentication.authorities.map { it.authority }).containsExactlyInAnyOrder(UserPrincipal.ROLE_USER, "FACTOR_PASSWORD")
    }

    @Test
    fun `틀린 비밀번호, 없는 이메일, 탈퇴한 회원은 모두 BadCredentialsException이다`() {
        userRepository.save(memberWithPassword("wrong@example.com", "틀림"))
        val withdrawn = userRepository.save(memberWithPassword("withdrawn@example.com", "탈퇴"))
        userRepository.delete(withdrawn)

        listOf(
            "wrong@example.com" to "different-password",
            "nobody@example.com" to "password1234",
            "withdrawn@example.com" to "password1234",
        ).forEach { (email, password) ->
            assertThatThrownBy { authenticationManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(email, password)) }
                .isInstanceOf(BadCredentialsException::class.java)
        }
    }

    /** Spring Security는 회원을 찾지 못했을 때([UsernameNotFoundException])만 해시를 한 번 계산해 응답 시간을 맞춘다. 비밀번호가 없는 회원도 그래야 한다. */
    @Test
    fun `소셜 로그인으로만 가입한 회원은 없는 이메일과 똑같이 처리해 응답 시간으로 구별되지 않는다`() {
        userRepository.save(User("social-only@example.com", "소셜"))

        assertThatThrownBy { userDetailsService.loadUserByUsername("social-only@example.com") }
            .isInstanceOf(UsernameNotFoundException::class.java)
        assertThatThrownBy {
            authenticationManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("social-only@example.com", "password1234"))
        }.isInstanceOf(BadCredentialsException::class.java)
    }
}
