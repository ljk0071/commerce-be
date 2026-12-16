package club.happycupcake.commerce.payments.toss

import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 토스페이먼츠 결제위젯 키(BACKEND_GUIDE "키")와 재전송 설정. 클라이언트 키는 `test_gck_`나 `live_gck_`, 시크릿 키는 `test_gsk_`나
 * `live_gsk_`로 시작한다. 클라이언트 키는 결제창을 그릴 때 응답으로 나간다. 시크릿 키는 응답, 로그, 오류 메시지에 넣지 않는다.
 *
 * @param processingRetries 같은 토스 Idempotency-Key의 첫 요청이 아직 처리 중이라는 409 `IDEMPOTENT_REQUEST_PROCESSING`을 받았을 때
 *   같은 키로 다시 보내는 최대 횟수(환불)
 * @param processingBackoff 그때 다시 보내기 전에 기다리는 시간
 */
@ConfigurationProperties("toss")
data class TossProperties(
    val clientKey: String = "",
    val secretKey: String = "",
    val processingRetries: Int = 3,
    val processingBackoff: Duration = Duration.ofSeconds(1),
) {

    override fun toString(): String =
        "TossProperties(clientKey=$clientKey, secretKey=****, processingRetries=$processingRetries, processingBackoff=$processingBackoff)"
}
