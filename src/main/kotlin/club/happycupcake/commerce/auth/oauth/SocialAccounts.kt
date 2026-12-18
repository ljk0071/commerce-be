package club.happycupcake.commerce.auth.oauth

import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import java.time.Clock
import java.time.Instant
import java.util.UUID
import kotlin.jvm.optionals.getOrNull
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * 소셜 계정으로 회원을 찾거나 만든다(BACKEND_GUIDE "성공과 실패 핸들러").
 * 같은 이메일이 비밀번호나 다른 제공자로 이미 가입되어 있으면 계정을 잇지 않고 [Result.EmailTaken]이다.
 */
@Service
class SocialAccounts(
    private val userRepository: UserRepository,
    private val jdbc: JdbcClient,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {

    sealed interface Result {
        data class SignedIn(val user: User) : Result

        data object EmailTaken : Result
    }

    private val transaction = TransactionTemplate(transactionManager)

    /** 같은 계정으로 처음 로그인하는 요청 두 개가 겹쳐 유일 제약에 걸리면, 먼저 만든 쪽을 다시 찾는다. */
    fun findOrCreate(profile: SocialProfile): Result =
        try {
            transaction.execute { attempt(profile) }!!
        } catch (ex: DataIntegrityViolationException) {
            transaction.execute { linkedUser(profile)?.let(Result::SignedIn) ?: Result.EmailTaken }!!
        }

    private fun attempt(profile: SocialProfile): Result {
        linkedUser(profile)?.let { return Result.SignedIn(it) }
        if (userRepository.existsByEmail(profile.email)) return Result.EmailTaken
        // 탈퇴한 회원에 묶여 있던 연결은 지우고 새 회원에 묶는다.
        jdbc.sql("delete from social_accounts where provider = ? and subject = ?").params(profile.provider.value, profile.subject).update()
        val user = userRepository.saveAndFlush(User(email = profile.email, name = profile.name))
        jdbc.sql("insert into social_accounts (provider, subject, user_id, created_at) values (?, ?, ?, ?)")
            .params(profile.provider.value, profile.subject, user.id, java.sql.Timestamp.from(Instant.now(clock)))
            .update()
        return Result.SignedIn(user)
    }

    private fun linkedUser(profile: SocialProfile): User? =
        jdbc.sql("select user_id from social_accounts where provider = ? and subject = ?")
            .params(profile.provider.value, profile.subject)
            .query(UUID::class.java)
            .optional()
            .getOrNull()
            ?.let(userRepository::findByIdOrNull)
}
