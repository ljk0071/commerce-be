package club.happycupcake.commerce.config

import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.config.annotation.ApiVersionConfigurer
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/** `/api/{version}/...`의 두 번째 경로 조각이 API 버전이다. `/docs` 같은 그 밖의 경로는 버전이 없다. */
@Configuration
class WebConfig : WebMvcConfigurer {
    override fun configureApiVersioning(configurer: ApiVersionConfigurer) {
        configurer
            .usePathSegment(1) { it.pathWithinApplication().value().startsWith("/api/") }
            .setDefaultVersion("v1")
            .addSupportedVersions("v2")
    }
}
