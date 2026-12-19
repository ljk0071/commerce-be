package club.happycupcake.commerce.payments.toss

import java.io.IOException
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer
import org.springframework.web.service.registry.ImportHttpServices

/** [TossPaymentsApi] 클라이언트. 주소와 타임아웃은 `spring.http.serviceclient.toss`에서 읽는다. */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = TossClientConfiguration.GROUP, types = [TossPaymentsApi::class])
class TossClientConfiguration {

    /**
     * 인증 헤더: `Basic` 뒤에 "시크릿 키와 콜론"을 base64로 인코딩한 값(BACKEND_GUIDE "키"). 비밀번호 자리가 비었다는 뜻의 콜론이다.
     * `setBasicAuth(secretKey, "")`가 정확히 `secretKey:`를 BOM 없이 인코딩한다.
     */
    @Bean
    fun tossAuthentication(properties: TossProperties) =
        RestClientHttpServiceGroupConfigurer { groups ->
            groups.filterByName(GROUP).forEachClient { _, builder ->
                builder.defaultHeaders { it.setBasicAuth(properties.secretKey, "") }
            }
        }

    /**
     * 타임아웃과 연결 오류를 URL이 없는 메시지로 바꾼다. Spring이 만드는 메시지에는 전체 URL이 들어가고, 토스 조회와 취소는 경로에 paymentKey가
     * 있다. 예외 메시지는 로그와 span에 남는다(docs/observability.md).
     */
    @Bean
    fun tossErrorsWithoutUrl() =
        RestClientHttpServiceGroupConfigurer { groups ->
            groups.filterByName(GROUP).forEachClient { _, builder ->
                builder.requestInterceptor { request, body, execution ->
                    try {
                        execution.execute(request, body)
                    } catch (e: IOException) {
                        throw ResourceAccessException("토스 ${request.method} 요청 실패: ${e.javaClass.simpleName}", e)
                    }
                }
            }
        }

    companion object {
        const val GROUP = "toss"
    }
}
