package club.happycupcake.commerce.orders.service

import club.happycupcake.commerce.cart.domain.CartItemRepository
import club.happycupcake.commerce.cart.service.CartService
import club.happycupcake.commerce.cart.service.OutOfStockException
import club.happycupcake.commerce.cart.service.ShippingProperties
import club.happycupcake.commerce.catalog.domain.ProductRepository
import club.happycupcake.commerce.orders.controller.dto.request.CreateOrderRequest
import club.happycupcake.commerce.orders.controller.dto.response.OrderResponse
import club.happycupcake.commerce.orders.controller.dto.response.OrderSummaryResponse
import club.happycupcake.commerce.orders.domain.Order
import club.happycupcake.commerce.orders.domain.OrderAddress
import club.happycupcake.commerce.orders.domain.OrderLine
import club.happycupcake.commerce.orders.domain.OrderRepository
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 주문 만들기와 조회. 순서와 규칙은 BACKEND_GUIDE "주문 생성과 Idempotency-Key", "재고 예약"을 따른다. */
@Service
@Transactional
class OrderService(
    private val orderRepository: OrderRepository,
    private val productRepository: ProductRepository,
    private val cartService: CartService,
    private val cartItemRepository: CartItemRepository,
    private val idempotencyRecords: IdempotencyRecords,
    private val responses: OrderResponses,
    private val shipping: ShippingProperties,
    private val properties: OrderProperties,
    private val clock: Clock,
) {

    /** 만든 주문과, 이번 요청이 만들었는지(201) 같은 키로 이미 만든 것인지(200). */
    data class Created(val order: OrderResponse, val created: Boolean)

    /**
     * 장바구니 전체로 주문을 만든다. 한 트랜잭션에서 키를 차지하고, 장바구니를 잠그고, 재고를 예약하고, 주문을 넣고, 장바구니를 비운다.
     * 어느 단계든 실패하면 롤백해 키 행까지 남지 않는다.
     */
    fun createOrder(userId: Long, idempotencyKey: UUID, request: CreateOrderRequest): Created {
        val requestHash = idempotencyRecords.hash(request)
        idempotencyRecords.claim(userId, idempotencyKey, IdempotentOperation.CREATE_ORDER, requestHash)?.let { previous ->
            if (previous.operation != IdempotentOperation.CREATE_ORDER || previous.requestHash != requestHash) {
                throw IdempotencyKeyReusedException()
            }
            val order = orderRepository.findByIdAndUserId(requireNotNull(previous.orderId), userId) ?: throw OrderNotFoundException()
            return Created(responses.toResponse(order), created = false)
        }

        val cart = cartService.lock(userId)
        val items = cartItemRepository.findAllByCartIdOrderByIdAsc(requireNotNull(cart.id))
        if (items.isEmpty()) throw CartEmptyException()

        val products = productRepository.findAllById(items.map { it.productId }).associateBy { requireNotNull(it.id) }
        for (item in items.sortedBy { it.productId }) {
            val product = products[item.productId] ?: throw OutOfStockException("주문하려는", 0)
            if (productRepository.reserveStock(item.productId, item.quantity) == 0) {
                throw OutOfStockException(product.name, product.stockQuantity)
            }
        }

        val now = Instant.now(clock)
        val lines =
            items.map {
                val product = products.getValue(it.productId)
                OrderLine(productId = it.productId, name = product.name, thumbnail = product.thumbnail, unitPrice = product.price, quantity = it.quantity)
            }
        val subtotal = lines.sumOf { it.lineTotal }
        val order =
            orderRepository.saveAndFlush(
                Order(
                    userId = userId,
                    tossOrderId = tossOrderId(now),
                    lines = lines,
                    shippingFee = shipping.feeFor(subtotal),
                    address = request.shippingAddress.let { OrderAddress(it.recipient, it.phone, it.postalCode, it.address1, it.address2, it.memo) },
                    paymentDueAt = now.plus(properties.paymentWindow),
                ),
            )
        idempotencyRecords.complete(userId, idempotencyKey, requireNotNull(order.id))
        val response = responses.toResponse(order)
        cartItemRepository.deleteAllByCartId(requireNotNull(cart.id))
        return Created(response, created = true)
    }

    /** 최신 주문 먼저(createdAt 내림차순, 같으면 id 내림차순). */
    @Transactional(readOnly = true)
    fun listOrders(userId: Long, page: Int, size: Int): Page<OrderSummaryResponse> =
        orderRepository.findAllByUserId(userId, PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))))
            .map(responses::toSummary)

    @Transactional(readOnly = true)
    fun getOrder(userId: Long, orderId: Long): OrderResponse =
        responses.toResponse(orderRepository.findByIdAndUserId(orderId, userId) ?: throw OrderNotFoundException())

    /**
     * 토스에 넘길 주문 id. 주문마다 달라야 하고 `^[A-Za-z0-9_-]{6,64}$`다. 날짜 뒤에 난수를 붙여, DB를 초기화해도 누구나 쓰는 문서용 테스트 키에서
     * 다른 사람의 주문 id와 겹치지 않게 한다.
     */
    private fun tossOrderId(now: Instant): String {
        val random = ByteArray(12).also(RANDOM::nextBytes)
        return "${DAY.format(now.atZone(properties.timeZone))}-${Base64.getUrlEncoder().withoutPadding().encodeToString(random)}"
    }

    private companion object {
        val RANDOM = SecureRandom()
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
    }
}
