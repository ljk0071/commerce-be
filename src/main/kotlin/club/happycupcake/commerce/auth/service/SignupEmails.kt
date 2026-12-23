package club.happycupcake.commerce.auth.service

import club.happycupcake.commerce.auth.domain.UserRepository
import com.giffing.bucket4j.spring.boot.starter.context.RateLimiting
import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.mail.MailSender
import org.springframework.mail.SimpleMailMessage
import org.springframework.security.authentication.ott.GenerateOneTimeTokenRequest
import org.springframework.security.authentication.ott.OneTimeTokenAuthenticationToken
import org.springframework.security.authentication.ott.OneTimeTokenService
import org.springframework.stereotype.Service

private val VALID_FOR = Duration.ofMinutes(10)

/** @property url 메일 링크가 여는 프론트엔드 화면. 뒤에 `?token=`이 붙는다 */
@ConfigurationProperties("commerce.signup")
data class SignupProperties(val mailFrom: String, val url: String)

/**
 * 가입하려는 사람이 그 이메일의 주인인지 메일 링크로 확인한다. 확인하기 전에는 회원도 비밀번호도 저장하지 않는다.
 * 토큰을 만들고, 만료시키고, 한 번만 쓰게 하는 일은 Spring Security의 [OneTimeTokenService]가 한다.
 */
@Service
class SignupEmails(
    private val userRepository: UserRepository,
    private val tokens: OneTimeTokenService,
    private val mailSender: MailSender,
    private val properties: SignupProperties,
) {

    /** 횟수는 application.yaml의 `bucket4j.methods`에 있다. 넘으면 `RateLimitException`(429)이다. */
    @RateLimiting(name = "signup-email")
    fun send(email: String) {
        if (userRepository.existsByEmail(email.lowercase())) {
            throw EmailTakenException()
        }
        val token = tokens.generate(GenerateOneTimeTokenRequest(email.lowercase(), VALID_FOR))
        mailSender.send(
            SimpleMailMessage().apply {
                from = properties.mailFrom
                setTo(email)
                subject = "가입을 계속해 주세요"
                text =
                    """
                    아래 링크를 열어 가입을 마쳐 주세요. 링크는 ${VALID_FOR.toMinutes()}분 동안 한 번만 쓸 수 있습니다.

                    ${properties.url}?token=${token.tokenValue}

                    가입을 요청하지 않았다면 이 메일을 무시해 주세요.
                    """.trimIndent()
            },
        )
    }

    /** 메일을 받은 이메일. 토큰이 없거나, 이미 썼거나, 만료됐으면 [SignupTokenInvalidException]이다. */
    fun redeem(token: String): String =
        (tokens.consume(OneTimeTokenAuthenticationToken(token)) ?: throw SignupTokenInvalidException()).username
}
