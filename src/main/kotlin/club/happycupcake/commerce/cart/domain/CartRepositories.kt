package club.happycupcake.commerce.cart.domain

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface CartRepository : JpaRepository<Cart, Long> {

    fun findByUserId(userId: Long): Cart?

    /** `SELECT ... FOR UPDATE`. 같은 사용자의 장바구니 변경과 주문 생성이 차례로 처리된다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findForUpdateByUserId(userId: Long): Cart?

    /** 장바구니 행이 없으면 만든다. 두 요청이 동시에 처음 만들어도 유일 제약에 걸리지 않는다. */
    @Modifying
    @Query(
        value = "insert into carts (user_id, created_at, updated_at) values (:userId, now(), now()) on conflict (user_id) do nothing",
        nativeQuery = true,
    )
    fun createIfAbsent(userId: Long)
}

interface CartItemRepository : JpaRepository<CartItem, Long> {

    fun findAllByCartIdOrderByIdAsc(cartId: Long): List<CartItem>

    fun findByCartIdAndProductId(cartId: Long, productId: Long): CartItem?

    /** 한 문장으로 지운다. 장바구니에 없는 id는 무시된다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from CartItem i where i.cartId = :cartId and i.productId in :productIds")
    fun deleteByCartIdAndProductIds(cartId: Long, productIds: Collection<Long>): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from CartItem i where i.cartId = :cartId")
    fun deleteAllByCartId(cartId: Long): Int
}
