package club.happycupcake.commerce.config

import club.happycupcake.commerce.auth.security.UserPrincipal
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer
import org.springframework.data.redis.serializer.RedisSerializer
import org.springframework.security.jackson.SecurityJacksonModules
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator

/**
 * Redis 세션 값을 JSON으로 저장한다(Spring Session 문서의 설정과 같다). 기본값인 JDK 직렬화는 클래스가 바뀌는 배포에서 기존 세션을 읽지 못한다.
 *
 * [SecurityJacksonModules]가 Spring Security 클래스(SecurityContext, 인증 토큰, 권한)의 JSON 형식과 타입 정보(`@class`)를 정한다.
 * 타입 정보로 아무 클래스나 만들지 못하게 허용 목록을 쓰므로, 세션에 넣는 우리 클래스([UserPrincipal])는 여기에 더한다.
 */
@Configuration(proxyBeanMethods = false)
class SessionConfig {

    /** 이름이 `springSessionDefaultRedisSerializer`여야 Spring Session이 기본 직렬화 대신 쓴다. */
    @Bean
    fun springSessionDefaultRedisSerializer(): RedisSerializer<Any> {
        val typeValidator = BasicPolymorphicTypeValidator.builder().allowIfSubType(UserPrincipal::class.java)
        val mapper =
            JsonMapper.builder()
                .addModules(SecurityJacksonModules.getModules(javaClass.classLoader, typeValidator))
                .build()
        return JacksonJsonRedisSerializer(mapper, Any::class.java)
    }
}
