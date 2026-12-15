package club.happycupcake.commerce.config

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * Scalar(`/docs`)가 읽을 OpenAPI 문서를 내준다. 문서는 빌드가 REST Docs 테스트 결과로 만들어 classpath의 `docs/`에 넣는다.
 * 정적 리소스 기본 매핑을 꺼 두었으므로(`spring.web.resources.add-mappings`) 이 경로만 연다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("scalar.enabled")
class ApiDocsConfig : WebMvcConfigurer {

    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        registry.addResourceHandler("/docs/*.yaml").addResourceLocations("classpath:/docs/")
    }
}
