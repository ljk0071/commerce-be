package club.happycupcake.commerce.auth.service

import club.happycupcake.commerce.auth.domain.UserRepository
import com.giffing.bucket4j.spring.boot.starter.context.RateLimiting
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.jdbc.core.JdbcOperations
import org.springframework.mail.MailSender
import org.springframework.mail.SimpleMailMessage
import org.springframework.security.authentication.ott.GenerateOneTimeTokenRequest
import org.springframework.security.authentication.ott.OneTimeTokenAuthenticationToken
import org.springframework.security.authentication.ott.OneTimeTokenService
import org.springframework.stereotype.Service

private val VALID_FOR = Duration.ofMinutes(10)

/** @property frontendUrl 메일 링크가 여는 프론트엔드의 origin. 끝에 `/`를 붙이지 않는다 */
@ConfigurationProperties("commerce.account-mail")
data class AccountMailProperties(val from: String, val frontendUrl: String)

/** 토큰을 쓸 수 있는 곳. 가입 링크로 비밀번호를 바꾸거나 그 반대로 쓰지 못하게 한다. */
enum class EmailTokenPurpose { SIGNUP, PASSWORD_RESET }

/**
 * 가입과 비밀번호 재설정을 하려는 사람이 그 이메일의 주인인지 메일 링크로 확인한다.
 * 토큰을 만들고, 만료시키고, 한 번만 쓰게 하는 일은 Spring Security의 [OneTimeTokenService]가 한다. 용도를 두는 칸이 없어 이름에 함께 적는다.
 *
 * 가입한 이메일인지는 메일함의 주인에게만 알린다. 어느 경우든 메일을 한 통 보내, 응답 내용과 걸리는 시간으로는 구별되지 않게 한다.
 *
 * 같은 이메일로 보내는 횟수는 application.yaml의 `bucket4j.methods`에 있다. 넘으면 `RateLimitException`(429)이다.
 */
@Service
class AccountEmails(
    private val userRepository: UserRepository,
    private val tokens: OneTimeTokenService,
    private val jdbc: JdbcOperations,
    private val clock: Clock,
    private val mailSender: MailSender,
    private val properties: AccountMailProperties,
) {

    /** 회원은 아직 만들지 않는다. */
    @RateLimiting(name = "signup-email")
    fun sendSignup(email: String) =
        if (userRepository.existsByEmail(email.lowercase())) {
            send(
                email,
                "이미 가입한 이메일입니다",
                """
                이 이메일로 가입한 계정이 이미 있습니다. 아래에서 로그인해 주세요.

                ${properties.frontendUrl}/login

                가입을 요청하지 않았다면 이 메일을 무시해 주세요.
                """,
            )
        } else {
            send(
                email,
                "가입을 계속해 주세요",
                """
                아래 링크를 열어 가입을 마쳐 주세요. 링크는 ${VALID_FOR.toMinutes()}분 동안 한 번만 쓸 수 있습니다.

                ${properties.frontendUrl}/signup?token=${issue(EmailTokenPurpose.SIGNUP, email)}

                가입을 요청하지 않았다면 이 메일을 무시해 주세요.
                """,
            )
        }

    /**
     * 소셜 로그인으로만 가입한 회원에게는 비밀번호를 만들어 주지 않는다. 제공자가 이메일 주인을 확인하지 않았으면 남이 만든 계정일 수 있는데,
     * 거기에 비밀번호를 더하면 두 사람이 한 계정을 쓰게 된다.
     */
    @RateLimiting(name = "password-reset-email")
    fun sendPasswordReset(email: String) {
        val user = userRepository.findByEmail(email.lowercase())
        when {
            user == null ->
                send(
                    email,
                    "가입하지 않은 이메일입니다",
                    """
                    비밀번호 재설정을 요청하셨지만, 이 이메일로 가입한 계정이 없습니다. 다른 이메일로 가입하지 않았는지 확인해 주세요.

                    요청하지 않았다면 이 메일을 무시해 주세요.
                    """,
                )
            user.passwordHash == null ->
                send(
                    email,
                    "소셜 로그인으로 가입한 계정입니다",
                    """
                    이 이메일은 소셜 로그인(Google, 네이버, Apple)으로 가입해 비밀번호가 없습니다. 가입할 때 쓴 방법으로 로그인해 주세요.

                    ${properties.frontendUrl}/login

                    요청하지 않았다면 이 메일을 무시해 주세요.
                    """,
                )
            else ->
                send(
                    email,
                    "비밀번호를 다시 정해 주세요",
                    """
                    아래 링크를 열어 새 비밀번호를 정해 주세요. 링크는 ${VALID_FOR.toMinutes()}분 동안 한 번만 쓸 수 있습니다.

                    ${properties.frontendUrl}/password-reset?token=${issue(EmailTokenPurpose.PASSWORD_RESET, email)}

                    요청하지 않았다면 이 메일을 무시해 주세요. 비밀번호는 바뀌지 않습니다.
                    """,
                )
        }
    }

    /** 메일 링크에 넣는 토큰 */
    fun issue(purpose: EmailTokenPurpose, email: String, validFor: Duration = VALID_FOR): String =
        tokens.generate(GenerateOneTimeTokenRequest(prefix(purpose) + email.lowercase(), validFor)).tokenValue

    /** 메일을 받은 이메일(소문자). 토큰이 없거나, 이미 썼거나, 만료됐거나, 다른 용도면 null이다. */
    fun redeem(purpose: EmailTokenPurpose, token: String): String? {
        return emailIn(purpose, (tokens.consume(OneTimeTokenAuthenticationToken(token)) ?: return null).username)
    }

    /** [redeem]과 같지만 토큰을 쓰지 않는다. [OneTimeTokenService]에는 쓰지 않고 읽는 메서드가 없어 테이블을 직접 읽는다. */
    fun peek(purpose: EmailTokenPurpose, token: String): String? =
        jdbc.queryForList(
            "select username from one_time_tokens where token_value = ? and expires_at > ?",
            String::class.java,
            token,
            Timestamp.from(Instant.now(clock)),
        ).firstOrNull()?.let { emailIn(purpose, it) }

    private fun emailIn(purpose: EmailTokenPurpose, username: String): String? =
        if (username.startsWith(prefix(purpose))) username.removePrefix(prefix(purpose)) else null

    private fun prefix(purpose: EmailTokenPurpose) = "${purpose.name}:"

    private fun send(to: String, subject: String, text: String) =
        mailSender.send(
            SimpleMailMessage().apply {
                from = properties.from
                setTo(to)
                this.subject = subject
                this.text = text.trimIndent()
            },
        )
}
