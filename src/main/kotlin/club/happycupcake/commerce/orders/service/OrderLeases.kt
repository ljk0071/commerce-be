package club.happycupcake.commerce.orders.service

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager

/**
 * 주문 하나를 한 번에 한 요청만 맡게 한다. 같은 주문의 결제, 취소, 만료, 정리가 하나씩 처리된다(BACKEND_GUIDE "주문 상태").
 * 행 잠금은 트랜잭션이 끝날 때까지 커넥션을 쥐어야 한다. 토스 응답이 늦으면 커넥션 풀이 바닥나므로, 토스를 부르는 동안에는 행 잠금 대신
 * `orders.leased_until`에 적어 둔 시각으로 막는다.
 *
 * 서버가 도중에 멈추면 [OrderProperties.confirmingGrace] 뒤에 풀린다. 토스 호출이 그보다 길어지면 둘이 함께 맡을 수 있으므로, 결과를 적는 쪽은
 * 주문 행을 잠그고 상태를 다시 본다.
 */
@Component
class OrderLeases(private val jdbc: JdbcClient, private val properties: OrderProperties, private val clock: Clock) {

    /**
     * [orderId]를 맡아 [block]을 부른다. 다른 요청이 맡고 있으면 [wait]까지 기다리고, 그래도 맡지 못하면 [OrderBusyException]이다.
     * 맡은 서버가 멈췄으면 풀릴 때까지 오래 걸리므로 끝없이 기다리지 않는다. 있는 주문이어야 한다.
     * 트랜잭션 안에서 부를 수 없다. 맡았다는 표시가 커밋되지 않아 다른 요청을 막지 못하고, 토스를 부르는 동안 커넥션을 쥔다.
     */
    fun <T> hold(orderId: UUID, wait: Duration = properties.leaseWait, block: () -> T): T {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "an order lease must be taken outside a transaction" }
        val giveUpAt = System.nanoTime() + wait.toNanos()
        var until = tryHold(orderId)
        while (until == null) {
            if (System.nanoTime() - giveUpAt >= 0) throw OrderBusyException()
            Thread.sleep(POLL_MILLIS)
            until = tryHold(orderId)
        }
        try {
            return block()
        } finally {
            // 시간이 지나 다른 요청이 맡았으면 그 표시는 지우지 않는다.
            jdbc.sql("update orders set leased_until = null where id = :id and leased_until = :until")
                .param("id", orderId)
                .param("until", until)
                .update()
        }
    }

    /** 맡았으면 맡은 기한이고, 다른 요청이 맡고 있으면 null이다. */
    private fun tryHold(orderId: UUID): OffsetDateTime? {
        val now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC)
        val until = now.plus(properties.confirmingGrace)
        val held =
            jdbc.sql("update orders set leased_until = :until where id = :id and (leased_until is null or leased_until <= :now)")
                .param("until", until)
                .param("id", orderId)
                .param("now", now)
                .update()
        return until.takeIf { held == 1 }
    }

    private companion object {
        const val POLL_MILLIS = 50L
    }
}
