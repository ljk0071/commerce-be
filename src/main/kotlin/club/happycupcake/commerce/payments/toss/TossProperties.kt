package club.happycupcake.commerce.payments.toss

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 토스페이먼츠 결제위젯 키(BACKEND_GUIDE "키"). 클라이언트 키는 `test_gck_`나 `live_gck_`, 시크릿 키는 `test_gsk_`나 `live_gsk_`로 시작한다.
 * 클라이언트 키는 결제창을 그릴 때 응답으로 나간다. 시크릿 키는 응답, 로그, 오류 메시지에 넣지 않는다.
 */
@ConfigurationProperties("toss")
data class TossProperties(val clientKey: String = "", val secretKey: String = "") {

    override fun toString(): String = "TossProperties(clientKey=$clientKey, secretKey=****)"
}
