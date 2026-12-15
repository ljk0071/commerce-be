package club.happycupcake.commerce.orders.service

import java.time.Duration
import java.time.ZoneId
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 주문 설정.
 *
 * @param paymentWindow 주문을 만든 뒤 결제할 수 있는 시간. 지나면 주문이 취소된다
 * @param timeZone 응답 시각의 오프셋과 주문번호의 날짜를 정하는 시간대
 */
@ConfigurationProperties("commerce.orders")
data class OrderProperties(
    val paymentWindow: Duration = Duration.ofMinutes(30),
    val timeZone: ZoneId = ZoneId.of("Asia/Seoul"),
)
