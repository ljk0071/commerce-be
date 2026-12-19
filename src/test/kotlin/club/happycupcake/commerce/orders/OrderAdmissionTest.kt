package club.happycupcake.commerce.orders

import club.happycupcake.commerce.common.controller.dto.response.ErrorCode
import club.happycupcake.commerce.orders.service.OrderAdmission
import club.happycupcake.commerce.orders.service.OrderProperties
import club.happycupcake.commerce.orders.service.OrdersOverloadedException
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatExceptionOfType
import org.assertj.core.api.Assertions.assertThatIllegalStateException
import org.junit.jupiter.api.Test
import org.springframework.transaction.support.TransactionSynchronizationManager

/** 주문이 몰릴 때 줄 세우기. 실제 주문으로 확인하는 테스트는 [OrderApiTest]에 있다. */
class OrderAdmissionTest {

    @Test
    fun `자리가 없으면 앞 주문이 끝날 때까지 기다렸다가 들어간다`() {
        val admission = admission(Duration.ofSeconds(5))
        lateinit var next: CompletableFuture<String>

        admission.enter {
            next = CompletableFuture.supplyAsync { admission.enter { "next" } }
            Thread.sleep(200)
            assertThat(next).isNotDone()
        }

        assertThat(next.get(5, TimeUnit.SECONDS)).isEqualTo("next")
    }

    @Test
    fun `정한 시간 안에 차례가 오지 않으면 503이고, 자리가 나면 다시 들어간다`() {
        val admission = admission(Duration.ofMillis(100))

        admission.enter {
            assertThatExceptionOfType(OrdersOverloadedException::class.java)
                .isThrownBy { CompletableFuture.supplyAsync { runCatching { admission.enter {} } }.join().getOrThrow() }
                .satisfies({ e ->
                    assertThat(e.statusCode.value()).isEqualTo(503)
                    assertThat(e.body.properties).containsEntry("code", ErrorCode.INTERNAL_ERROR)
                    assertThat(e.body.detail).contains("주문이 몰리고 있습니다")
                })
        }

        assertThat(admission.enter { "ok" }).isEqualTo("ok")
    }

    @Test
    fun `주문이 실패해도 자리를 돌려준다`() {
        val admission = admission(Duration.ofMillis(100))

        assertThatExceptionOfType(UnsupportedOperationException::class.java).isThrownBy { admission.enter { throw UnsupportedOperationException() } }

        assertThat(admission.enter { "ok" }).isEqualTo("ok")
    }

    @Test
    fun `트랜잭션 안에서는 기다릴 수 없다`() {
        TransactionSynchronizationManager.setActualTransactionActive(true)
        try {
            assertThatIllegalStateException().isThrownBy { admission(Duration.ofMillis(100)).enter {} }
        } finally {
            TransactionSynchronizationManager.clear()
        }
    }

    private fun admission(wait: Duration) = OrderAdmission(OrderProperties(maxConcurrentCreations = 1, creationWait = wait))
}
