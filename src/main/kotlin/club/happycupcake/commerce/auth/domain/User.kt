package club.happycupcake.commerce.auth.domain

import club.happycupcake.commerce.common.UuidV7
import club.happycupcake.commerce.common.jpa.BaseEntity
import club.happycupcake.commerce.common.jpa.JpaFieldSetter
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.hibernate.annotations.SQLDelete
import org.hibernate.envers.Audited
import org.hibernate.envers.NotAudited
import org.hibernate.jdbc.Expectation

/**
 * 회원. 이메일은 소문자로 저장하고, 탈퇴하지 않은 회원끼리만 유일하다(`users_email_uk` 부분 인덱스).
 * 소셜 로그인으로만 가입한 회원은 비밀번호가 없다([passwordHash], [passwordChangedAt] 모두 null).
 */
@Entity
@Table(name = "users")
@Audited
@SQLDelete(
    sql = "update users set deleted_at = current_timestamp, version = version + 1 where id = ? and version = ?",
    verify = Expectation.RowCount::class,
)
class User(email: String, name: String) : BaseEntity() {

    @Column(name = "email", nullable = false, length = 254)
    var email: String = email.lowercase()
        @JpaFieldSetter protected set

    /** BCrypt 해시. 변경 이력에는 남기지 않는다. 바뀐 시각은 [passwordChangedAt]으로 이력에 남는다. */
    @NotAudited
    @Column(name = "password_hash", length = 100)
    var passwordHash: String? = null
        protected set

    @Column(name = "password_changed_at")
    var passwordChangedAt: Instant? = null
        protected set

    @Column(name = "name", nullable = false, length = 30)
    var name: String = name
        protected set

    /**
     * 토스페이먼츠 customerKey. 가입할 때 한 번 만들고 바꾸지 않는다. 추측할 수 없는 값이어야 해서, 같은 밀리초에 만든 [id]에서 짐작할 수 있는
     * [UuidV7.generate] 대신 [UuidV7.generateUnguessable]로 만든다.
     */
    @NotAudited
    @Column(name = "customer_key", nullable = false, updatable = false)
    val customerKey: UUID = UuidV7.generateUnguessable()

    /**
     * 비밀번호를 처음 정하거나 바꾼다. 해시와 바뀐 시각은 항상 함께 바뀐다.
     * 시각은 DB(`timestamptz`)가 저장하는 마이크로초까지만 남긴다. 세션에 둔 값과 DB에서 다시 읽은 값을 그대로 비교하기 때문이다.
     */
    fun changePassword(passwordHash: String, changedAt: Instant) {
        this.passwordHash = passwordHash
        this.passwordChangedAt = changedAt.truncatedTo(ChronoUnit.MICROS)
    }

    fun rename(name: String) {
        this.name = name
    }
}
