package club.happycupcake.commerce.common.turnstile

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 키를 설정하지 않은 서버. 키가 있을 때는 [club.happycupcake.commerce.auth.MailPerIpLimitTest]가 본다. */
class HumanCheckTest {

    private val neverCalled = object : TurnstileApi {
        override fun verify(request: TurnstileRequest) = error("키가 없으면 부르지 않는다")
    }

    @Test
    fun `두 키가 다 있어야 확인을 쓴다`() {
        for (properties in listOf(TurnstileProperties(), TurnstileProperties(siteKey = "site"), TurnstileProperties(secretKey = "secret"))) {
            val humanCheck = HumanCheck(neverCalled, properties)

            assertThat(humanCheck.siteKey).isNull()
            assertThat(humanCheck.passed("token")).isFalse()
        }
    }

    @Test
    fun `토큰이 비었으면 Cloudflare를 부르지 않는다`() {
        val humanCheck = HumanCheck(neverCalled, TurnstileProperties("site", "secret"))

        assertThat(humanCheck.siteKey).isEqualTo("site")
        assertThat(humanCheck.passed(null)).isFalse()
        assertThat(humanCheck.passed(" ")).isFalse()
    }
}
