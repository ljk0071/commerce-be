package club.happycupcake.commerce.support

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import org.springframework.beans.factory.DisposableBean
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.test.context.DynamicPropertyRegistrar
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

/**
 * Cloudflare Turnstile의 siteverify를 흉내 내는 HTTP 서버. 상태 코드와 오류 코드는 2026-12-24에 Cloudflare의 공개 테스트 키로 직접 불러 확인한 값이다.
 *
 * [solve]가 준 토큰은 한 번만 맞다. `down`으로 시작하는 토큰은 500이다.
 */
class FakeTurnstile : DisposableBean {

    private val json = JsonMapper.builder().build()
    private val solved = ConcurrentHashMap.newKeySet<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    val baseUrl: String
        get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.createContext("/turnstile/v0/siteverify") { exchange ->
            exchange.use {
                val request = json.readValue<Map<String, String>>(it.requestBody.readAllBytes())
                val token = request.getValue("response")
                val (status, body) = when {
                    request["secret"] != SECRET_KEY -> 400 to failure("invalid-input-secret")
                    token.startsWith("down") -> 500 to "{}"
                    solved.remove(token) -> 200 to """{"success":true,"error-codes":[],"hostname":"example.com","challenge_ts":"2026-12-24T00:00:00.000Z"}"""
                    else -> 200 to failure("invalid-input-response")
                }
                it.responseHeaders.add("Content-Type", "application/json")
                it.sendResponseHeaders(status, body.length.toLong())
                it.responseBody.write(body.toByteArray())
            }
        }
        server.start()
    }

    /** 위젯에서 확인을 마친 사람이 받는 토큰 */
    fun solve(): String = "token-${System.nanoTime()}".also(solved::add)

    override fun destroy() = server.stop(0)

    private fun failure(code: String) = """{"success":false,"error-codes":["$code"],"messages":[]}"""

    companion object {
        const val SITE_KEY = "test-site-key"
        const val SECRET_KEY = "test-secret-key"
    }
}

/** [FakeTurnstile]을 띄우고 [club.happycupcake.commerce.common.turnstile.HumanCheck]가 그쪽을 부르게 한다. */
@TestConfiguration(proxyBeanMethods = false)
class FakeTurnstileConfiguration {

    @Bean
    fun fakeTurnstile() = FakeTurnstile()

    @Bean
    fun fakeTurnstileProperties(server: FakeTurnstile) =
        DynamicPropertyRegistrar { registry ->
            registry.add("spring.http.serviceclient.turnstile.base-url", server::baseUrl)
            registry.add("turnstile.site-key") { FakeTurnstile.SITE_KEY }
            registry.add("turnstile.secret-key") { FakeTurnstile.SECRET_KEY }
        }
}
