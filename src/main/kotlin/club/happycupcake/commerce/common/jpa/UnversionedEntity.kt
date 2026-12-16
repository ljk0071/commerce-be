package club.happycupcake.commerce.common.jpa

import club.happycupcake.commerce.common.UuidV7
import jakarta.persistence.Column
import jakarta.persistence.Id
import jakarta.persistence.MappedSuperclass
import jakarta.persistence.PostLoad
import jakarta.persistence.PostPersist
import jakarta.persistence.Transient
import java.util.UUID
import org.springframework.data.domain.Persistable

/**
 * `@Version`이 없는 엔티티의 id. 만들 때 UUIDv7로 채운다.
 *
 * Spring Data `save()`는 새 엔티티면 `persist`, 아니면 `merge`를 부른다. [BaseEntity]처럼 `@Version`이 있으면 version이 null인지로 가르지만,
 * 없으면 id가 null인지로 가른다. id를 미리 채우면 늘 `merge`가 되어 INSERT 전에 SELECT를 한 번 더 한다. 그래서 [Persistable]로 직접 알려 준다.
 * 만든 엔티티는 새 엔티티이고, 저장([PostPersist])하거나 DB에서 읽으면([PostLoad]) 새 엔티티가 아니다.
 *
 * Kotlin `var id`는 JVM에 `getId(): UUID`를 만들어 [Persistable.getId]의 구현과 시그니처가 겹친다(Platform declaration clash).
 * 그래서 필드는 private로 두고 [getId]를 구현한다. Kotlin에서는 Java getter처럼 `entity.id`로 읽는다.
 */
@MappedSuperclass
abstract class UnversionedEntity : Persistable<UUID> {

    @field:Id
    @field:Column(name = "id", nullable = false, updatable = false)
    private var id: UUID = UuidV7.generate()

    @field:Transient
    private var newEntity: Boolean = true

    override fun getId(): UUID = id

    override fun isNew(): Boolean = newEntity

    @PostPersist
    @PostLoad
    protected fun markNotNew() {
        newEntity = false
    }
}
