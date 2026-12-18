package club.happycupcake.commerce.common.jpa

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID
import org.hibernate.envers.RevisionEntity
import org.hibernate.envers.RevisionListener
import org.hibernate.envers.RevisionNumber
import org.hibernate.envers.RevisionTimestamp

/**
 * Envers 리비전. 한 트랜잭션에서 바뀐 `@Audited` 엔티티들이 같은 리비전을 공유한다.
 * 리비전 번호([id])는 Envers 규칙대로 DB가 만드는 숫자다(`@RevisionNumber`는 `int`나 `long`이어야 한다). 엔티티 id와 달리 UUID로 바꾸지 않는다.
 */
@Entity
@Table(name = "revisions")
@RevisionEntity(RevisionActorListener::class)
class Revision {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @RevisionNumber
    @Column(name = "id", nullable = false, updatable = false)
    var id: Long? = null
        @JpaFieldSetter protected set

    @RevisionTimestamp
    @Column(name = "revised_at", nullable = false, updatable = false)
    var revisedAt: Instant? = null
        @JpaFieldSetter protected set

    /** 변경한 사용자 id. 비로그인 요청이나 배치 작업이면 null */
    @Column(name = "actor_id", updatable = false)
    var actorId: UUID? = null
        internal set
}

/** 새 리비전에 현재 로그인한 사용자 id를 남긴다. */
class RevisionActorListener : RevisionListener {
    override fun newRevision(revisionEntity: Any) {
        (revisionEntity as Revision).actorId = SecurityAuditorAware.currentUserId()
    }
}
