package club.happycupcake.commerce.common.turnstile

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import org.springframework.context.annotation.Configuration
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.service.annotation.PostExchange
import org.springframework.web.service.registry.ImportHttpServices

/** [TurnstileApi] 클라이언트. 주소와 타임아웃은 `spring.http.serviceclient.turnstile`에서 읽는다. */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "turnstile", types = [TurnstileApi::class])
class TurnstileClientConfiguration

/** Cloudflare Turnstile의 토큰 검증(https://developers.cloudflare.com/turnstile/get-started/server-side-validation/). */
interface TurnstileApi {

    /** 토큰은 5분 안에 한 번만 맞다고 답한다. 토큰이 틀려도 200이고 [TurnstileResult.success]가 false다. 시크릿 키가 틀리면 400이다. */
    @PostExchange("/turnstile/v0/siteverify", contentType = "application/json", accept = ["application/json"])
    fun verify(@RequestBody request: TurnstileRequest): TurnstileResult
}

/** data class로 만들지 않는다. `toString()`에 시크릿 키가 나온다. */
class TurnstileRequest(val secret: String, val response: String)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TurnstileResult(val success: Boolean, @param:JsonProperty("error-codes") val errorCodes: List<String> = emptyList())
