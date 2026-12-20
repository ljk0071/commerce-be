package club.happycupcake.commerce.orders.service

import java.time.Duration
import java.time.ZoneId
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 주문 설정.
 *
 * @param paymentWindow 주문을 만든 뒤 결제할 수 있는 시간. 지나면 주문이 취소된다
 * @param timeZone 응답 시각의 오프셋과 주문번호의 날짜를 정하는 시간대
 * @param confirmingGrace 결과를 모르는 승인 시도를 정리 작업이 건드리기 전에 기다리는 시간. 진행 중인 승인(재시도와 조회 포함)보다 길다
 * @param leaseWait 다른 요청이 맡은 주문을 결제하거나 취소하려 할 때 기다리는 시간. 지나면 409 `CONFLICT`다
 * @param maxUnpaidOrders 한 사용자가 결제하지 않고 동시에 둘 수 있는 주문 수. 결제하지 않은 주문도 재고를 잡으므로 막는다
 * @param maxConcurrentCreations 동시에 처리하는 주문 생성 수. 조회와 결제가 쓸 커넥션이 남도록 커넥션 풀보다 작게 둔다
 * @param creationWait 주문이 몰릴 때 차례를 기다리는 시간. 지나면 503이다
 * @param expiryBatchSize 정리 작업이 한 회차에 단계마다 처리하는 최대 건수
 */
@ConfigurationProperties("commerce.orders")
data class OrderProperties(
    val paymentWindow: Duration = Duration.ofMinutes(30),
    val timeZone: ZoneId = ZoneId.of("Asia/Seoul"),
    val confirmingGrace: Duration = Duration.ofMinutes(2),
    val leaseWait: Duration = Duration.ofSeconds(10),
    val maxUnpaidOrders: Int = 5,
    val maxConcurrentCreations: Int = 10,
    val creationWait: Duration = Duration.ofSeconds(10),
    val expiryBatchSize: Int = 100,
)
