package club.happycupcake.commerce.orders.service

import club.happycupcake.commerce.catalog.domain.ProductImage
import club.happycupcake.commerce.catalog.service.CatalogService.Companion.won
import club.happycupcake.commerce.common.controller.dto.response.Image
import club.happycupcake.commerce.orders.controller.dto.response.OrderLineResponse
import club.happycupcake.commerce.orders.controller.dto.response.OrderResponse
import club.happycupcake.commerce.orders.controller.dto.response.OrderSummaryResponse
import club.happycupcake.commerce.orders.controller.dto.response.PaymentSummaryResponse
import club.happycupcake.commerce.orders.controller.dto.response.ShippingAddress
import club.happycupcake.commerce.orders.domain.Order
import club.happycupcake.commerce.orders.domain.OrderStatus
import club.happycupcake.commerce.payments.domain.Payment
import club.happycupcake.commerce.payments.domain.PaymentRepository
import club.happycupcake.commerce.payments.domain.findOrderPayment
import java.net.URI
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import org.springframework.stereotype.Component
import club.happycupcake.commerce.orders.controller.dto.response.OrderStatus as OrderStatusResponse

/** 주문을 응답으로 바꾼다. 시각은 [OrderProperties.timeZone]의 오프셋을 붙인다. */
@Component
class OrderResponses(private val properties: OrderProperties, private val paymentRepository: PaymentRepository) {

    fun toResponse(order: Order): OrderResponse =
        OrderResponse(
            id = requireNotNull(order.id),
            orderNumber = orderNumber(order),
            status = OrderStatusResponse.valueOf(order.status.name),
            createdAt = time(requireNotNull(order.createdAt)),
            paymentDueAt = if (order.status == OrderStatus.PENDING_PAYMENT) time(order.paymentDueAt) else null,
            paidAt = order.paidAt?.let(::time),
            cancelledAt = order.cancelledAt?.let(::time),
            lines =
                order.lines.map {
                    OrderLineResponse(
                        productId = it.productId,
                        name = it.name,
                        thumbnail = image(it.thumbnail),
                        unitPrice = won(it.unitPrice),
                        quantity = it.quantity,
                        lineTotal = won(it.lineTotal),
                    )
                },
            subtotal = won(order.subtotal),
            shippingFee = won(order.shippingFee),
            total = won(order.total),
            shippingAddress =
                order.address.let {
                    ShippingAddress(
                        recipient = it.recipient,
                        phone = it.phone,
                        postalCode = it.postalCode,
                        address1 = it.address1,
                        address2 = it.address2,
                        memo = it.memo,
                    )
                },
            payment = order.paidAt?.let { paymentRepository.findOrderPayment(requireNotNull(order.id)) }?.let(::payment),
            allowedActions = order.status.allowedActions.map { OrderResponse.AllowedActions.valueOf(it.name) },
        )

    fun toSummary(order: Order): OrderSummaryResponse =
        OrderSummaryResponse(
            id = requireNotNull(order.id),
            orderNumber = orderNumber(order),
            status = OrderStatusResponse.valueOf(order.status.name),
            createdAt = time(requireNotNull(order.createdAt)),
            total = won(order.total),
            firstLineName = order.lines.first().name,
            lineCount = order.lines.size,
        )

    /** 사람이 읽는 주문번호. 만든 날짜와 id로 만든다. 예 `20261124-000123` */
    fun orderNumber(order: Order): String =
        "${DAY.format(requireNotNull(order.createdAt).atZone(properties.timeZone))}-${requireNotNull(order.id).toString().padStart(6, '0')}"

    private fun payment(payment: Payment) =
        PaymentSummaryResponse(
            method = requireNotNull(payment.method),
            approvedAt = time(requireNotNull(payment.approvedAt)),
            receiptUrl = payment.receiptUrl?.let(URI::create),
        )

    private fun time(instant: Instant): OffsetDateTime = instant.atZone(properties.timeZone).toOffsetDateTime()

    private fun image(image: ProductImage) = Image(url = URI.create(image.url), alt = image.alt, width = image.width, height = image.height)

    private companion object {
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
    }
}
