package club.happycupcake.commerce.common.jpa

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import org.hibernate.envers.RevisionEntity
import org.hibernate.envers.RevisionNumber
import org.hibernate.envers.RevisionTimestamp

/** Envers 리비전. 한 트랜잭션에서 바뀐 `@Audited` 엔티티들이 같은 리비전을 공유한다. */
@Entity
@Table(name = "revisions")
@RevisionEntity
class Revision {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @RevisionNumber
    @Column(name = "id", nullable = false, updatable = false)
    var id: Long? = null
        protected set

    @RevisionTimestamp
    @Column(name = "revised_at", nullable = false, updatable = false)
    var revisedAt: Instant? = null
        protected set

    /** 변경한 사용자 id. 로그인이 생기기 전이라 아직 비워 둔다 */
    @Column(name = "actor_id", updatable = false)
    var actorId: Long? = null
        internal set
}

