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
import club.happycupcake.commerce.orders.domain.OrderAction
import club.happycupcake.commerce.orders.domain.OrderAddress
import club.happycupcake.commerce.orders.domain.OrderLine
import club.happycupcake.commerce.orders.domain.OrderRepository
import club.happycupcake.commerce.orders.domain.OrderStatus
import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.domain.PaymentRepository
import club.happycupcake.commerce.payments.domain.PaymentStatus
import club.happycupcake.commerce.payments.domain.findOrderPayment
import club.happycupcake.commerce.payments.service.Refunds
import club.happycupcake.commerce.payments.service.UnknownApprovals
import club.happycupcake.commerce.payments.toss.TossPayments.Cancellation
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/**
 * 주문 만들기, 조회, 취소. 순서와 규칙은 BACKEND_GUIDE "주문 생성과 Idempotency-Key", "재고 예약"을 따른다.
 * 조회와 취소 전에 기한이 지난 결제 대기 주문을 만료하는 일([OrderExpiry.expireOverdue])은 컨트롤러가 이 트랜잭션이 열리기 전에 한다. */
@Service
class OrderService(
    private val orderRepository: OrderRepository,
    private val productRepository: ProductRepository,
    private val cartService: CartService,
    private val cartItemRepository: CartItemRepository,
    private val idempotencyRecords: IdempotencyRecords,
    private val responses: OrderResponses,
    private val shipping: ShippingProperties,
    private val properties: OrderProperties,
    private val paymentRepository: PaymentRepository,
    private val canceller: OrderCanceller,
    private val approvals: UnknownApprovals,
    private val refunds: Refunds,
    private val leases: OrderLeases,
    private val admission: OrderAdmission,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {

    private val transaction = TransactionTemplate(transactionManager)

    /** 만든 주문과, 이번 요청이 만들었는지(201) 같은 키로 이미 만든 것인지(200). */
    data class Created(val order: OrderResponse, val created: Boolean)

    /**
     * 장바구니 전체로 주문을 만든다. 한 트랜잭션에서 키를 차지하고, 장바구니를 잠그고, 재고를 예약하고, 주문을 넣고, 장바구니를 비운다.
     * 어느 단계든 실패하면 롤백해 키 행까지 남지 않는다. 주문이 몰리면 트랜잭션을 열기 전에 차례를 기다린다([OrderAdmission]).
     */
    fun createOrder(userId: UUID, idempotencyKey: UUID, request: CreateOrderRequest): Created =
        admission.enter { transaction.execute { create(userId, idempotencyKey, request) }!! }

    private fun create(userId: UUID, idempotencyKey: UUID, request: CreateOrderRequest): Created {
        val requestHash = idempotencyRecords.hash(request)
        idempotencyRecords.claim(userId, idempotencyKey, IdempotentOperation.CREATE_ORDER, requestHash)?.let { previous ->
            if (previous.operation != IdempotentOperation.CREATE_ORDER || previous.requestHash != requestHash) {
                throw IdempotencyKeyReusedException()
            }
            // 기록은 이 사용자가 끝낸 요청이라 주문이 늘 있다.
            val order = orderRepository.findByIdAndUserId(previous.orderId!!, userId)!!
            return Created(responses.toResponse(order), created = false)
        }

        val cart = cartService.lock(userId)
        // 담은 뒤 판매를 마친 상품은 장바구니 화면처럼 없는 것으로 본다. 사용자가 볼 수도 지울 수도 없어 주문을 막으면 풀 방법이 없다.
        val cartItems = cartItemRepository.findAllByCartIdOrderByIdAsc(cart.id)
        val products = productRepository.findAllById(cartItems.map { it.productId }).associateBy { it.id }
        val items = cartItems.filter { it.productId in products }
        if (items.isEmpty()) throw CartEmptyException()
        // 주문서를 연 뒤 다른 탭이나 기기에서 장바구니를 바꿨으면, 사용자가 확인하지 않은 내용으로 주문하지 않는다.
        val expected = request.expectedItems
        if (expected != null && (expected.size != items.size || expected.associate { it.productId to it.quantity } != items.associate { it.productId to it.quantity })) {
            throw CartChangedException()
        }

        val now = Instant.now(clock)
        // 장바구니를 잠갔으므로 같은 사용자의 주문이 동시에 와도 한도를 넘지 않는다.
        if (orderRepository.countByUserIdAndStatusAndPaymentDueAtAfter(userId, OrderStatus.PENDING_PAYMENT, now) >= properties.maxUnpaidOrders) {
            throw TooManyUnpaidOrdersException(properties.maxUnpaidOrders)
        }

        for (item in items.sortedBy { it.productId }) {
            val product = products.getValue(item.productId)
            if (item.quantity > product.maxPerOrder) throw OverOrderLimitException(product.name, product.maxPerOrder)
            if (productRepository.reserveStock(item.productId, item.quantity) == 0) {
                throw OutOfStockException(product.name, product.stockQuantity)
            }
        }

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
                    orderNumber = orderNumber(now),
                    tossOrderId = tossOrderId(now),
                    lines = lines,
                    shippingFee = shipping.feeFor(subtotal),
                    address = request.shippingAddress.let { OrderAddress(it.recipient, it.phone, it.postalCode, it.address1, it.address2, it.memo) },
                    paymentDueAt = now.plus(properties.paymentWindow),
                ),
            )
        idempotencyRecords.complete(userId, idempotencyKey, order.id)
        val response = responses.toResponse(order)
        cartItemRepository.deleteAllByCartId(cart.id)
        return Created(response, created = true)
    }

    /** 최신 주문 먼저(createdAt 내림차순, 같으면 id 내림차순). */
    @Transactional(readOnly = true)
    fun listOrders(userId: UUID, page: Int, size: Int): Page<OrderSummaryResponse> =
        orderRepository.findAllByUserId(userId, PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))))
            .map(responses::toSummary)

    @Transactional(readOnly = true)
    fun getOrder(userId: UUID, orderId: UUID): OrderResponse =
        responses.toResponse(orderRepository.findByIdAndUserId(orderId, userId) ?: throw OrderNotFoundException())

    /**
     * 주문을 취소한다(BACKEND_GUIDE "주문 상태"). 주문을 맡고([OrderLeases]) 처리하므로 같은 주문의 결제, 취소, 만료가 동시에 와도 하나씩 처리된다.
     * 이미 취소한 주문은 그대로 200이고, 배송이 시작된 주문은 409 `ORDER_NOT_CANCELLABLE`이다.
     * 환불이나 승인 조회가 실패해 500으로 끝나도 그때까지 토스에서 확인한 결제 상태(승인, 거절)는 커밋되어 있다.
     */
    fun cancelOrder(userId: UUID, orderId: UUID): OrderResponse {
        orderRepository.findByIdAndUserId(orderId, userId) ?: throw OrderNotFoundException()
        return leases.hold(orderId) {
            settleUnknownApprovals(orderId)
            val paid = transaction.execute { beginCancel(orderId) }
            if (paid != null) {
                val refund = refunds.refund(paid)
                if (refund == Cancellation.REJECTED) throw RefundFailedException()
                if (refund == Cancellation.UNKNOWN) throw RefundUnknownException()
            }
            transaction.execute { responses.toResponse(orderRepository.findByIdOrNull(orderId)!!) }
        }
    }

    /**
     * 결제 대기 주문에 결과를 모르는 승인 시도(CONFIRMING)가 있으면 취소하기 전에 토스에 조회한다. 승인됐으면 주문이 PAID가 되어 환불 경로로 가고,
     * 승인되지 않았으면 그대로 취소한다. 모르면 취소하지 않고 500이다. 확인 없이 취소하면 돈은 나갔는데 주문은 취소된 상태가 생긴다.
     */
    private fun settleUnknownApprovals(orderId: UUID) {
        if (orderRepository.findByIdOrNull(orderId)!!.status != OrderStatus.PENDING_PAYMENT) return
        for (payment in paymentRepository.findAllByOrderIdAndStatus(orderId, PaymentStatus.CONFIRMING)) {
            when (approvals.settle(payment)) {
                // 남은 승인 시도가 뒤늦게 승인되면 정리 작업이 주문에 쓰이지 않은 결제로 환불한다.
                UnknownApprovals.Settled.PAID -> return
                UnknownApprovals.Settled.REJECTED -> Unit
                UnknownApprovals.Settled.UNKNOWN -> throw CancelPaymentUnknownException()
            }
        }
    }

    /**
     * 결제 대기 주문은 바로 취소하고, 결제한 주문은 환불할 결제를 REFUNDING으로 적어 돌려준다(BACKEND_GUIDE "결제한 주문 취소와 환불").
     * 토스를 부르기 전에 커밋하므로, 환불된 뒤 서버가 멈춰도 정리 작업이 주문 취소까지 끝낸다. 환불 없이 취소만 되는 상태를 만들지 않는다.
     */
    private fun beginCancel(orderId: UUID): Payment? {
        val order = orderRepository.findForUpdateById(orderId)!!
        if (order.status == OrderStatus.CANCELLED) return null
        if (!order.status.allows(OrderAction.CANCEL)) throw OrderNotCancellableException(order.status)
        // PAID 주문의 첫째 결제는 늘 환불하지 않은 결제다.
        if (order.status == OrderStatus.PAID) return paymentRepository.findOrderPayment(orderId)!!.apply { requestRefund() }
        canceller.cancelAndRelease(order, Instant.now(clock))
        return null
    }

    /**
     * 사람이 읽는 주문번호. 주문한 날짜([OrderProperties.timeZone])와 DB 시퀀스 `order_number_seq`의 번호로 만든다. 예 `20261124-000123`.
     * 예전에는 숫자 주문 id를 썼다. id가 UUID가 된 뒤에도 같은 모양이 나오도록 번호만 시퀀스에서 받는다. 시퀀스는 여러 서버가 동시에 불러도
     * 겹치지 않고 잠그지 않는다. 롤백한 주문의 번호는 돌려받지 않아 번호 사이가 빌 수 있다. 6자리를 넘으면 그대로 길어진다.
     */
    private fun orderNumber(now: Instant): String =
        "${DAY.format(now.atZone(properties.timeZone))}-${orderRepository.nextOrderNumber().toString().padStart(6, '0')}"

    /**
     * 토스에 넘길 주문 id. 주문마다 달라야 하고 `^[A-Za-z0-9_-]{6,64}$`다. 날짜 뒤에 난수를 붙여, DB를 초기화해도 누구나 쓰는 문서용 테스트 키에서
     * 다른 사람의 주문 id와 겹치지 않게 한다.
     */
    private fun tossOrderId(now: Instant): String {
        val random = ByteArray(12).also(RANDOM::nextBytes)
        return "${DAY.format(now.atZone(properties.timeZone))}-${Base64.getUrlEncoder().withoutPadding().encodeToString(random)}"
    }

    companion object {
        private val RANDOM = SecureRandom()
        private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
    }
}
