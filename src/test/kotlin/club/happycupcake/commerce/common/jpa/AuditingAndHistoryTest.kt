package club.happycupcake.commerce.common.jpa

import club.happycupcake.commerce.TestcontainersConfiguration
import club.happycupcake.commerce.auth.domain.User
import club.happycupcake.commerce.auth.domain.UserRepository
import club.happycupcake.commerce.auth.security.UserPrincipal
import club.happycupcake.commerce.common.UuidV7
import java.time.Instant
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.data.history.RevisionMetadata.RevisionType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.transaction.support.TransactionTemplate

@SpringBootTest
@Import(TestcontainersConfiguration::class)
class AuditingAndHistoryTest(
    @Autowired private val userRepository: UserRepository,
    @Autowired private val transactionTemplate: TransactionTemplate,
    @Autowired private val jdbcTemplate: JdbcTemplate,
) {

    @AfterEach
    fun clearSecurityContext() = SecurityContextHolder.clearContext()

    @Test
    fun `비로그인 상태로 만든 행은 created_by가 비어 있고 시각은 채워진다`() {
        val user = userRepository.save(User("Guest@Example.com", "손님"))

        assertThat(user.email).isEqualTo("guest@example.com")
        assertThat(user.createdAt).isNotNull()
        assertThat(user.updatedAt).isNotNull()
        assertThat(user.createdBy).isNull()
        assertThat(user.updatedBy).isNull()
    }

    @Test
    fun `생성, 수정, soft delete가 작성자와 함께 이력에 남는다`() {
        val actor = UuidV7.generate()
        loginAs(userId = actor)

        val id = userRepository.save(User("history@example.com", "처음")).id
        transactionTemplate.executeWithoutResult { userRepository.findById(id).orElseThrow().rename("바뀐 이름") }
        val renamed = userRepository.findById(id).orElseThrow()
        userRepository.delete(renamed)

        assertThat(renamed.createdBy).isEqualTo(actor)
        assertThat(renamed.updatedBy).isEqualTo(actor)
        assertThat(renamed.updatedAt).isAfterOrEqualTo(renamed.createdAt)

        // soft delete: 조회되지 않지만 행은 남는다.
        assertThat(userRepository.findById(id)).isEmpty()
        assertThat(userRepository.findByEmail("history@example.com")).isNull()
        val deletedAt = jdbcTemplate.queryForObject("select deleted_at is not null from users where id = ?", Boolean::class.java, id)
        assertThat(deletedAt).isTrue()

        // Envers 이력: 추가, 수정, 삭제 세 리비전과 작성자
        val revisions = userRepository.findRevisions(id).content
        assertThat(revisions.map { it.metadata.revisionType })
            .containsExactly(RevisionType.INSERT, RevisionType.UPDATE, RevisionType.DELETE)
        assertThat(revisions.map { it.metadata.getDelegate<Revision>().actorId }).containsOnly(actor)
        assertThat(revisions[1].entity.name).isEqualTo("바뀐 이름")
        assertThat(revisions[0].metadata.revisionInstant).isPresent
        val delegates = revisions.map { it.metadata.getDelegate<Revision>() }
        assertThat(delegates.map { it.id!! }).isSorted().doesNotHaveDuplicates()
        assertThat(delegates.map { it.revisedAt }).doesNotContainNull()
        assertThat(renamed.deletedAt).isNull()
    }

    @Test
    fun `비밀번호를 바꾸면 바뀐 시각은 이력에 남고 해시는 남지 않는다`() {
        val actor = UuidV7.generate()
        loginAs(userId = actor)
        val id = userRepository.save(User("password@example.com", "비번")).id
        val changedAt = Instant.parse("2026-12-15T00:00:00Z")

        transactionTemplate.executeWithoutResult { userRepository.findById(id).orElseThrow().changePassword("hash-1", changedAt) }

        val revisions = userRepository.findRevisions(id).content
        assertThat(revisions.map { it.metadata.revisionType }).containsExactly(RevisionType.INSERT, RevisionType.UPDATE)
        assertThat(revisions.map { it.entity.passwordChangedAt }).containsExactly(null, changedAt)
        assertThat(revisions.map { it.entity.passwordHash }).containsOnlyNulls()
        assertThat(revisions[1].metadata.getDelegate<Revision>().actorId).isEqualTo(actor)
    }

    private fun loginAs(userId: UUID) {
        val principal = UserPrincipal(id = userId, email = "actor@example.com", passwordChangedAt = null, passwordHash = null)
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.authorities)
    }
}
