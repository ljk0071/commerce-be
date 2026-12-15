package club.happycupcake.commerce.payments.toss

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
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

    companion object {
        const val GROUP = "toss"
    }
}
