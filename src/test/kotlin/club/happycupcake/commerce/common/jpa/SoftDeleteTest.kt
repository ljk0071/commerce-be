package club.happycupcake.commerce.common.jpa

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.transaction.support.TransactionTemplate

@SpringBootTest
@Import(TestcontainersConfiguration::class)
class SoftDeleteTest(
    @Autowired private val userRepository: UserRepository,
    @Autowired private val transactionTemplate: TransactionTemplate,
    @Autowired private val jdbcTemplate: JdbcTemplate,
) {

    @Test
    fun `삭제하면 deleted_at이 채워지고 version이 오르며 조회되지 않는다`() {
        val user = userRepository.save(User("soft@example.com", "삭제"))
        val id = requireNotNull(user.id)
        assertThat(user.version).isEqualTo(0L)

        userRepository.delete(user)

        assertThat(row(id)).containsEntry("deleted", true).containsEntry("version", 1L)
        assertThat(userRepository.findById(id)).isEmpty()
        assertThat(userRepository.findAll().map { it.id }).doesNotContain(id)
        assertThat(userRepository.existsById(id)).isFalse()
    }

    @Test
    fun `다른 트랜잭션이 먼저 수정했으면 오래된 엔티티로 삭제할 수 없다`() {
        val id = requireNotNull(userRepository.save(User("stale-delete@example.com", "처음")).id)
        val stale = userRepository.findById(id).orElseThrow()
        transactionTemplate.executeWithoutResult { userRepository.findById(id).orElseThrow().rename("먼저 수정") }

        assertThatThrownBy { userRepository.delete(stale) }.isInstanceOf(ObjectOptimisticLockingFailureException::class.java)

        assertThat(row(id)).containsEntry("deleted", false).containsEntry("name", "먼저 수정")
    }

    @Test
    fun `삭제된 뒤에는 오래된 엔티티로 수정해 되살릴 수 없다`() {
        val id = requireNotNull(userRepository.save(User("stale-update@example.com", "처음")).id)
        val stale = userRepository.findById(id).orElseThrow()
        userRepository.delete(userRepository.findById(id).orElseThrow())

        stale.rename("되살리기")
        assertThatThrownBy { userRepository.save(stale) }.isInstanceOf(ObjectOptimisticLockingFailureException::class.java)

        assertThat(row(id)).containsEntry("deleted", true).containsEntry("name", "처음")
    }

    @Test
    fun `탈퇴한 회원의 이메일로 다시 가입할 수 있다`() {
        userRepository.delete(userRepository.save(User("rejoin@example.com", "탈퇴")))

        val rejoined = userRepository.save(User("rejoin@example.com", "재가입"))

        assertThat(userRepository.findByEmail("rejoin@example.com")?.id).isEqualTo(rejoined.id)
    }

    private fun row(id: Long): Map<String, Any?> =
        jdbcTemplate.queryForMap("select version, deleted_at is not null as deleted, name from users where id = ?", id)
}
