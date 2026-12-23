package club.happycupcake.commerce.common.turnstile

import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClientException

/** Turnstile 위젯의 키. 사이트 키는 위젯을 그릴 때 응답으로 나간다. 시크릿 키는 응답, 로그, 오류 메시지에 넣지 않는다. 비어 있으면 확인을 쓰지 않는다. */
@ConfigurationProperties("turnstile")
class TurnstileProperties(val siteKey: String = "", val secretKey: String = "")

/**
 * 요청한 쪽이 사람인지 Cloudflare Turnstile로 확인한다. 통신사망이나 회사에서는 여러 사람이 IP 하나를 같이 쓰므로, IP별 제한을 넘었을 때 막지 않고 이것으로 확인한다.
 * application.yaml의 `bucket4j.methods`가 `skip-condition`에서 이름(`@humanCheck`)으로 부른다.
 */
@Component
class HumanCheck(private val api: TurnstileApi, private val properties: TurnstileProperties) {

    private val log = LoggerFactory.getLogger(javaClass)

    /** 화면이 위젯을 그릴 공개 키. 키를 설정하지 않았으면 null이고, 그때는 확인 대신 기다리게 한다. */
    val siteKey: String? = properties.siteKey.takeIf { it.isNotBlank() && properties.secretKey.isNotBlank() }

    /** 확인하지 못하면(토큰이 틀렸거나, Cloudflare가 답하지 않으면) false다. 그래도 IP별 횟수가 남아 있으면 요청은 받는다. */
    fun passed(token: String?): Boolean {
        if (siteKey == null || token.isNullOrBlank()) return false
        return try {
            val result = api.verify(TurnstileRequest(properties.secretKey, token))
            if (!result.success) log.info("Turnstile 확인 실패: {}", result.errorCodes)
            result.success
        } catch (e: RestClientException) {
            log.warn("Turnstile에 확인하지 못했다: {}", e.message)
            false
        }
    }
}
