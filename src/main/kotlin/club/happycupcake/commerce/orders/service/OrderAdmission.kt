package club.happycupcake.commerce.orders.service

import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager

/**
 * 주문 생성을 한 번에 [OrderProperties.maxConcurrentCreations]건만 들여보내고, 나머지는 온 순서대로 기다리게 한다.
 * 가상 스레드라 요청은 끝없이 들어오지만 커넥션은 풀 크기만큼뿐이다. 줄을 커넥션 풀에서 세우면 주문이 몰릴 때 2초(connection-timeout)를 넘긴
 * 요청이 500이 되고, 조회까지 커넥션을 얻지 못한다. 그래서 커넥션을 잡기 전에 세운다.
 *
 * shortcut: 서버마다 따로 센다, 서버를 늘리면 (서버 수 × 한도)가 DB가 견디는 수를 넘지 않는지 본다.
 */
@Component
class OrderAdmission(private val properties: OrderProperties) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val permits = Semaphore(properties.maxConcurrentCreations, true)

    /** 차례가 되면 [block]을 부른다. [OrderProperties.creationWait] 안에 차례가 오지 않으면 [OrdersOverloadedException]이다. */
    fun <T> enter(block: () -> T): T {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "waiting for admission must not hold a connection" }
        if (!permits.tryAcquire(properties.creationWait.toNanos(), TimeUnit.NANOSECONDS)) {
            log.warn("주문이 몰려 거절했다. 기다리는 요청 {}건", permits.queueLength)
            throw OrdersOverloadedException()
        }
        try {
            return block()
        } finally {
            permits.release()
        }
    }
}
