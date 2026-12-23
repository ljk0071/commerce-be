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
    private val signupEmails: SignupEmails,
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
        if (password.toByteArray(Charsets.UTF_8).size > BCRYPT_MAX_PASSWORD_BYTES) {
            throw PasswordTooLongException()
        }
        val email = signupEmails.redeem(token)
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
