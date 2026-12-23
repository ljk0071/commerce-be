package club.happycupcake.commerce.config

import com.giffing.bucket4j.spring.boot.starter.cache.letucce.LettuceCacheResolver
import com.giffing.bucket4j.spring.boot.starter.core.cache.ProxyManagerWrapper
import com.giffing.bucket4j.spring.boot.starter.core.cache.SyncCacheResolver
import io.lettuce.core.RedisClient
import java.net.Inet6Address
import java.net.InetAddress
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory

/** 로그인과 가입 확인 메일의 횟수 제한. 세는 일은 bucket4j-spring-boot-starter가 하고, 횟수는 application.yaml의 `bucket4j`에 있다. */
@Configuration(proxyBeanMethods = false)
class RateLimitConfig {

    /**
     * 남은 횟수를 Redis에 둔다. 라이브러리의 Lettuce 저장소는 비동기로만 등록되어 `@RateLimiting`이 찾지 못하므로 동기로 바꿔 등록한다.
     * Spring Boot가 만든 Redis 클라이언트를 같이 쓴다. Redis Cluster로 바꾸면 클라이언트 타입이 달라 시작할 때 실패한다.
     */
    @Bean
    fun rateLimitCacheResolver(redis: LettuceConnectionFactory): SyncCacheResolver = RateLimitCacheResolver(redis)
}

/** application.yaml의 `bucket4j.methods`가 접속자 IP로 셀 때 쓰는 키 */
object ClientNetwork {

    /** IPv4는 주소 그대로, IPv6는 앞 64비트. 통신사가 한 사람에게 /64를 통째로 주므로, 주소 전체로 세면 주소만 바꿔 피할 수 있다. */
    @JvmStatic
    fun of(address: String): String {
        val ip = InetAddress.ofLiteral(address)
        return if (ip is Inet6Address) InetAddress.getByAddress(ip.address.copyOf(8).copyOf(16)).hostAddress else ip.hostAddress
    }
}

/**
 * 라이브러리의 [LettuceCacheResolver]를 Spring Boot의 Redis 클라이언트에 연결한다.
 *
 * 라이브러리는 시작할 때 받은 클라이언트로 연결을 하나 만들어 계속 쓴다. 그런데 [LettuceConnectionFactory]는 멈췄다 다시 시작하면(`Lifecycle`)
 * 옛 클라이언트를 닫고 새로 만든다. 그래서 클라이언트가 바뀌었으면 새 클라이언트로 다시 만든다. 횟수는 Redis에 있어 이어진다.
 */
private class RateLimitCacheResolver(private val redis: LettuceConnectionFactory) : SyncCacheResolver {

    private var client = currentClient()
    private var resolver = KeyPrefixResolver(client)

    override fun resolve(cacheName: String): ProxyManagerWrapper = ProxyManagerWrapper { resolver().resolve(cacheName).tryConsumeAndReturnRemaining(it) }

    @Synchronized
    private fun resolver(): LettuceCacheResolver {
        val current = currentClient()
        if (current !== client) {
            resolver = KeyPrefixResolver(current)
            client = current
        }
        return resolver
    }

    private fun currentClient() = redis.requiredNativeClient as RedisClient

    private class KeyPrefixResolver(client: RedisClient) : LettuceCacheResolver(client) {
        override fun isAsync(): Boolean = false

        override fun castStringToCacheKey(key: String): ByteArray = super.castStringToCacheKey("commerce:rate-limit:$key")
    }
}
