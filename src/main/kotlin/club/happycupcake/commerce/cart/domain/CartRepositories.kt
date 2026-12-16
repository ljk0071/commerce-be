package club.happycupcake.commerce.cart.domain

import jakarta.persistence.LockModeType
import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface CartRepository : JpaRepository<Cart, UUID> {

    fun findByUserId(userId: UUID): Cart?

    /** `SELECT ... FOR UPDATE`. 같은 사용자의 장바구니 변경과 주문 생성이 차례로 처리된다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findForUpdateByUserId(userId: UUID): Cart?

    /** 장바구니 행이 없으면 [id]로 만든다. 이미 있으면 [id]는 버린다. 두 요청이 동시에 처음 만들어도 유일 제약에 걸리지 않는다. */
    @Modifying
    @Query(
        value = "insert into carts (id, user_id, created_at, updated_at) values (:id, :userId, now(), now()) on conflict (user_id) do nothing",
        nativeQuery = true,
    )
    fun createIfAbsent(id: UUID, userId: UUID)
}

interface CartItemRepository : JpaRepository<CartItem, UUID> {

    fun findAllByCartIdOrderByIdAsc(cartId: UUID): List<CartItem>

    fun findByCartIdAndProductId(cartId: UUID, productId: UUID): CartItem?

    /** 한 문장으로 지운다. 장바구니에 없는 id는 무시된다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from CartItem i where i.cartId = :cartId and i.productId in :productIds")
    fun deleteByCartIdAndProductIds(cartId: UUID, productIds: Collection<UUID>): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from CartItem i where i.cartId = :cartId")
    fun deleteAllByCartId(cartId: UUID): Int
}
