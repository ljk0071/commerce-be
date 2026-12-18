package club.happycupcake.commerce.common.jpa

import club.happycupcake.commerce.common.UuidV7
import jakarta.persistence.Column
import jakarta.persistence.EntityListeners
import jakarta.persistence.Id
import jakarta.persistence.MappedSuperclass
import jakarta.persistence.Version
import java.time.Instant
import java.util.UUID
import org.hibernate.annotations.SQLRestriction
import org.hibernate.envers.Audited
import org.hibernate.envers.NotAudited
import org.springframework.data.annotation.CreatedBy
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedBy
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener

/**
 * 모든 엔티티의 공통 컬럼.
 *
 * | 컬럼         | 타입                   | 쓰는 곳                                            |
 * |--------------|------------------------|----------------------------------------------------|
 * | `id`         | `uuid`                 | 엔티티를 만들 때 [UuidV7.generate]로 채운다. DB는 만들지 않는다 |
 * | `version`    | `bigint not null`      | Hibernate 낙관적 락. UPDATE와 soft delete마다 1 증가 |
 * | `created_at` | `timestamptz not null` | Spring Data Auditing. 이후 수정하지 않는다          |
 * | `updated_at` | `timestamptz not null` | Spring Data Auditing                               |
 * | `created_by` | `uuid`                 | 로그인한 사용자 id. 이후 수정하지 않는다. 비로그인이면 null |
 * | `updated_by` | `uuid`                 | 로그인한 사용자 id                                 |
 * | `deleted_at` | `timestamptz`          | 엔티티의 `@SQLDelete`만 쓴다. 엔티티는 INSERT, UPDATE하지 않는다 |
 *
 * id를 미리 채우므로 Spring Data `save()`는 id가 아니라 [version]이 null인지로 새 엔티티인지 가른다. 새 엔티티는 SELECT 없이 바로 INSERT한다.
 * `@Version`이 없는 엔티티는 [UnversionedEntity]를 쓴다.
 *
 * soft delete: `deleted_at is null`인 행만 조회된다([SQLRestriction]). 삭제는 엔티티마다 테이블 이름을 넣어 `@SQLDelete`로 정의한다.
 * version을 함께 검사하고 올려서, 삭제 전에 읽은 엔티티로 수정하거나 수정 전에 읽은 엔티티로 삭제하면 낙관적 락 예외가 난다.
 * `verify = Expectation.RowCount::class`를 꼭 붙인다. Hibernate 7.4는 직접 쓴 SQL의 결과를 기본으로 검사하지 않아서
 * (`check = ResultCheckStyle.NONE`), 영속성 컨텍스트에 있는 엔티티를 낡은 version으로 지우면 0행이 바뀌어도 예외 없이 넘어간다.
 * ```
 * @Entity
 * @Table(name = "products")
 * @Audited
 * @SQLDelete(
 *     sql = "update products set deleted_at = current_timestamp, version = version + 1 where id = ? and version = ?",
 *     verify = Expectation.RowCount::class,
 * )
 * class Product(...) : BaseEntity()
 * ```
 * - 테이블의 유일 제약은 `WHERE deleted_at IS NULL` 부분 인덱스로 건다.
 * - `@Audited`를 붙인 엔티티는 위 컬럼도 이력에 남는다. `version`(Envers 기본값)과 `deleted_at`은 남기지 않는다. 삭제는 revtype 2로 남는다.
 */
@MappedSuperclass
@Audited
@SQLRestriction("deleted_at is null")
@EntityListeners(AuditingEntityListener::class)
abstract class BaseEntity {

    @field:Id
    @field:Column(name = "id", nullable = false, updatable = false)
    var id: UUID = UuidV7.generate()
        @JpaFieldSetter protected set

    @Version
    @Column(name = "version", nullable = false)
    var version: Long? = null
        @JpaFieldSetter protected set

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        @JpaFieldSetter protected set

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        @JpaFieldSetter protected set

    @CreatedBy
    @Column(name = "created_by", updatable = false)
    var createdBy: UUID? = null
        @JpaFieldSetter protected set

    @LastModifiedBy
    @Column(name = "updated_by")
    var updatedBy: UUID? = null
        @JpaFieldSetter protected set

    /** 조회되는 엔티티는 항상 null이다. 삭제된 행은 [SQLRestriction]으로 걸러진다. */
    @NotAudited
    @Column(name = "deleted_at", insertable = false, updatable = false)
    var deletedAt: Instant? = null
        @JpaFieldSetter protected set
}
