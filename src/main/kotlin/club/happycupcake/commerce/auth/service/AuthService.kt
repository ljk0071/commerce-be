package club.happycupcake.commerce.auth.service

import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import java.time.Clock
import java.time.Instant
import java.util.UUID
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AuthService(
    private val userRepository: UserRepository,
    private val accountEmails: AccountEmails,
    private val passwordEncoder: PasswordEncoder,
    private val clock: Clock,
) {

    /**
     * 확인 메일의 [token]으로 회원을 만든다. 회원의 이메일은 메일을 받은 주소다.
     *
     * 트랜잭션을 걸지 않는다. BCrypt 해시(수십 ms)를 만드는 동안 DB 커넥션을 잡지 않으려고, 조회와 저장은 repository의 트랜잭션을 각각 쓴다.
     * 이메일 중복은 먼저 조회해 막고, 그 사이 같은 이메일로 들어온 가입은 유일 인덱스([EMAIL_UNIQUE_INDEX]) 위반으로 막는다.
     */
    fun signup(token: String, password: String, name: String): User {
        checkLength(password)
        val email = accountEmails.redeem(EmailTokenPurpose.SIGNUP, token) ?: throw SignupTokenInvalidException()
        if (userRepository.existsByEmail(email)) {
            throw EmailTakenException()
        }
        val user = User(email = email, name = name)
        user.changePassword(passwordHash = passwordEncoder.encode(password)!!, changedAt = Instant.now(clock))
        try {
            return userRepository.saveAndFlush(user)
        } catch (ex: DataIntegrityViolationException) {
            if (ex.violates(EMAIL_UNIQUE_INDEX)) throw EmailTakenException(ex)
            throw ex
        }
    }

    /**
     * 재설정 메일의 [token]으로 비밀번호를 바꾼다. [signup]처럼 트랜잭션을 걸지 않는다.
     * 그 회원의 세션은 [club.happycupcake.commerce.auth.security.ActiveUserSecurityContextRepository]가 다음 요청에서 모두 끝낸다.
     */
    fun resetPassword(token: String, password: String) {
        checkLength(password)
        // 메일을 보낸 뒤 탈퇴했거나, 탈퇴하고 소셜 로그인으로 다시 가입했으면 바꾸지 않는다.
        val user =
            accountEmails.redeem(EmailTokenPurpose.PASSWORD_RESET, token)
                ?.let(userRepository::findByEmail)
                ?.takeIf { it.passwordHash != null }
                ?: throw PasswordResetTokenInvalidException()
        user.changePassword(passwordHash = passwordEncoder.encode(password)!!, changedAt = Instant.now(clock))
        userRepository.saveAndFlush(user)
    }

    /** 토큰을 쓰기 전에 확인해, 비밀번호가 길어 실패해도 같은 링크로 다시 할 수 있게 한다. */
    private fun checkLength(password: String) {
        if (password.toByteArray(Charsets.UTF_8).size > BCRYPT_MAX_PASSWORD_BYTES) {
            throw PasswordTooLongException()
        }
    }

    /** 탈퇴한 회원은 찾지 못한다. */
    @Transactional(readOnly = true)
    fun findUser(id: UUID): User? = userRepository.findByIdOrNull(id)

    private fun DataIntegrityViolationException.violates(constraintName: String): Boolean =
        generateSequence<Throwable>(this) { it.cause }
            .filterIsInstance<ConstraintViolationException>()
            .any { it.constraintName == constraintName }

    private companion object {
        const val EMAIL_UNIQUE_INDEX = "users_email_uk"

        /** BCrypt는 72바이트까지만 쓰고, Spring Security는 더 긴 비밀번호의 해시를 만들지 않는다(IllegalArgumentException). */
        const val BCRYPT_MAX_PASSWORD_BYTES = 72
    }
}
