package club.happycupcake.commerce.cart.service

import club.happycupcake.commerce.cart.controller.dto.response.CartItemResponse
import club.happycupcake.commerce.cart.controller.dto.response.CartResponse
import club.happycupcake.commerce.cart.domain.Cart
import club.happycupcake.commerce.cart.domain.CartItem
import club.happycupcake.commerce.cart.domain.CartItemRepository
import club.happycupcake.commerce.cart.domain.CartRepository
import club.happycupcake.commerce.catalog.domain.ProductRepository
import club.happycupcake.commerce.catalog.service.CatalogService.Companion.stockStatus
import club.happycupcake.commerce.catalog.service.CatalogService.Companion.won
import club.happycupcake.commerce.common.InsertIfAbsent
import club.happycupcake.commerce.common.UuidV7
import club.happycupcake.commerce.common.controller.dto.response.Image
import java.net.URI
import java.util.UUID
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 장바구니(BACKEND_GUIDE "장바구니"). 바꾸는 요청은 사용자의 장바구니 행을 잠그고 처리한 뒤 장바구니 전체를 돌려준다.
 * 금액은 지금 상품 가격으로 서버가 계산한다.
 */
@Service
@Transactional
class CartService(
    private val cartRepository: CartRepository,
    private val cartItemRepository: CartItemRepository,
    private val productRepository: ProductRepository,
    private val shipping: ShippingProperties,
    private val jdbc: JdbcClient,
    private val insertIfAbsent: InsertIfAbsent,
) {

    @Transactional(readOnly = true)
    fun getCart(userId: UUID): CartResponse = toResponse(cartRepository.findByUserId(userId))

    /**
     * 수량을 지정한다. 같은 요청을 여러 번 받아도 결과가 같다. 확인 순서는 상품이 있는지(404), `maxPerOrder`(400), 재고(409)다.
     * 새 상품은 맨 뒤에 붙고, 이미 담은 상품은 자리를 지킨다.
     */
    fun setItem(userId: UUID, productId: UUID, quantity: Int): CartResponse {
        val cart = lock(userId)
        val product = productRepository.findByIdOrNull(productId) ?: throw ProductNotFoundException()
        if (quantity > product.maxPerOrder) throw OverMaxPerOrderException(product.maxPerOrder)
        if (quantity > product.stockQuantity) throw OutOfStockException(product.name, product.stockQuantity)

        val cartId = cart.id
        val item = cartItemRepository.findByCartIdAndProductId(cartId, productId)
        if (item == null) {
            cartItemRepository.save(CartItem(cartId = cartId, productId = productId, quantity = quantity))
        } else {
            item.changeQuantity(quantity)
        }
        return toResponse(cart)
    }

    /** 장바구니에 없는 상품이면 아무것도 하지 않는다. */
    fun removeItem(userId: UUID, productId: UUID): CartResponse = removeItems(userId, listOf(productId))

    /** 한 문장으로 지운다. 장바구니에 없는 id와 겹친 id는 무시한다. */
    fun removeItems(userId: UUID, productIds: Collection<UUID>): CartResponse {
        val cart = lock(userId)
        cartItemRepository.deleteByCartIdAndProductIds(cart.id, productIds.toSet())
        return toResponse(cart)
    }

    /** 사용자의 장바구니 행을 잠근다. 없으면 만든다. 두 요청이 동시에 처음 만들어도 하나만 들어간다. */
    fun lock(userId: UUID): Cart {
        insertIfAbsent {
            jdbc.sql("insert into carts (id, user_id, created_at, updated_at) values (?, ?, current_timestamp, current_timestamp)")
                .params(UuidV7.generate(), userId)
                .update()
        }
        return cartRepository.findForUpdateByUserId(userId)!!
    }

    /** 판매를 마쳐 조회되지 않는 상품의 항목은 빼고 계산한다. */
    private fun toResponse(cart: Cart?): CartResponse {
        val items = cart?.let { cartItemRepository.findAllByCartIdOrderByIdAsc(it.id) }.orEmpty()
        val products = productRepository.findAllById(items.map { it.productId }).associateBy { it.id }
        val lines =
            items.mapNotNull { item ->
                val product = products[item.productId] ?: return@mapNotNull null
                CartItemResponse(
                    productId = item.productId,
                    name = product.name,
                    thumbnail = product.thumbnail.let { Image(url = URI.create(it.url), alt = it.alt, width = it.width, height = it.height) },
                    unitPrice = won(product.price),
                    quantity = item.quantity,
                    lineTotal = won(product.price * item.quantity),
                    stockStatus = stockStatus(product.stockQuantity),
                    maxPerOrder = product.maxPerOrder,
                    maxQuantity = minOf(product.stockQuantity, product.maxPerOrder),
                )
            }
        val subtotal = lines.sumOf { it.lineTotal.amount }
        val shippingFee = shipping.feeFor(subtotal)
        return CartResponse(
            items = lines,
            itemCount = lines.sumOf { it.quantity },
            subtotal = won(subtotal),
            shippingFee = won(shippingFee),
            freeShippingThreshold = won(shipping.freeThreshold),
            total = won(subtotal + shippingFee),
        )
    }
}
