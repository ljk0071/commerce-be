package club.happycupcake.commerce.common

import java.util.Collections
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class UuidV7Test {

    @Test
    fun `버전 7, RFC 9562 variant이고 앞 48비트가 지금 시각(밀리초)이다`() {
        val before = System.currentTimeMillis()
        val ids = listOf(UuidV7.generate(), UuidV7.generateUnguessable())
        val after = System.currentTimeMillis()

        for (id in ids) {
            assertThat(id.version()).isEqualTo(7)
            assertThat(id.variant()).isEqualTo(2)
            assertThat(id.mostSignificantBits ushr 16).isBetween(before, after)
        }
    }

    @Test
    fun `id는 한 스레드에서 연달아 만들어도 계속 커진다(같은 밀리초 포함)`() {
        val ids = List(10_000) { UuidV7.generate() }

        // PostgreSQL uuid는 바이트(부호 없는) 순서로 비교한다. 같은 비교로 본다.
        assertThat(ids.zipWithNext().all { (a, b) -> unsignedCompare(a, b) < 0 }).isTrue()
    }

    @Test
    fun `여러 스레드가 함께 써도 겹치지 않는다`() {
        val seen = Collections.synchronizedSet(HashSet<UUID>())
        val pool = Executors.newFixedThreadPool(8)
        try {
            pool.invokeAll(List(8) { Callable { repeat(5_000) { seen.add(UuidV7.generate()); seen.add(UuidV7.generateUnguessable()) } } })
                .forEach { it.get() }
        } finally {
            pool.shutdown()
        }

        assertThat(seen).hasSize(8 * 5_000 * 2)
    }

    @Test
    fun `추측할 수 없어야 하는 값은 같은 밀리초에 만든 id에서 1 큰 값이 아니다`() {
        val pairs = List(1_000) { UuidV7.generate() to UuidV7.generateUnguessable() }

        // 단조 생성기라면 같은 밀리초의 다음 값은 아래 62비트가 1 크다.
        val adjacent = pairs.count { (id, key) -> key.mostSignificantBits == id.mostSignificantBits && key.leastSignificantBits == id.leastSignificantBits + 1 }
        assertThat(adjacent).isZero()
    }

    private fun unsignedCompare(a: UUID, b: UUID): Int =
        java.lang.Long.compareUnsigned(a.mostSignificantBits, b.mostSignificantBits).takeIf { it != 0 }
            ?: java.lang.Long.compareUnsigned(a.leastSignificantBits, b.leastSignificantBits)
}
